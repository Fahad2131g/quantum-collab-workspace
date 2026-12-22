const API_BASE = "http://localhost:8080/api/v1";

let accessToken = localStorage.getItem("qcw_access_token") || "";
let refreshToken = localStorage.getItem("qcw_refresh_token") || "";
let currentUser = null;
let currentProjectId = localStorage.getItem("qcw_project_id") || "";
let currentFiles = [];
let activeFile = null;
let monacoEditor = null;

function getDeviceFp() {
  let fp = localStorage.getItem("qcw_device_fp");
  if (!fp) {
    fp = "web-" + crypto.randomUUID();
    localStorage.setItem("qcw_device_fp", fp);
  }
  return fp;
}

function toast(msg, type = "ok") {
  const container = document.getElementById("toastContainer");
  const el = document.createElement("div");
  el.className = `toast ${type}`;
  el.textContent = msg;
  container.appendChild(el);
  setTimeout(() => el.remove(), 4500);
}

async function api(path, options = {}) {
  const headers = { ...(options.headers || {}) };
  if (options.body && !(options.body instanceof FormData) && !headers["Content-Type"]) {
    headers["Content-Type"] = "application/json";
  }
  if (accessToken && !options.noAuth) {
    headers["Authorization"] = "Bearer " + accessToken;
  }
  const res = await fetch(API_BASE + path, { ...options, headers });
  if (options.rawResponse) {
    if (!res.ok) throw new Error(`HTTP ${res.status}`);
    return res;
  }
  const text = await res.text();
  let data;
  try { data = JSON.parse(text); } catch { data = text; }
  if (!res.ok) {
    if (res.status === 401 && !options.noAuth) {
      signOutLocal();
    }
    throw new Error((data && (data.message || data.error)) || `HTTP ${res.status}`);
  }
  return data;
}

// ================= AUTH TABS & PASSKEYS =================
document.querySelectorAll(".auth-tab").forEach((btn) => {
  btn.addEventListener("click", () => {
    document.querySelectorAll(".auth-tab").forEach((b) => b.classList.remove("active"));
    document.querySelectorAll(".auth-panel").forEach((p) => p.classList.remove("active"));
    btn.classList.add("active");
    const target = btn.dataset.authTab;
    if (target === "login") document.getElementById("loginForm").classList.add("active");
    if (target === "register") document.getElementById("registerForm").classList.add("active");
    if (target === "reset") document.getElementById("resetPanel").classList.add("active");
  });
});

function b64urlToBuf(b64url) {
  const pad = "=".repeat((4 - (b64url.length % 4)) % 4);
  const b64 = (b64url + pad).replace(/-/g, "+").replace(/_/g, "/");
  const raw = atob(b64);
  const buf = new Uint8Array(raw.length);
  for (let i = 0; i < raw.length; i++) buf[i] = raw.charCodeAt(i);
  return buf.buffer;
}

function bufToB64url(buf) {
  const bytes = new Uint8Array(buf);
  let bin = "";
  for (let i = 0; i < bytes.length; i++) bin += String.fromCharCode(bytes[i]);
  return btoa(bin).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}

function serializeRegistrationCredential(cred) {
  return JSON.stringify({
    id: cred.id,
    rawId: bufToB64url(cred.rawId),
    type: cred.type,
    response: {
      attestationObject: bufToB64url(cred.response.attestationObject),
      clientDataJSON: bufToB64url(cred.response.clientDataJSON),
    },
    clientExtensionResults: cred.getClientExtensionResults ? cred.getClientExtensionResults() : {},
  });
}

function serializeAssertionCredential(cred) {
  return JSON.stringify({
    id: cred.id,
    rawId: bufToB64url(cred.rawId),
    type: cred.type,
    response: {
      authenticatorData: bufToB64url(cred.response.authenticatorData),
      clientDataJSON: bufToB64url(cred.response.clientDataJSON),
      signature: bufToB64url(cred.response.signature),
      userHandle: cred.response.userHandle ? bufToB64url(cred.response.userHandle) : null,
    },
    clientExtensionResults: cred.getClientExtensionResults ? cred.getClientExtensionResults() : {},
  });
}

document.getElementById("loginForm").addEventListener("submit", async (e) => {
  e.preventDefault();
  const body = Object.fromEntries(new FormData(e.target));
  body.deviceFingerprint = getDeviceFp();
  try {
    const res = await api("/auth/login", { method: "POST", noAuth: true, body: JSON.stringify(body) });
    accessToken = res.accessToken;
    refreshToken = res.refreshToken || "";
    localStorage.setItem("qcw_access_token", accessToken);
    localStorage.setItem("qcw_refresh_token", refreshToken);
    await enterApp();
    toast("Signed in successfully.");
  } catch (err) {
    toast(err.message, "err");
  }
});

document.getElementById("registerForm").addEventListener("submit", async (e) => {
  e.preventDefault();
  const body = Object.fromEntries(new FormData(e.target));
  body.deviceFingerprint = getDeviceFp();
  try {
    const res = await api("/auth/register", { method: "POST", noAuth: true, body: JSON.stringify(body) });
    toast(`Account created! Check Mailpit (localhost:8025) for ${res.email}'s verification token.`);
    document.getElementById("loginEmail").value = res.email;
  } catch (err) {
    toast(err.message, "err");
  }
});

document.getElementById("verifyEmailBtn").addEventListener("click", async () => {
  const token = document.getElementById("verifyTokenInput").value.trim();
  if (!token) return toast("Paste verification token first.", "err");
  try {
    await api(`/auth/verify-email?token=${encodeURIComponent(token)}`, { method: "POST", noAuth: true });
    toast("Email verified! You can sign in now.");
  } catch (err) {
    toast(err.message, "err");
  }
});

document.getElementById("forgotForm").addEventListener("submit", async (e) => {
  e.preventDefault();
  try {
    const res = await api("/auth/forgot-password", {
      method: "POST",
      noAuth: true,
      body: JSON.stringify(Object.fromEntries(new FormData(e.target))),
    });
    toast(res.message);
  } catch (err) {
    toast(err.message, "err");
  }
});

document.getElementById("resetConfirmForm").addEventListener("submit", async (e) => {
  e.preventDefault();
  try {
    const res = await api("/auth/reset-password", {
      method: "POST",
      noAuth: true,
      body: JSON.stringify(Object.fromEntries(new FormData(e.target))),
    });
    toast(res.message);
  } catch (err) {
    toast(err.message, "err");
  }
});

document.getElementById("passkeyLoginBtn").addEventListener("click", async () => {
  const email = document.getElementById("loginEmail").value.trim();
  if (!email) return toast("Enter your email above first.", "err");
  try {
    const raw = await api(`/auth/passkeys/login/options?email=${encodeURIComponent(email)}`, { method: "POST", noAuth: true });
    const opts = raw.publicKeyCredentialRequestOptions || raw;
    opts.challenge = b64urlToBuf(opts.challenge);
    if (opts.allowCredentials) opts.allowCredentials = opts.allowCredentials.map((c) => ({ ...c, id: b64urlToBuf(c.id) }));
    const cred = await navigator.credentials.get({ publicKey: opts });
    const res = await api("/auth/passkeys/login/finish", {
      method: "POST",
      noAuth: true,
      body: JSON.stringify({ email, credentialJson: serializeAssertionCredential(cred) }),
    });
    accessToken = res.accessToken;
    refreshToken = res.refreshToken || "";
    localStorage.setItem("qcw_access_token", accessToken);
    localStorage.setItem("qcw_refresh_token", refreshToken);
    await enterApp();
    toast("Signed in with Passkey.");
  } catch (err) {
    toast("Passkey sign-in failed: " + err.message, "err");
  }
});

document.getElementById("oauthGithubBtn").addEventListener("click", async () => {
  try {
    const res = await api("/auth/oauth/github/authorize", { noAuth: true });
    window.location.href = res.authorizeUrl;
  } catch (err) { toast(err.message, "err"); }
});

document.getElementById("oauthGoogleBtn").addEventListener("click", async () => {
  try {
    const res = await api("/auth/oauth/google/authorize", { noAuth: true });
    window.location.href = res.authorizeUrl;
  } catch (err) { toast(err.message, "err"); }
});

function signOutLocal() {
  accessToken = "";
  refreshToken = "";
  currentUser = null;
  localStorage.removeItem("qcw_access_token");
  localStorage.removeItem("qcw_refresh_token");
  document.getElementById("appShell").classList.add("hidden");
  document.getElementById("authScreen").classList.remove("hidden");
}

document.getElementById("logoutBtn").addEventListener("click", async () => {
  try {
    if (refreshToken) {
      await api("/auth/logout", { method: "POST", noAuth: true, body: JSON.stringify({ refreshToken }) });
    }
  } catch {}
  signOutLocal();
  toast("Signed out.");
});

// ================= APP SHELL & NAVIGATION =================
async function enterApp() {
  try {
    currentUser = await api("/auth/me");
  } catch {
    signOutLocal();
    return;
  }
  document.getElementById("authScreen").classList.add("hidden");
  document.getElementById("appShell").classList.remove("hidden");
  document.getElementById("userChip").textContent = currentUser.username;
  initMonaco();
  await loadProjects();
  await loadNotificationCount();
}

document.querySelectorAll(".rail-btn").forEach((btn) => {
  btn.addEventListener("click", () => {
    document.querySelectorAll(".rail-btn").forEach((b) => b.classList.remove("active"));
    document.querySelectorAll(".view-panel").forEach((p) => p.classList.remove("active"));
    btn.classList.add("active");
    const view = btn.dataset.view;
    document.getElementById("view-" + view).classList.add("active");
    refreshActiveView(view);
  });
});

document.querySelectorAll(".insp-tab").forEach((btn) => {
  btn.addEventListener("click", () => {
    document.querySelectorAll(".insp-tab").forEach((b) => b.classList.remove("active"));
    document.querySelectorAll(".insp-panel").forEach((p) => p.classList.remove("active"));
    btn.classList.add("active");
    document.getElementById("insp-" + btn.dataset.insp).classList.add("active");
  });
});

async function refreshActiveView(view) {
  if (!currentProjectId) return;
  if (view === "ide") await loadFileTree();
  if (view === "vault") await loadVault();
  if (view === "tasks") await loadTasks();
  if (view === "comms") await loadComms();
  if (view === "analytics") await loadContributions();
  if (view === "security") await loadSecurityView();
}

// ================= PROJECTS =================
async function loadProjects() {
  const projects = await api("/projects");
  const select = document.getElementById("projectSelect");
  select.innerHTML = "";
  if (!projects.length) {
    select.innerHTML = '<option value="">No projects yet</option>';
    currentProjectId = "";
    return;
  }
  projects.forEach((p) => {
    const opt = document.createElement("option");
    opt.value = p.id;
    opt.textContent = p.name;
    select.appendChild(opt);
  });
  if (!currentProjectId || !projects.some((p) => p.id === currentProjectId)) {
    currentProjectId = projects[0].id;
  }
  select.value = currentProjectId;
  localStorage.setItem("qcw_project_id", currentProjectId);
  await loadFileTree();
}

document.getElementById("projectSelect").addEventListener("change", async (e) => {
  currentProjectId = e.target.value;
  localStorage.setItem("qcw_project_id", currentProjectId);
  activeFile = null;
  if (monacoEditor) monacoEditor.setValue("// Select a file from the Explorer");
  const activeBtn = document.querySelector(".rail-btn.active");
  await refreshActiveView(activeBtn ? activeBtn.dataset.view : "ide");
});

// ================= MONACO IDE & FILES =================
function initMonaco() {
  if (monacoEditor || typeof require === "undefined") return;
  require.config({ paths: { vs: "https://cdnjs.cloudflare.com/ajax/libs/monaco-editor/0.52.2/min/vs" } });
  require(["vs/editor/editor.main"], function () {
    monacoEditor = monaco.editor.create(document.getElementById("monacoContainer"), {
      value: "// Welcome to Quantum Workspace\n// Select or create a file in the Explorer to start coding.\n",
      language: "javascript",
      theme: "vs-dark",
      automaticLayout: true,
      minimap: { enabled: false },
      fontSize: 13.5,
    });
  });
}

function detectLanguage(path) {
  const ext = path.split(".").pop().toLowerCase();
  const map = {
    js: "javascript", jsx: "javascript", ts: "typescript", tsx: "typescript",
    py: "python", java: "java", html: "html", css: "css", json: "json",
    sql: "sql", md: "markdown", yml: "yaml", yaml: "yaml", sh: "shell",
  };
  return map[ext] || "plaintext";
}

async function loadFileTree() {
  if (!currentProjectId) return;
  currentFiles = await api(`/projects/${currentProjectId}/files`);
  const tree = document.getElementById("fileTree");
  if (!currentFiles.length) {
    tree.innerHTML = '<div class="empty-hint">Empty workspace. Click +File or Import a GitHub Repo.</div>';
    return;
  }
  tree.innerHTML = "";
  currentFiles.forEach((f) => {
    const row = document.createElement("div");
    row.className = "file-item" + (activeFile && activeFile.id === f.id ? " active" : "");
    row.innerHTML = `<span>${f.folder ? "[Dir]" : ""} ${f.path}</span><span class="hint">${f.folder ? "" : "v" + f.currentVersion}</span>`;
    if (!f.folder) {
      row.onclick = () => openFile(f);
    }
    tree.appendChild(row);
  });
}

async function openFile(file) {
  activeFile = file;
  document.getElementById("activeFileTab").textContent = `${file.path} (v${file.currentVersion})`;
  document.getElementById("scanBanner").classList.add("hidden");
  await loadFileTree();

  const res = await api(`/projects/${currentProjectId}/files/${file.id}/download`, { rawResponse: true });
  const text = await res.text();
  if (monacoEditor) {
    const model = monacoEditor.getModel();
    monaco.editor.setModelLanguage(model, detectLanguage(file.path));
    monacoEditor.setValue(text);
  }
  await Promise.all([loadComments(), loadVersions(), loadScans()]);
}

document.getElementById("newFileBtn").addEventListener("click", () => {
  if (!currentProjectId) return toast("Create or select a project first.", "err");
  openModal("Create New File", `
    <form id="modalNewFileForm">
      <label>File Path <input name="path" required placeholder="src/main.js" /></label>
      <button type="submit" class="btn btn-primary full">Create File</button>
    </form>
  `);
  document.getElementById("modalNewFileForm").onsubmit = async (e) => {
    e.preventDefault();
    const path = new FormData(e.target).get("path").trim();
    try {
      const f = await api(`/projects/${currentProjectId}/files/content`, {
        method: "PUT",
        body: JSON.stringify({ path, content: "" }),
      });
      closeModal();
      await loadFileTree();
      await openFile(f);
      toast(`Created ${path}`);
    } catch (err) { toast(err.message, "err"); }
  };
});

document.getElementById("newFolderBtn").addEventListener("click", () => {
  if (!currentProjectId) return toast("Create or select a project first.", "err");
  openModal("Create New Folder", `
    <form id="modalNewFolderForm">
      <label>Folder Path <input name="path" required placeholder="src/components" /></label>
      <button type="submit" class="btn btn-primary full">Create Folder</button>
    </form>
  `);
  document.getElementById("modalNewFolderForm").onsubmit = async (e) => {
    e.preventDefault();
    const path = new FormData(e.target).get("path").trim();
    try {
      await api(`/projects/${currentProjectId}/files/folder`, { method: "POST", body: JSON.stringify({ path }) });
      closeModal();
      await loadFileTree();
      toast(`Folder ${path} created.`);
    } catch (err) { toast(err.message, "err"); }
  };
});

document.getElementById("formatCodeBtn").addEventListener("click", () => {
  if (monacoEditor) {
    monacoEditor.getAction("editor.action.formatDocument").run();
    toast("Formatted code.");
  }
});

document.getElementById("saveFileBtn").addEventListener("click", async () => {
  if (!currentProjectId || !activeFile) return toast("Open a file first.", "err");
  const content = monacoEditor ? monacoEditor.getValue() : "";
  try {
    const saved = await api(`/projects/${currentProjectId}/files/content`, {
      method: "PUT",
      body: JSON.stringify({ path: activeFile.path, content }),
    });
    activeFile = saved;
    document.getElementById("activeFileTab").textContent = `${saved.path} (v${saved.currentVersion})`;
    await Promise.all([loadFileTree(), loadVersions(), loadScans()]);
    toast(`Saved ${saved.path} (v${saved.currentVersion}).`);
  } catch (err) {
    const banner = document.getElementById("scanBanner");
    banner.textContent = err.message;
    banner.classList.remove("hidden");
    toast(err.message, "err");
  }
});

document.getElementById("exportZipBtn").addEventListener("click", async () => {
  if (!currentProjectId) return;
  try {
    const res = await api(`/projects/${currentProjectId}/files/export-zip`, { rawResponse: true });
    const blob = await res.blob();
    const url = URL.createObjectURL(blob);
    const a = document.createElement("a");
    a.href = url;
    a.download = `project-${currentProjectId}.zip`;
    a.click();
    URL.revokeObjectURL(url);
  } catch (err) { toast(err.message, "err"); }
});

async function loadComments() {
  if (!activeFile) return;
  const comments = await api(`/projects/${currentProjectId}/files/${activeFile.id}/comments`);
  const list = document.getElementById("commentsList");
  if (!comments.length) { list.innerHTML = '<div class="muted">No comments yet.</div>'; return; }
  list.innerHTML = "";
  comments.forEach((c) => {
    const div = document.createElement("div");
    div.className = "list-card";
    div.innerHTML = `<strong>Line ${c.lineNumber}</strong> ${c.resolved ? '<span class="pill pill-green">Resolved</span>' : ""}<br>${c.body}`;
    if (!c.resolved) {
      const btn = document.createElement("button");
      btn.className = "icon-btn";
      btn.style.marginTop = "6px";
      btn.textContent = "Resolve";
      btn.onclick = async () => {
        await api(`/projects/${currentProjectId}/comments/${c.id}/resolve`, { method: "PATCH", body: JSON.stringify({ resolved: true }) });
        loadComments();
      };
      div.appendChild(document.createElement("br"));
      div.appendChild(btn);
    }
    list.appendChild(div);
  });
}

document.getElementById("addCommentForm").addEventListener("submit", async (e) => {
  e.preventDefault();
  if (!activeFile) return toast("Open a file first.", "err");
  const fd = new FormData(e.target);
  try {
    await api(`/projects/${currentProjectId}/files/${activeFile.id}/comments`, {
      method: "POST",
      body: JSON.stringify({ lineNumber: Number(fd.get("lineNumber")), body: fd.get("body") }),
    });
    e.target.reset();
    loadComments();
  } catch (err) { toast(err.message, "err"); }
});

async function loadVersions() {
  if (!activeFile) return;
  const vers = await api(`/projects/${currentProjectId}/files/${activeFile.id}/versions`);
  const list = document.getElementById("versionsList");
  list.innerHTML = "";
  vers.forEach((v) => {
    const div = document.createElement("div");
    div.className = "list-card";
    div.innerHTML = `<strong>Version ${v.versionNumber}</strong><br><span class="hint">${new Date(v.createdAt).toLocaleString()}</span><br>`;
    const btn = document.createElement("button");
    btn.className = "icon-btn";
    btn.style.marginTop = "4px";
    btn.textContent = "Restore";
    btn.onclick = async () => {
      const restored = await api(`/projects/${currentProjectId}/files/${activeFile.id}/versions/${v.versionNumber}/restore`, { method: "POST" });
      toast(`Restored v${v.versionNumber} as v${restored.currentVersion}`);
      openFile(restored);
    };
    div.appendChild(btn);
    list.appendChild(div);
  });
}

async function loadScans() {
  if (!activeFile) return;
  const scans = await api(`/projects/${currentProjectId}/files/${activeFile.id}/scans`);
  const list = document.getElementById("scansList");
  const banner = document.getElementById("scanBanner");
  if (!scans.length) {
    list.innerHTML = '<div class="muted">Clean — no SAST or secret issues found.</div>';
    banner.classList.add("hidden");
    return;
  }
  list.innerHTML = "";
  scans.forEach((s) => {
    const div = document.createElement("div");
    div.className = "list-card";
    div.innerHTML = `<strong>[${s.severity}] ${s.ruleId}</strong> (Line ${s.lineNumber})<br>${s.message}`;
    list.appendChild(div);
  });
  banner.textContent = `${scans.length} security finding(s) detected in this file. Check the Scans tab.`;
  banner.classList.remove("hidden");
}

// ================= SECRET VAULT =================
async function loadVault() {
  const [status, secrets] = await Promise.all([
    api(`/projects/${currentProjectId}/vault/status`),
    api(`/projects/${currentProjectId}/vault/secrets`),
  ]);
  document.getElementById("vaultAlgoText").textContent = `Protected with ${status.algorithm}`;
  const tbody = document.getElementById("vaultTableBody");
  if (!secrets.length) {
    tbody.innerHTML = '<tr><td colspan="5" class="muted">No secrets stored yet.</td></tr>';
    return;
  }
  tbody.innerHTML = "";
  secrets.forEach((s) => {
    const tr = document.createElement("tr");
    tr.innerHTML = `
      <td><strong>${s.secretKey}</strong></td>
      <td><code>${s.maskedValue}</code></td>
      <td class="muted">${s.description || "—"}</td>
      <td class="hint">${new Date(s.updatedAt).toLocaleString()}</td>
      <td></td>
    `;
    const revBtn = document.createElement("button");
    revBtn.className = "btn btn-sm btn-outline";
    revBtn.textContent = "Reveal";
    revBtn.onclick = () => openRevealModal(s.secretKey);
    tr.children[4].appendChild(revBtn);
    tbody.appendChild(tr);
  });
}

document.getElementById("openAddSecretBtn").addEventListener("click", () => {
  if (!currentProjectId) return;
  openModal("Add Encrypted Secret", `
    <form id="modalSecretForm">
      <label>Key Name <input name="secretKey" required placeholder="STRIPE_API_KEY" /></label>
      <label>Secret Value <input name="value" type="password" required placeholder="sk_live_..." /></label>
      <label>Description <input name="description" placeholder="Optional note" /></label>
      <button type="submit" class="btn btn-primary full">Encrypt &amp; Save</button>
    </form>
  `);
  document.getElementById("modalSecretForm").onsubmit = async (e) => {
    e.preventDefault();
    try {
      await api(`/projects/${currentProjectId}/vault/secrets`, {
        method: "PUT",
        body: JSON.stringify(Object.fromEntries(new FormData(e.target))),
      });
      closeModal();
      loadVault();
      toast("Secret encrypted with ML-KEM-768 + AES-256-GCM.");
    } catch (err) { toast(err.message, "err"); }
  };
});

function openRevealModal(secretKey) {
  openModal(`Reveal ${secretKey}`, `
    <p class="muted">Re-authentication is required and logged to the audit trail.</p>
    <form id="modalRevealForm">
      <label>Account Password <input name="password" type="password" placeholder="Your password" /></label>
      <label>Or 2FA Code <input name="totpCode" placeholder="6-digit code" /></label>
      <button type="submit" class="btn btn-primary full">Verify &amp; Reveal</button>
    </form>
    <div id="revealedValueBox" class="list-card hidden" style="margin-top:12px;"></div>
  `);
  document.getElementById("modalRevealForm").onsubmit = async (e) => {
    e.preventDefault();
    try {
      const res = await api(`/projects/${currentProjectId}/vault/secrets/${encodeURIComponent(secretKey)}/reveal`, {
        method: "POST",
        body: JSON.stringify(Object.fromEntries(new FormData(e.target))),
      });
      const box = document.getElementById("revealedValueBox");
      box.textContent = `${res.secretKey} = ${res.value}`;
      box.classList.remove("hidden");
    } catch (err) { toast(err.message, "err"); }
  };
}

// ================= TASKS (KANBAN) =================
async function loadTasks() {
  const tasks = await api(`/projects/${currentProjectId}/tasks`);
  ["TODO", "IN_PROGRESS", "REVIEW", "DONE"].forEach((s) => (document.getElementById("col-" + s).innerHTML = ""));
  tasks.forEach((t) => {
    const col = document.getElementById("col-" + t.status);
    if (!col) return;
    const card = document.createElement("div");
    card.className = "task-card";
    card.innerHTML = `<h4>${t.title}</h4><span class="pill pill-muted">${t.priority}</span>`;
    const actions = document.createElement("div");
    actions.className = "task-actions";
    ["TODO", "IN_PROGRESS", "REVIEW", "DONE"].filter((s) => s !== t.status).forEach((nextStatus) => {
      const b = document.createElement("button");
      b.className = "icon-btn";
      b.textContent = nextStatus.replace("_", " ");
      b.onclick = async () => {
        try {
          await api(`/projects/${currentProjectId}/tasks/${t.id}/status`, {
            method: "PATCH",
            body: JSON.stringify({ status: nextStatus }),
          });
          loadTasks();
        } catch (err) { toast(err.message, "err"); }
      };
      actions.appendChild(b);
    });
    const timerBtn = document.createElement("button");
    timerBtn.className = "icon-btn";
    timerBtn.textContent = "Start Timer";
    timerBtn.onclick = async () => {
      if (timerBtn.textContent === "Start Timer") {
        await api(`/projects/${currentProjectId}/tasks/${t.id}/timer/start`, { method: "POST" });
        timerBtn.textContent = "Stop Timer";
        toast("Timer started.");
      } else {
        const res = await api(`/projects/${currentProjectId}/tasks/${t.id}/timer/stop`, { method: "POST" });
        timerBtn.textContent = "Start Timer";
        toast(`Logged ${res.durationSeconds}s.`);
      }
    };
    actions.appendChild(timerBtn);
    card.appendChild(actions);
    col.appendChild(card);
  });
}

document.getElementById("openNewTaskBtn").addEventListener("click", () => {
  if (!currentProjectId) return;
  openModal("Create Task", `
    <form id="modalTaskForm">
      <label>Title <input name="title" required placeholder="Implement auth tests" /></label>
      <label>Description <input name="description" placeholder="Details" /></label>
      <label>Priority
        <select name="priority">
          <option value="MEDIUM">MEDIUM</option>
          <option value="HIGH">HIGH</option>
          <option value="URGENT">URGENT</option>
          <option value="LOW">LOW</option>
        </select>
      </label>
      <button type="submit" class="btn btn-primary full">Create Task</button>
    </form>
  `);
  document.getElementById("modalTaskForm").onsubmit = async (e) => {
    e.preventDefault();
    try {
      await api(`/projects/${currentProjectId}/tasks`, {
        method: "POST",
        body: JSON.stringify(Object.fromEntries(new FormData(e.target))),
      });
      closeModal();
      loadTasks();
      toast("Task created.");
    } catch (err) { toast(err.message, "err"); }
  };
});

document.getElementById("importIssuesBtn").addEventListener("click", async () => {
  try {
    await api(`/projects/${currentProjectId}/tasks/import-github-issues`, { method: "POST" });
    loadTasks();
    toast("Synced GitHub issues.");
  } catch (err) { toast(err.message, "err"); }
});

// ================= COMMS & NOTES =================
async function loadComms() {
  const [msgs, notes] = await Promise.all([
    api(`/projects/${currentProjectId}/chat`),
    api(`/projects/${currentProjectId}/notes`),
  ]);
  const feed = document.getElementById("chatMessages");
  feed.innerHTML = msgs.length ? "" : '<div class="muted">No messages yet.</div>';
  msgs.forEach((m) => {
    const div = document.createElement("div");
    div.className = "chat-bubble";
    div.innerHTML = `<div>${m.body}</div><div class="hint">${new Date(m.createdAt).toLocaleTimeString()}</div>`;
    feed.appendChild(div);
  });

  const hist = document.getElementById("notesHistory");
  hist.innerHTML = "";
  notes.forEach((n) => {
    const div = document.createElement("div");
    div.className = "list-card";
    div.innerHTML = `<strong>${n.title}</strong> — <span class="hint">${new Date(n.updatedAt).toLocaleString()}</span>`;
    div.style.cursor = "pointer";
    div.onclick = () => {
      document.getElementById("noteTitle").value = n.title;
      document.getElementById("noteContent").value = n.content;
    };
    hist.appendChild(div);
  });
}

document.getElementById("chatForm").addEventListener("submit", async (e) => {
  e.preventDefault();
  const body = new FormData(e.target).get("body");
  try {
    await api(`/projects/${currentProjectId}/chat`, { method: "POST", body: JSON.stringify({ body, encrypted: false }) });
    e.target.reset();
    loadComms();
    loadNotificationCount();
  } catch (err) { toast(err.message, "err"); }
});

document.getElementById("saveNoteBtn").addEventListener("click", async () => {
  const title = document.getElementById("noteTitle").value.trim();
  const content = document.getElementById("noteContent").value;
  if (!title) return toast("Enter a note title.", "err");
  try {
    await api(`/projects/${currentProjectId}/notes`, { method: "POST", body: JSON.stringify({ title, content }) });
    toast("Note saved.");
    loadComms();
  } catch (err) { toast(err.message, "err"); }
});

// ================= CONTRIBUTION ENGINE =================
async function loadContributions() {
  const [report, disputes] = await Promise.all([
    api(`/projects/${currentProjectId}/contributions`),
    api(`/projects/${currentProjectId}/contributions/disputes`),
  ]);
  document.getElementById("contribDisclaimer").textContent = report.disclaimer;
  const grid = document.getElementById("contribCards");
  grid.innerHTML = "";
  report.members.forEach((m) => {
    const card = document.createElement("div");
    card.className = "card";
    card.innerHTML = `
      <div class="card-head"><strong>${m.fullName} (@${m.username})</strong><span class="pill pill-green">${m.sharePercent}%</span></div>
      <div class="bar-track"><div class="bar-fill" style="width:${m.sharePercent}%"></div></div>
      <div class="muted">Score: <strong>${m.explainableScore}</strong> | Commits: ${m.commits} | PRs: ${m.pullRequests} | Tasks: ${m.tasksCompleted} | Saves: ${m.fileSaves} | Time: ${m.loggedMinutes}m</div>
      <div class="hint" style="margin-top:6px;">${m.evidenceFormula}</div>
    `;
    grid.appendChild(card);
  });

  const dList = document.getElementById("disputesList");
  dList.innerHTML = disputes.length ? "" : '<div class="muted">No score disputes.</div>';
  disputes.forEach((d) => {
    const div = document.createElement("div");
    div.className = "list-card";
    div.innerHTML = `<strong>${d.status}</strong> — ${d.reason}`;
    dList.appendChild(div);
  });
}

document.getElementById("calcSplitBtn").addEventListener("click", async () => {
  const budget = Number(document.getElementById("budgetInput").value);
  try {
    const rows = await api(`/projects/${currentProjectId}/contributions/pay-split?totalBudget=${budget}`);
    const list = document.getElementById("paySplitList");
    list.innerHTML = "";
    rows.forEach((r) => {
      const div = document.createElement("div");
      div.className = "list-card";
      div.textContent = `@${r.username} (${r.sharePercent}%) → $${r.payoutAmount}`;
      list.appendChild(div);
    });
  } catch (err) { toast(err.message, "err"); }
});

document.getElementById("disputeForm").addEventListener("submit", async (e) => {
  e.preventDefault();
  try {
    await api(`/projects/${currentProjectId}/contributions/disputes`, {
      method: "POST",
      body: JSON.stringify({ reason: new FormData(e.target).get("reason") }),
    });
    e.target.reset();
    loadContributions();
    toast("Dispute opened.");
  } catch (err) { toast(err.message, "err"); }
});

window.exportReport = async function (format) {
  if (!currentProjectId) return;
  try {
    const res = await api(`/projects/${currentProjectId}/contributions/export?format=${format}`, { rawResponse: true });
    const blob = await res.blob();
    const url = URL.createObjectURL(blob);
    const a = document.createElement("a");
    a.href = url;
    a.download = `contributions-${currentProjectId}.${format}`;
    a.click();
    URL.revokeObjectURL(url);
  } catch (err) { toast(err.message, "err"); }
};

// ================= SECURITY, MEMBERS & AUDIT =================
async function loadSecurityView() {
  const [members, logs, chain] = await Promise.all([
    api(`/projects/${currentProjectId}/members`),
    api(`/audit/project/${currentProjectId}`),
    api("/audit/verify"),
  ]);

  const badge = document.getElementById("chainBadge");
  badge.textContent = chain.valid ? `Chain Valid (${chain.totalRecords} logs)` : "Tampering Detected!";
  badge.className = "pill " + (chain.valid ? "pill-green" : "pill-muted");

  const mList = document.getElementById("membersList");
  mList.innerHTML = "";
  members.forEach((m) => {
    const div = document.createElement("div");
    div.className = "list-card";
    div.innerHTML = `<strong>${m.role}</strong> (${m.status}) — User ${m.userId.slice(0, 8)}...`;
    mList.appendChild(div);
  });

  const aList = document.getElementById("auditList");
  aList.innerHTML = logs.length ? "" : '<div class="muted">No project audit events yet.</div>';
  logs.slice(0, 20).forEach((l) => {
    const div = document.createElement("div");
    div.className = "list-card";
    div.innerHTML = `<strong>${l.action}</strong> <span class="hint">(${l.resourceType || "SYSTEM"})</span><br><span class="hint">${new Date(l.createdAt).toLocaleString()}</span>`;
    aList.appendChild(div);
  });
}

document.getElementById("verifyChainBtn").addEventListener("click", async () => {
  const res = await api("/audit/verify");
  toast(res.valid ? `Audit chain verified (${res.totalRecords} records).` : `Tampering at row ${res.brokenAtId}`, res.valid ? "ok" : "err");
  loadSecurityView();
});

document.getElementById("signBatchBtn").addEventListener("click", async () => {
  const res = await api("/audit/sign-batch", { method: "POST" });
  toast(`Signed latest batch with ${res.algorithm}`);
});

document.getElementById("createInviteBtn").addEventListener("click", () => {
  openModal("Invite Team Member", `
    <form id="modalInviteForm">
      <label>Email <input name="email" type="email" placeholder="teammate@company.com" /></label>
      <label>Role
        <select name="role">
          <option value="DEVELOPER">DEVELOPER</option>
          <option value="FREELANCER">FREELANCER</option>
          <option value="ADMIN">ADMIN</option>
          <option value="VIEWER">VIEWER</option>
        </select>
      </label>
      <button type="submit" class="btn btn-primary full">Generate Invite Link Token</button>
    </form>
    <div id="inviteResultBox" class="list-card hidden" style="margin-top:10px; word-break:break-all;"></div>
  `);
  document.getElementById("modalInviteForm").onsubmit = async (e) => {
    e.preventDefault();
    const fd = new FormData(e.target);
    const res = await api(`/projects/${currentProjectId}/invites`, {
      method: "POST",
      body: JSON.stringify({ email: fd.get("email"), role: fd.get("role"), expiresInHours: 72 }),
    });
    const box = document.getElementById("inviteResultBox");
    box.textContent = `Share this invite token: ${res.inviteToken}`;
    box.classList.remove("hidden");
  };
});

// ================= TOPBAR MODALS (PROJECTS, GITHUB, ACCOUNT/2FA, ALERTS) =================
document.getElementById("openNewProjectBtn").addEventListener("click", () => {
  openModal("Create New Project", `
    <form id="modalCreateProjForm">
      <label>Project Name <input name="name" required placeholder="AI Billing Platform" /></label>
      <label>URL Slug <input name="slug" required placeholder="ai-billing-platform" /></label>
      <label>Description <input name="description" placeholder="Invite-only secure workspace" /></label>
      <button type="submit" class="btn btn-primary full">Create Project</button>
    </form>
  `);
  document.getElementById("modalCreateProjForm").onsubmit = async (e) => {
    e.preventDefault();
    const body = Object.fromEntries(new FormData(e.target));
    body.inviteOnly = true;
    try {
      const p = await api("/projects", { method: "POST", body: JSON.stringify(body) });
      currentProjectId = p.id;
      closeModal();
      await loadProjects();
      toast(`Project "${p.name}" created!`);
    } catch (err) { toast(err.message, "err"); }
  };
});

document.getElementById("openJoinInviteBtn").addEventListener("click", () => {
  openModal("Join Project via Invite", `
    <form id="modalJoinForm">
      <label>Invite Token <input name="inviteToken" required placeholder="Paste invite token" /></label>
      <button type="submit" class="btn btn-primary full">Accept Invite</button>
    </form>
  `);
  document.getElementById("modalJoinForm").onsubmit = async (e) => {
    e.preventDefault();
    try {
      const m = await api("/projects/invites/accept", {
        method: "POST",
        body: JSON.stringify({ inviteToken: new FormData(e.target).get("inviteToken").trim() }),
      });
      currentProjectId = m.projectId;
      closeModal();
      await loadProjects();
      toast(`Joined project as ${m.role}!`);
    } catch (err) { toast(err.message, "err"); }
  };
});

document.getElementById("openGithubModalBtn").addEventListener("click", async () => {
  if (!currentProjectId) return toast("Select a project first.", "err");
  openModal("Import GitHub Repository", `<div id="ghModalInner" class="muted">Loading your GitHub repositories...</div>`);
  try {
    const repos = await api("/github/repos");
    const inner = document.getElementById("ghModalInner");
    inner.innerHTML = `
      <form id="modalImportGhForm">
        <label>Select Repository
          <select name="repoFullName">
            ${repos.map((r) => `<option value="${r.fullName}">${r.fullName} (${r.defaultBranch})</option>`).join("")}
          </select>
        </label>
        <label>Branch <input name="branch" value="main" /></label>
        <button type="submit" class="btn btn-primary full">Clone &amp; Import into Workspace</button>
      </form>
    `;
    document.getElementById("modalImportGhForm").onsubmit = async (e) => {
      e.preventDefault();
      try {
        const res = await api(`/github/projects/${currentProjectId}/import`, {
          method: "POST",
          body: JSON.stringify(Object.fromEntries(new FormData(e.target))),
        });
        closeModal();
        await loadFileTree();
        toast(`Imported ${res.importedFiles} files from ${res.repoFullName}!`);
      } catch (err) { toast(err.message, "err"); }
    };
  } catch (err) {
    document.getElementById("ghModalInner").textContent = err.message;
  }
});

document.getElementById("pushGithubBtn").addEventListener("click", () => {
  if (!currentProjectId) return;
  openModal("Commit & Push to GitHub", `
    <form id="modalPushGhForm">
      <label>Commit Message <input name="commitMessage" required value="Update from Quantum Workspace" /></label>
      <label>Branch <input name="branch" placeholder="Leave blank for default branch" /></label>
      <button type="submit" class="btn btn-primary full">Commit &amp; Push</button>
    </form>
  `);
  document.getElementById("modalPushGhForm").onsubmit = async (e) => {
    e.preventDefault();
    try {
      const res = await api(`/github/projects/${currentProjectId}/push`, {
        method: "POST",
        body: JSON.stringify(Object.fromEntries(new FormData(e.target))),
      });
      closeModal();
      toast(`Pushed to ${res.repoFullName} (${res.branch})`);
    } catch (err) { toast(err.message, "err"); }
  };
});

document.getElementById("accountSecBtn").addEventListener("click", async () => {
  const [devices, passkeys] = await Promise.all([api("/devices"), api("/auth/passkeys")]);
  openModal("Account Security (2FA, Passkeys & Devices)", `
    <div class="list-card">
      <strong>${currentUser.fullName}</strong> (${currentUser.email})<br>
      <span class="hint">2FA: ${currentUser.totpEnabled ? "Enabled" : "Disabled"} | Trust Score: ${currentUser.trustScore}/100</span>
    </div>
    <hr />
    <h4>Register Fingerprint / Face ID Passkey</h4>
    <form id="modalPasskeyForm" class="inline-row">
      <input name="deviceName" placeholder="My Laptop" required />
      <button type="submit" class="btn btn-sm btn-passkey">Register</button>
    </form>
    <p class="hint" style="margin-top:6px;">Registered passkeys: ${passkeys.length}</p>
    <hr />
    <h4>TOTP 2FA</h4>
    <button id="modalSetup2faBtn" class="btn btn-sm btn-outline">Setup 2FA Secret</button>
    <div id="modal2faBox" class="hidden" style="margin-top:8px;"></div>
    <hr />
    <h4>Active Devices (${devices.length})</h4>
    <div class="item-list">
      ${devices.map((d) => `<div class="list-card">${d.userAgent || "Web"} — ${d.ipAddress || "local"}</div>`).join("")}
    </div>
  `);

  document.getElementById("modalPasskeyForm").onsubmit = async (e) => {
    e.preventDefault();
    const deviceName = new FormData(e.target).get("deviceName");
    try {
      const opts = await api("/auth/passkeys/register/options", { method: "POST" });
      opts.challenge = b64urlToBuf(opts.challenge);
      opts.user.id = b64urlToBuf(opts.user.id);
      if (opts.excludeCredentials) opts.excludeCredentials = opts.excludeCredentials.map((c) => ({ ...c, id: b64urlToBuf(c.id) }));
      const cred = await navigator.credentials.create({ publicKey: opts });
      await api("/auth/passkeys/register/finish", {
        method: "POST",
        body: JSON.stringify({ credentialJson: serializeRegistrationCredential(cred), deviceName }),
      });
      toast("Passkey registered!");
      closeModal();
    } catch (err) { toast(err.message, "err"); }
  };

  document.getElementById("modalSetup2faBtn").onclick = async () => {
    const res = await api("/auth/2fa/setup", { method: "POST" });
    const box = document.getElementById("modal2faBox");
    box.classList.remove("hidden");
    box.innerHTML = `
      <div class="hint" style="word-break:break-all;">Authenticator Secret: <strong>${res.secret}</strong></div>
      <form id="modalEnable2faForm" class="inline-row" style="margin-top:6px;">
        <input name="code" required placeholder="6-digit code" />
        <button type="submit" class="btn btn-sm btn-primary">Enable</button>
      </form>
    `;
    document.getElementById("modalEnable2faForm").onsubmit = async (ev) => {
      ev.preventDefault();
      try {
        await api("/auth/2fa/enable", {
          method: "POST",
          body: JSON.stringify({ code: new FormData(ev.target).get("code") }),
        });
        toast("TOTP 2FA enabled!");
        closeModal();
      } catch (err) { toast(err.message, "err"); }
    };
  };
});

async function loadNotificationCount() {
  try {
    const unread = await api("/notifications?unreadOnly=true");
    const badge = document.getElementById("notifCount");
    badge.textContent = unread.length;
    badge.classList.toggle("hidden", unread.length === 0);
  } catch {}
}

document.getElementById("notifBtn").addEventListener("click", async () => {
  const list = await api("/notifications");
  openModal("Notifications", list.length
    ? `<div class="item-list">${list.map((n) => `<div class="list-card"><strong>${n.title}</strong><br><span class="muted">${n.body}</span></div>`).join("")}</div>`
    : '<p class="muted">No notifications yet.</p>');
});

function openModal(title, html) {
  document.getElementById("modalTitle").textContent = title;
  document.getElementById("modalBody").innerHTML = html;
  document.getElementById("modalBackdrop").classList.remove("hidden");
}

function closeModal() {
  document.getElementById("modalBackdrop").classList.add("hidden");
}
document.getElementById("modalCloseBtn").addEventListener("click", closeModal);
document.getElementById("modalBackdrop").addEventListener("click", (e) => {
  if (e.target.id === "modalBackdrop") closeModal();
});

// ================= BOOTSTRAP =================
(function bootstrap() {
  const params = new URLSearchParams(window.location.search);
  const oauthToken = params.get("oauthToken");
  if (oauthToken) {
    accessToken = oauthToken;
    localStorage.setItem("qcw_access_token", accessToken);
    window.history.replaceState({}, document.title, window.location.pathname);
    toast(`Signed in with ${params.get("provider") || "OAuth"}!`);
  }
  if (accessToken) {
    enterApp();
  }
})();
