const http = require("http");
const fs = require("fs");
const path = require("path");
const { WebSocketServer } = require("ws");
const jwt = require("jsonwebtoken");
const Y = require("yjs");
const syncProtocol = require("y-protocols/sync");
const awarenessProtocol = require("y-protocols/awareness");
const encoding = require("lib0/encoding");
const decoding = require("lib0/decoding");

const PORT = Number(process.env.PORT || 1234);
const JWT_SECRET =
  process.env.JWT_SECRET ||
  "dev-only-change-this-to-a-very-long-random-256-bit-secret-key-for-qcw";
const BACKEND_CORE_URL = process.env.BACKEND_URL || "http://localhost:8080";
const MAX_EDITORS_PER_ROOM = Number(process.env.MAX_EDITORS_PER_ROOM || 8);
const SNAPSHOT_DIR = path.join(__dirname, "..", "data", "rooms");

fs.mkdirSync(SNAPSHOT_DIR, { recursive: true });

const MSG_SYNC = 0;
const MSG_AWARENESS = 1;

// Active Yjs rooms: roomName -> { doc, awareness, conns: Map<ws, { userId, role, controlledIds }> }
const rooms = new Map();

function snapshotPath(roomName) {
  const safe = roomName.replace(/[^a-zA-Z0-9._:-]/g, "_").replace(/:/g, "__");
  return path.join(SNAPSHOT_DIR, `${safe}.yjs`);
}

function getOrCreateRoom(roomName) {
  if (rooms.has(roomName)) return rooms.get(roomName);

  const doc = new Y.Doc();
  const snapFile = snapshotPath(roomName);
  if (fs.existsSync(snapFile)) {
    try {
      const saved = fs.readFileSync(snapFile);
      Y.applyUpdate(doc, new Uint8Array(saved));
    } catch (err) {
      console.warn(`Failed to load snapshot for ${roomName}:`, err.message);
    }
  }

  const awareness = new awarenessProtocol.Awareness(doc);
  const conns = new Map();

  doc.on("update", (update, origin) => {
    const encoder = encoding.createEncoder();
    encoding.writeVarUint(encoder, MSG_SYNC);
    syncProtocol.writeUpdate(encoder, update);
    const message = encoding.toUint8Array(encoder);
    conns.forEach((_, conn) => {
      if (conn !== origin && conn.readyState === 1) {
        conn.send(message);
      }
    });
  });

  awareness.on("update", ({ added, updated, removed }, origin) => {
    const changedClients = added.concat(updated, removed);
    const connMeta = conns.get(origin);
    if (connMeta) {
      added.forEach((id) => connMeta.controlledIds.add(id));
      removed.forEach((id) => connMeta.controlledIds.delete(id));
    }
    const encoder = encoding.createEncoder();
    encoding.writeVarUint(encoder, MSG_AWARENESS);
    encoding.writeVarUint8Array(
      encoder,
      awarenessProtocol.encodeAwarenessUpdate(awareness, changedClients)
    );
    const buff = encoding.toUint8Array(encoder);
    conns.forEach((_, conn) => {
      if (conn.readyState === 1) conn.send(buff);
    });
  });

  const room = { doc, awareness, conns };
  rooms.set(roomName, room);
  return room;
}

function persistRoom(roomName, room) {
  try {
    const state = Y.encodeStateAsUpdate(room.doc);
    fs.writeFileSync(snapshotPath(roomName), Buffer.from(state));
  } catch (err) {
    console.warn(`Failed to persist room ${roomName}:`, err.message);
  }
}

async function authorizeRoomAccess(token, roomName) {
  let payload;
  try {
    payload = jwt.verify(token, JWT_SECRET);
  } catch {
    return { allowed: false, code: 4001, reason: "Invalid or expired JWT" };
  }

  // Room format: project:<projectId>:file:<fileId>
  const match = /^project:([0-9a-fA-F-]+):file:([0-9a-fA-F-]+)$/.exec(roomName);
  if (!match) {
    return { allowed: false, code: 4000, reason: "Invalid room format. Expected project:<uuid>:file:<uuid>" };
  }

  const projectId = match[1];
  try {
    const res = await fetch(`${BACKEND_CORE_URL}/api/v1/acl/check`, {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        Authorization: `Bearer ${token}`,
      },
      body: JSON.stringify({ projectId, action: "READ", resourcePath: "ide" }),
    });
    if (!res.ok) {
      return { allowed: false, code: 4003, reason: "Project membership check failed" };
    }
    const decision = await res.json();
    if (!decision.allowed) {
      return { allowed: false, code: 4003, reason: decision.reason || "Access denied" };
    }
    return {
      allowed: true,
      userId: payload.sub,
      username: payload.username || payload.email || "user",
      role: decision.role,
      readOnly: decision.role === "VIEWER",
    };
  } catch (err) {
    return { allowed: false, code: 4500, reason: "Could not verify ACL with backend-core" };
  }
}

const server = http.createServer((req, res) => {
  if (req.url === "/health") {
    res.writeHead(200, { "Content-Type": "application/json" });
    res.end(
      JSON.stringify({
        status: "UP",
        service: "collab-service",
        activeRooms: rooms.size,
        maxEditorsPerRoom: MAX_EDITORS_PER_ROOM,
      })
    );
    return;
  }
  res.writeHead(404);
  res.end();
});

const wss = new WebSocketServer({ noServer: true });

server.on("upgrade", async (req, socket, head) => {
  const url = new URL(req.url, `http://localhost:${PORT}`);
  const roomName = url.pathname.replace(/^\/+/, "");
  const token =
    url.searchParams.get("token") ||
    (req.headers.authorization || "").replace(/^Bearer\s+/i, "");

  if (!token) {
    socket.write("HTTP/1.1 401 Unauthorized\r\n\r\n");
    socket.destroy();
    return;
  }

  const auth = await authorizeRoomAccess(token, roomName);
  if (!auth.allowed) {
    socket.write("HTTP/1.1 403 Forbidden\r\n\r\n");
    socket.destroy();
    return;
  }

  const existing = rooms.get(roomName);
  if (existing && existing.conns.size >= MAX_EDITORS_PER_ROOM) {
    socket.write("HTTP/1.1 429 Too Many Requests\r\n\r\n");
    socket.destroy();
    return;
  }

  wss.handleUpgrade(req, socket, head, (ws) => {
    wss.emit("connection", ws, roomName, auth);
  });
});

wss.on("connection", (ws, roomName, auth) => {
  const room = getOrCreateRoom(roomName);
  room.conns.set(ws, { ...auth, controlledIds: new Set() });

  // Send initial Sync Step 1 + existing Awareness states
  const syncEncoder = encoding.createEncoder();
  encoding.writeVarUint(syncEncoder, MSG_SYNC);
  syncProtocol.writeSyncStep1(syncEncoder, room.doc);
  ws.send(encoding.toUint8Array(syncEncoder));

  const awarenessStates = room.awareness.getStates();
  if (awarenessStates.size > 0) {
    const awEncoder = encoding.createEncoder();
    encoding.writeVarUint(awEncoder, MSG_AWARENESS);
    encoding.writeVarUint8Array(
      awEncoder,
      awarenessProtocol.encodeAwarenessUpdate(room.awareness, Array.from(awarenessStates.keys()))
    );
    ws.send(encoding.toUint8Array(awEncoder));
  }

  ws.on("message", (data) => {
    try {
      const msg = new Uint8Array(data);
      const decoder = decoding.createDecoder(msg);
      const msgType = decoding.readVarUint(decoder);

      if (msgType === MSG_SYNC) {
        // Peek sync sub-type: 0=SyncStep1, 1=SyncStep2, 2=Update
        const pos = decoder.pos;
        const syncType = decoding.readVarUint(decoder);
        decoder.pos = pos;

        if (auth.readOnly && (syncType === 1 || syncType === 2)) {
          // Enforce VIEWER read-only: ignore document writes
          return;
        }

        const encoder = encoding.createEncoder();
        encoding.writeVarUint(encoder, MSG_SYNC);
        syncProtocol.readSyncMessage(decoder, encoder, room.doc, ws);
        if (encoding.length(encoder) > 1) {
          ws.send(encoding.toUint8Array(encoder));
        }
      } else if (msgType === MSG_AWARENESS) {
        awarenessProtocol.applyAwarenessUpdate(
          room.awareness,
          decoding.readVarUint8Array(decoder),
          ws
        );
      }
    } catch (err) {
      console.warn(`WebSocket message error in ${roomName}:`, err.message);
    }
  });

  ws.on("close", () => {
    const meta = room.conns.get(ws);
    room.conns.delete(ws);
    if (meta && meta.controlledIds.size > 0) {
      awarenessProtocol.removeAwarenessStates(
        room.awareness,
        Array.from(meta.controlledIds),
        null
      );
    }
    persistRoom(roomName, room);
    if (room.conns.size === 0) {
      rooms.delete(roomName);
    }
  });
});

server.listen(PORT, () => {
  console.log(`collab-service (Yjs CRDT + JWT/RBAC) listening on port ${PORT}`);
});
