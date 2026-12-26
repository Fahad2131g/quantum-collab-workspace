export const API_BASE = process.env.NEXT_PUBLIC_API_URL || "http://localhost:8080/api/v1";

export function getDeviceFp(): string {
  if (typeof window === "undefined") return "web-ssr";
  let fp = localStorage.getItem("qcw_device_fp");
  if (!fp) {
    fp = "web-" + crypto.randomUUID();
    localStorage.setItem("qcw_device_fp", fp);
  }
  return fp;
}

export function getToken(): string {
  if (typeof window === "undefined") return "";
  return localStorage.getItem("qcw_access_token") || "";
}

export function setTokens(accessToken: string, refreshToken?: string) {
  localStorage.setItem("qcw_access_token", accessToken);
  if (refreshToken) {
    localStorage.setItem("qcw_refresh_token", refreshToken);
  }
}

export function clearTokens() {
  localStorage.removeItem("qcw_access_token");
  localStorage.removeItem("qcw_refresh_token");
}

export async function api<T = unknown>(
  path: string,
  options: RequestInit & { noAuth?: boolean; rawResponse?: boolean } = {}
): Promise<T> {
  const headers: Record<string, string> = {
    ...(options.headers as Record<string, string> | undefined),
  };
  if (options.body && !(options.body instanceof FormData) && !headers["Content-Type"]) {
    headers["Content-Type"] = "application/json";
  }
  const token = getToken();
  if (token && !options.noAuth) {
    headers["Authorization"] = `Bearer ${token}`;
  }

  const res = await fetch(`${API_BASE}${path}`, { ...options, headers });
  if (options.rawResponse) {
    if (!res.ok) throw new Error(`Request failed (${res.status})`);
    return res as unknown as T;
  }

  const text = await res.text();
  let data: unknown = text;
  try {
    data = JSON.parse(text);
  } catch {
    // plain text fallback
  }

  if (!res.ok) {
    if (res.status === 401 && !options.noAuth && typeof window !== "undefined") {
      clearTokens();
    }
    const errObj = data as { message?: string; error?: string } | null;
    throw new Error(errObj?.message || errObj?.error || `HTTP ${res.status}`);
  }
  return data as T;
}

export function b64urlToBuf(b64url: string): ArrayBuffer {
  const pad = "=".repeat((4 - (b64url.length % 4)) % 4);
  const b64 = (b64url + pad).replace(/-/g, "+").replace(/_/g, "/");
  const raw = atob(b64);
  const buf = new Uint8Array(raw.length);
  for (let i = 0; i < raw.length; i++) buf[i] = raw.charCodeAt(i);
  return buf.buffer;
}

export function bufToB64url(buf: ArrayBuffer): string {
  const bytes = new Uint8Array(buf);
  let bin = "";
  for (let i = 0; i < bytes.length; i++) bin += String.fromCharCode(bytes[i]);
  return btoa(bin).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}

export function serializeRegistrationCredential(cred: PublicKeyCredential): string {
  const resp = cred.response as AuthenticatorAttestationResponse;
  return JSON.stringify({
    id: cred.id,
    rawId: bufToB64url(cred.rawId),
    type: cred.type,
    response: {
      attestationObject: bufToB64url(resp.attestationObject),
      clientDataJSON: bufToB64url(resp.clientDataJSON),
    },
    clientExtensionResults: cred.getClientExtensionResults ? cred.getClientExtensionResults() : {},
  });
}

export function serializeAssertionCredential(cred: PublicKeyCredential): string {
  const resp = cred.response as AuthenticatorAssertionResponse;
  return JSON.stringify({
    id: cred.id,
    rawId: bufToB64url(cred.rawId),
    type: cred.type,
    response: {
      authenticatorData: bufToB64url(resp.authenticatorData),
      clientDataJSON: bufToB64url(resp.clientDataJSON),
      signature: bufToB64url(resp.signature),
      userHandle: resp.userHandle ? bufToB64url(resp.userHandle) : null,
    },
    clientExtensionResults: cred.getClientExtensionResults ? cred.getClientExtensionResults() : {},
  });
}
