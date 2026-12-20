const API_BASE = "http://localhost:8080/api/v1";

let accessToken = localStorage.getItem("qcw_access_token") || "";
let refreshToken = localStorage.getItem("qcw_refresh_token") || "";

function getOrCreateDeviceFp() {
  let fp = localStorage.getItem("qcw_device_fp");
  if (!fp) {
    fp = "web-" + crypto.randomUUID();
    localStorage.setItem("qcw_device_fp", fp);
  }
  return fp;
}

const fp = getOrCreateDeviceFp();
document.getElementById("regDeviceFp").value = fp;
document.getElementById("loginDeviceFp").value = fp;

// Tabs
document.querySelectorAll(".tab").forEach((btn) => {
  btn.addEventListener("click", () => {
    document.querySelectorAll(".tab").forEach((b) => b.classList.remove("active"));
    document.querySelectorAll(".tab-panel").forEach((p) => p.classList.remove("active"));
    btn.classList.add("active");
    document.getElementById("tab-" + btn.dataset.tab).classList.add("active");
  });
});

function showAlert(msg, type = "ok") {
  const el = document.getElementById("alertBox");
  el.textContent = msg;
  el.className = "alert " + type;
}

function showJson(id, data) {
  const el = document.getElementById(id);
  el.textContent = typeof data === "string" ? data : JSON.stringify(data, null, 2);
  el.classList.remove("hidden");
}

function updateSessionUI() {
  const badge = document.getElementById("sessionBadge");
  const logoutBtn = document.getElementById("logoutBtn");
  if (accessToken) {
    badge.textContent = "Logged In (JWT Active)";
    badge.className = "badge badge-ok";
    logoutBtn.classList.remove("hidden");
  } else {
    badge.textContent = "Logged Out";
    badge.className = "badge badge-muted";
    logoutBtn.classList.add("hidden");
  }
}

async function api(path, options = {}) {
  const headers = { ...(options.headers || {}) };
  if (options.body && !headers["Content-Type"]) {
    headers["Content-Type"] = "application/json";
  }
  if (accessToken && !options.noAuth) {
    headers["Authorization"] = "Bearer " + accessToken;
  }
  const res = await fetch(API_BASE + path, { ...options, headers });
  const text = await res.text();
  let data;
  try { data = JSON.parse(text); } catch { data = text; }
  if (!res.ok) {
    const errMsg = (data && (data.message || data.error)) || `HTTP ${res.status}`;
    throw new Error(errMsg);
  }
  return data;
}

// WebAuthn Base64URL helpers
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

// 1. Register
document.getElementById("registerForm").addEventListener("submit", async (e) => {
  e.preventDefault();
  const fd = new FormData(e.target);
  try {
    const res = await api("/auth/register", {
      method: "POST",
      noAuth: true,
      body: JSON.stringify(Object.fromEntries(fd)),
    });
    showAlert(`Registered! Check Mailpit (http://localhost:8025) for ${res.email}'s verification token.`);
    document.getElementById("loginEmail").value = res.email;
  } catch (err) {
    showAlert("Register failed: " + err.message, "err");
  }
});

// 2. Verify Email
document.getElementById("verifyForm").addEventListener("submit", async (e) => {
  e.preventDefault();
  const token = new FormData(e.target).get("token").trim();
  try {
    const res = await api(`/auth/verify-email?token=${encodeURIComponent(token)}`, {
      method: "POST",
      noAuth: true,
    });
    showAlert(res.message || "Email verified! You can now log in.");
  } catch (err) {
    showAlert("Verify failed: " + err.message, "err");
  }
});

// 3. Login
document.getElementById("loginForm").addEventListener("submit", async (e) => {
  e.preventDefault();
  const body = Object.fromEntries(new FormData(e.target));
  try {
    const res = await api("/auth/login", {
      method: "POST",
      noAuth: true,
      body: JSON.stringify(body),
    });
    accessToken = res.accessToken;
    refreshToken = res.refreshToken;
    localStorage.setItem("qcw_access_token", accessToken);
    localStorage.setItem("qcw_refresh_token", refreshToken);
    updateSessionUI();
    showAlert("Logged in! JWT active & device recorded.");
  } catch (err) {
    showAlert("Login failed: " + err.message, "err");
  }
});

// Logout
document.getElementById("logoutBtn").addEventListener("click", async () => {
  try {
    if (refreshToken) {
      await api("/auth/logout", {
        method: "POST",
        noAuth: true,
        body: JSON.stringify({ refreshToken }),
      });
    }
  } catch {}
  accessToken = "";
  refreshToken = "";
  localStorage.removeItem("qcw_access_token");
  localStorage.removeItem("qcw_refresh_token");
  updateSessionUI();
  showAlert("Logged out.");
});

// Passkey Registration (REAL Windows Hello / Face ID / Fingerprint)
document.getElementById("registerPasskeyForm").addEventListener("submit", async (e) => {
  e.preventDefault();
  if (!window.PublicKeyCredential) {
    showAlert("WebAuthn is not supported in this browser.", "err");
    return;
  }
  const deviceName = new FormData(e.target).get("deviceName");
  try {
    const opts = await api("/auth/passkeys/register/options", { method: "POST" });
    opts.challenge = b64urlToBuf(opts.challenge);
    opts.user.id = b64urlToBuf(opts.user.id);
    if (opts.excludeCredentials) {
      opts.excludeCredentials = opts.excludeCredentials.map((c) => ({ ...c, id: b64urlToBuf(c.id) }));
    }
    const cred = await navigator.credentials.create({ publicKey: opts });
    const saved = await api("/auth/passkeys/register/finish", {
      method: "POST",
      body: JSON.stringify({ credentialJson: serializeRegistrationCredential(cred), deviceName }),
    });
    showAlert(`Passkey registered & verified! (${saved.deviceName})`);
    loadPasskeys();
  } catch (err) {
    showAlert("Passkey registration failed: " + err.message, "err");
  }
});

// Passkey Login (REAL Windows Hello / Face ID / Fingerprint)
document.getElementById("passkeyLoginBtn").addEventListener("click", async () => {
  const email = document.getElementById("loginEmail").value.trim();
  if (!email) {
    showAlert("Enter your email in the Login box first.", "err");
    return;
  }
  try {
    const raw = await api(`/auth/passkeys/login/options?email=${encodeURIComponent(email)}`, {
      method: "POST",
      noAuth: true,
    });
    const pkOpts = raw.publicKeyCredentialRequestOptions || raw;
    pkOpts.challenge = b64urlToBuf(pkOpts.challenge);
    if (pkOpts.allowCredentials) {
      pkOpts.allowCredentials = pkOpts.allowCredentials.map((c) => ({ ...c, id: b64urlToBuf(c.id) }));
    }
    const cred = await navigator.credentials.get({ publicKey: pkOpts });
    const res = await api("/auth/passkeys/login/finish", {
      method: "POST",
      noAuth: true,
      body: JSON.stringify({ email, credentialJson: serializeAssertionCredential(cred) }),
    });
    accessToken = res.accessToken;
    localStorage.setItem("qcw_access_token", accessToken);
    updateSessionUI();
    showAlert("Passkey verified cryptographically! Logged in via FIDO2.");
  } catch (err) {
    showAlert("Passkey login failed: " + err.message, "err");
  }
});

// OAuth Redirect Login
document.getElementById("oauthGithubBtn").addEventListener("click", async () => {
  try {
    const res = await api("/auth/oauth/github/authorize", { noAuth: true });
    if (!res.configured) {
      showJson("oauthOutput", res);
      showAlert("GitHub OAuth credentials are not loaded in backend yet.", "err");
      return;
    }
    window.location.href = res.authorizeUrl;
  } catch (err) { showAlert(err.message, "err"); }
});
document.getElementById("oauthGoogleBtn").addEventListener("click", async () => {
  try {
    const res = await api("/auth/oauth/google/authorize", { noAuth: true });
    if (!res.configured) {
      showJson("oauthOutput", res);
      showAlert("Google OAuth credentials are not loaded in backend yet.", "err");
      return;
    }
    window.location.href = res.authorizeUrl;
  } catch (err) { showAlert(err.message, "err"); }
});

// Handle OAuth callback redirect (?oauthToken=...&provider=...)
(function handleOAuthRedirect() {
  const params = new URLSearchParams(window.location.search);
  const oauthToken = params.get("oauthToken");
  const provider = params.get("provider");
  if (oauthToken) {
    accessToken = oauthToken;
    localStorage.setItem("qcw_access_token", accessToken);
    window.history.replaceState({}, document.title, window.location.pathname);
    updateSessionUI();
    showAlert(`Signed in successfully with ${provider || "OAuth"}!`);
  }
})();

// GitHub Repos
document.getElementById("loadGithubReposBtn").addEventListener("click", async () => {
  try {
    const repos = await api("/github/repos");
    showJson("githubReposOutput", repos);
    showAlert(`Loaded ${repos.length} GitHub repositories.`);
  } catch (err) {
    showAlert("GitHub repos failed: " + err.message, "err");
  }
});

// Profile / 2FA / Passkeys / Devices
document.getElementById("refreshMeBtn").addEventListener("click", async () => {
  try { showJson("profileOutput", await api("/auth/me")); }
  catch (err) { showAlert(err.message, "err"); }
});

document.getElementById("setup2faBtn").addEventListener("click", async () => {
  try { showJson("totpSetupOutput", await api("/auth/2fa/setup", { method: "POST" })); }
  catch (err) { showAlert(err.message, "err"); }
});

document.getElementById("enable2faForm").addEventListener("submit", async (e) => {
  e.preventDefault();
  const code = new FormData(e.target).get("code").trim();
  try {
    const res = await api("/auth/2fa/enable", { method: "POST", body: JSON.stringify({ code }) });
    showJson("recoveryOutput", res);
    showAlert("TOTP 2FA enabled! Save your recovery codes.");
  } catch (err) {
    showAlert(err.message, "err");
  }
});

async function loadPasskeys() {
  try { showJson("passkeyListOutput", await api("/auth/passkeys")); }
  catch (err) { showAlert(err.message, "err"); }
}
document.getElementById("listPasskeysBtn").addEventListener("click", loadPasskeys);

document.getElementById("listDevicesBtn").addEventListener("click", async () => {
  try {
    const devices = await api("/devices");
    const box = document.getElementById("devicesList");
    if (!devices.length) { box.textContent = "No devices recorded."; return; }
    box.innerHTML = "";
    devices.forEach((d) => {
      const row = document.createElement("div");
      row.className = "device-row";
      row.innerHTML = `<div><strong>${d.ipAddress || "unknown"}</strong> — ${d.userAgent || "web"}<br><span class="muted">Last seen: ${d.lastSeenAt}</span></div>`;
      const btn = document.createElement("button");
      btn.className = "btn btn-danger";
      btn.textContent = "Revoke";
      btn.onclick = async () => {
        await api(`/devices/${d.id}`, { method: "DELETE" });
        showAlert("Device revoked.");
        document.getElementById("listDevicesBtn").click();
      };
      row.appendChild(btn);
      box.appendChild(row);
    });
  } catch (err) {
    showAlert(err.message, "err");
  }
});

// Projects / Invites / ACL
document.getElementById("createProjectForm").addEventListener("submit", async (e) => {
  e.preventDefault();
  const body = Object.fromEntries(new FormData(e.target));
  body.inviteOnly = true;
  try {
    const proj = await api("/projects", { method: "POST", body: JSON.stringify(body) });
    showJson("projectOutput", proj);
    document.getElementById("enterProjectId").value = proj.id;
    document.getElementById("inviteProjectId").value = proj.id;
    document.getElementById("aclProjectId").value = proj.id;
    showAlert(`Project created! ID auto-filled: ${proj.id}`);
  } catch (err) { showAlert(err.message, "err"); }
});

document.getElementById("enterProjectForm").addEventListener("submit", async (e) => {
  e.preventDefault();
  const fd = new FormData(e.target);
  const id = fd.get("projectId").trim();
  const totpCode = fd.get("totpCode").trim();
  try {
    const res = await api(`/projects/${id}/enter`, { method: "POST", body: JSON.stringify({ totpCode }) });
    showJson("enterOutput", res);
    showAlert(`Entered project as ${res.role} (${res.trustStatus})`);
  } catch (err) { showAlert(err.message, "err"); }
});

document.getElementById("createInviteForm").addEventListener("submit", async (e) => {
  e.preventDefault();
  const fd = new FormData(e.target);
  const projectId = fd.get("projectId").trim();
  try {
    const res = await api(`/projects/${projectId}/invites`, {
      method: "POST",
      body: JSON.stringify({ email: fd.get("email"), role: fd.get("role"), expiresInHours: 72 }),
    });
    showJson("inviteOutput", res);
    showAlert("Invite token created!");
  } catch (err) { showAlert(err.message, "err"); }
});

document.getElementById("acceptInviteForm").addEventListener("submit", async (e) => {
  e.preventDefault();
  const inviteToken = new FormData(e.target).get("inviteToken").trim();
  try {
    const res = await api("/projects/invites/accept", { method: "POST", body: JSON.stringify({ inviteToken }) });
    showAlert(`Joined project ${res.projectId} as ${res.role}!`);
  } catch (err) { showAlert(err.message, "err"); }
});

document.getElementById("aclCheckForm").addEventListener("submit", async (e) => {
  e.preventDefault();
  const fd = new FormData(e.target);
  try {
    const res = await api("/acl/check", {
      method: "POST",
      body: JSON.stringify({
        projectId: fd.get("projectId").trim(),
        action: fd.get("action"),
        resourcePath: fd.get("resourcePath").trim(),
      }),
    });
    showJson("aclOutput", res);
  } catch (err) { showAlert(err.message, "err"); }
});

// Audit & Guard
document.getElementById("verifyAuditBtn").addEventListener("click", async () => {
  try { showJson("auditOutput", await api("/audit/verify")); }
  catch (err) { showAlert(err.message, "err"); }
});

document.getElementById("signBatchBtn").addEventListener("click", async () => {
  try { showJson("auditOutput", await api("/audit/sign-batch", { method: "POST" })); }
  catch (err) { showAlert(err.message, "err"); }
});

document.getElementById("guardStatusBtn").addEventListener("click", async () => {
  try { showJson("guardStatusOutput", await api("/guard/status", { noAuth: true })); }
  catch (err) { showAlert(err.message, "err"); }
});

document.getElementById("guardCheckForm").addEventListener("submit", async (e) => {
  e.preventDefault();
  const body = Object.fromEntries(new FormData(e.target));
  try { showJson("guardCheckOutput", await api("/guard/check", { method: "POST", noAuth: true, body: JSON.stringify(body) })); }
  catch (err) { showAlert(err.message, "err"); }
});

updateSessionUI();
