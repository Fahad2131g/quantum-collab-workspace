"use client";

import React, { useState } from "react";
import { Fingerprint, GitBranch, Lock, Mail, Sparkles } from "lucide-react";
import {
  api,
  b64urlToBuf,
  getDeviceFp,
  serializeAssertionCredential,
  setTokens,
} from "@/lib/api";
import { ActionButton } from "./Spinner";

interface AuthScreenProps {
  onSuccess: () => void;
  notify: (msg: string, type?: "ok" | "err") => void;
}

export function AuthScreen({ onSuccess, notify }: AuthScreenProps) {
  const [tab, setTab] = useState<"login" | "register" | "reset">("login");
  const [loadingKey, setLoadingKey] = useState<string>("");

  // Login state
  const [loginEmail, setLoginEmail] = useState("");
  const [loginPassword, setLoginPassword] = useState("");
  const [totpCode, setTotpCode] = useState("");

  // Register state
  const [fullName, setFullName] = useState("");
  const [username, setUsername] = useState("");
  const [regEmail, setRegEmail] = useState("");
  const [regPassword, setRegPassword] = useState("");
  const [verifyToken, setVerifyToken] = useState("");

  // Reset state
  const [forgotEmail, setForgotEmail] = useState("");
  const [resetToken, setResetToken] = useState("");
  const [newPassword, setNewPassword] = useState("");

  async function handleLogin(e: React.FormEvent) {
    e.preventDefault();
    setLoadingKey("login");
    try {
      const res = await api<{ accessToken: string; refreshToken?: string }>("/auth/login", {
        method: "POST",
        noAuth: true,
        body: JSON.stringify({
          email: loginEmail,
          password: loginPassword,
          totpCode: totpCode || undefined,
          deviceFingerprint: getDeviceFp(),
        }),
      });
      setTokens(res.accessToken, res.refreshToken);
      notify("Signed in successfully.");
      onSuccess();
    } catch (err) {
      notify((err as Error).message, "err");
    } finally {
      setLoadingKey("");
    }
  }

  async function handlePasskeyLogin() {
    if (!loginEmail.trim()) {
      notify("Enter your email first to sign in with Fingerprint / Face ID.", "err");
      return;
    }
    setLoadingKey("passkey");
    try {
      const raw = await api<{ publicKeyCredentialRequestOptions?: PublicKeyCredentialRequestOptions } & PublicKeyCredentialRequestOptions>(
        `/auth/passkeys/login/options?email=${encodeURIComponent(loginEmail.trim())}`,
        { method: "POST", noAuth: true }
      );
      const opts = raw.publicKeyCredentialRequestOptions || raw;
      opts.challenge = b64urlToBuf(opts.challenge as unknown as string);
      if (opts.allowCredentials) {
        opts.allowCredentials = opts.allowCredentials.map((c) => ({
          ...c,
          id: b64urlToBuf(c.id as unknown as string),
        }));
      }
      const cred = (await navigator.credentials.get({ publicKey: opts })) as PublicKeyCredential | null;
      if (!cred) throw new Error("Passkey prompt cancelled");

      const res = await api<{ accessToken: string; refreshToken?: string }>("/auth/passkeys/login/finish", {
        method: "POST",
        noAuth: true,
        body: JSON.stringify({
          email: loginEmail.trim(),
          credentialJson: serializeAssertionCredential(cred),
        }),
      });
      setTokens(res.accessToken, res.refreshToken);
      notify("Verified with Passkey.");
      onSuccess();
    } catch (err) {
      notify((err as Error).message, "err");
    } finally {
      setLoadingKey("");
    }
  }

  async function handleOAuth(provider: "github" | "google") {
    setLoadingKey(provider);
    try {
      const res = await api<{ authorizeUrl: string }>(`/auth/oauth/${provider}/authorize`, {
        noAuth: true,
      });
      window.location.href = res.authorizeUrl;
    } catch (err) {
      notify((err as Error).message, "err");
      setLoadingKey("");
    }
  }

  async function handleRegister(e: React.FormEvent) {
    e.preventDefault();
    setLoadingKey("register");
    try {
      const res = await api<{ email: string }>("/auth/register", {
        method: "POST",
        noAuth: true,
        body: JSON.stringify({
          fullName,
          username,
          email: regEmail,
          password: regPassword,
          deviceFingerprint: getDeviceFp(),
        }),
      });
      setLoginEmail(res.email);
      notify(`Account created! Check your email (Mailpit) for ${res.email}'s verification token.`);
    } catch (err) {
      notify((err as Error).message, "err");
    } finally {
      setLoadingKey("");
    }
  }

  async function handleVerifyEmail() {
    if (!verifyToken.trim()) return;
    setLoadingKey("verify");
    try {
      await api(`/auth/verify-email?token=${encodeURIComponent(verifyToken.trim())}`, {
        method: "POST",
        noAuth: true,
      });
      notify("Email verified! You can sign in now.");
      setTab("login");
    } catch (err) {
      notify((err as Error).message, "err");
    } finally {
      setLoadingKey("");
    }
  }

  async function handleForgot(e: React.FormEvent) {
    e.preventDefault();
    setLoadingKey("forgot");
    try {
      const res = await api<{ message: string }>("/auth/forgot-password", {
        method: "POST",
        noAuth: true,
        body: JSON.stringify({ email: forgotEmail }),
      });
      notify(res.message);
    } catch (err) {
      notify((err as Error).message, "err");
    } finally {
      setLoadingKey("");
    }
  }

  async function handleReset(e: React.FormEvent) {
    e.preventDefault();
    setLoadingKey("reset");
    try {
      const res = await api<{ message: string }>("/auth/reset-password", {
        method: "POST",
        noAuth: true,
        body: JSON.stringify({ token: resetToken, newPassword }),
      });
      notify(res.message);
      setTab("login");
    } catch (err) {
      notify((err as Error).message, "err");
    } finally {
      setLoadingKey("");
    }
  }

  return (
    <div className="min-h-screen ambient-glow flex items-center justify-center p-4">
      <div className="w-full max-w-md rounded-2xl border border-slate-800/90 bg-[#0d1322]/90 backdrop-blur-xl p-7 shadow-[0_24px_80px_rgba(0,0,0,0.65)] animate-fade-in">
        {/* Brand */}
        <div className="flex items-center gap-3 mb-6">
          <div className="h-10 w-10 rounded-xl bg-gradient-to-br from-blue-500 to-amber-400 flex items-center justify-center shadow-[0_0_24px_rgba(59,130,246,0.4)]">
            <Sparkles className="w-5 h-5 text-slate-950" />
          </div>
          <div>
            <h1 className="text-lg font-semibold text-white tracking-tight">Quantum Workspace</h1>
            <p className="text-xs text-slate-400">Collaborative Cloud IDE &amp; Security Platform</p>
          </div>
        </div>

        {/* Tabs */}
        <div className="grid grid-cols-3 gap-1 rounded-xl bg-[#070b14] p-1 border border-slate-800/80 mb-5">
          {(["login", "register", "reset"] as const).map((t) => (
            <button
              key={t}
              type="button"
              onClick={() => setTab(t)}
              className={`rounded-lg py-2 text-xs font-medium transition-all cursor-pointer ${
                tab === t
                  ? "bg-blue-600 text-white shadow-[0_0_15px_rgba(59,130,246,0.35)]"
                  : "text-slate-400 hover:text-slate-200"
              }`}
            >
              {t === "login" ? "Sign In" : t === "register" ? "Register" : "Reset"}
            </button>
          ))}
        </div>

        {tab === "login" && (
          <form onSubmit={handleLogin} className="space-y-3.5 animate-fade-in">
            <div>
              <label className="block text-xs text-slate-300 mb-1">Email</label>
              <input
                type="email"
                required
                value={loginEmail}
                onChange={(e) => setLoginEmail(e.target.value)}
                placeholder="you@company.com"
                className="w-full rounded-lg border border-slate-800 bg-[#070b14] px-3 py-2 text-sm text-slate-100 focus:border-blue-500 focus:outline-none"
              />
            </div>
            <div>
              <label className="block text-xs text-slate-300 mb-1">Password</label>
              <input
                type="password"
                required
                value={loginPassword}
                onChange={(e) => setLoginPassword(e.target.value)}
                placeholder="••••••••"
                className="w-full rounded-lg border border-slate-800 bg-[#070b14] px-3 py-2 text-sm text-slate-100 focus:border-blue-500 focus:outline-none"
              />
            </div>
            <div>
              <label className="block text-xs text-slate-400 mb-1">
                2FA Code <span className="text-slate-500">(if enabled)</span>
              </label>
              <input
                value={totpCode}
                onChange={(e) => setTotpCode(e.target.value)}
                placeholder="6-digit code"
                className="w-full rounded-lg border border-slate-800 bg-[#070b14] px-3 py-2 text-sm text-slate-100 focus:border-blue-500 focus:outline-none"
              />
            </div>

            <ActionButton type="submit" loading={loadingKey === "login"} className="w-full py-2.5">
              <Lock className="w-4 h-4" /> Sign In
            </ActionButton>

            <div className="relative py-2 flex items-center">
              <div className="flex-grow border-t border-slate-800" />
              <span className="px-3 text-[11px] uppercase tracking-wider text-slate-500">or</span>
              <div className="flex-grow border-t border-slate-800" />
            </div>

            <ActionButton
              type="button"
              variant="amber"
              loading={loadingKey === "passkey"}
              onClick={handlePasskeyLogin}
              className="w-full py-2.5"
            >
              <Fingerprint className="w-4 h-4" /> Sign in with Fingerprint / Face ID
            </ActionButton>

            <div className="grid grid-cols-2 gap-2.5 pt-1">
              <ActionButton
                type="button"
                variant="outline"
                loading={loadingKey === "github"}
                onClick={() => handleOAuth("github")}
              >
                <GitBranch className="w-4 h-4 text-blue-400" /> GitHub
              </ActionButton>
              <ActionButton
                type="button"
                variant="outline"
                loading={loadingKey === "google"}
                onClick={() => handleOAuth("google")}
              >
                <Mail className="w-4 h-4 text-amber-400" /> Google
              </ActionButton>
            </div>
          </form>
        )}

        {tab === "register" && (
          <div className="space-y-4 animate-fade-in">
            <form onSubmit={handleRegister} className="space-y-3">
              <input
                required
                value={fullName}
                onChange={(e) => setFullName(e.target.value)}
                placeholder="Full Name"
                className="w-full rounded-lg border border-slate-800 bg-[#070b14] px-3 py-2 text-sm text-slate-100 focus:border-blue-500 focus:outline-none"
              />
              <input
                required
                value={username}
                onChange={(e) => setUsername(e.target.value)}
                placeholder="Username"
                className="w-full rounded-lg border border-slate-800 bg-[#070b14] px-3 py-2 text-sm text-slate-100 focus:border-blue-500 focus:outline-none"
              />
              <input
                type="email"
                required
                value={regEmail}
                onChange={(e) => setRegEmail(e.target.value)}
                placeholder="Email"
                className="w-full rounded-lg border border-slate-800 bg-[#070b14] px-3 py-2 text-sm text-slate-100 focus:border-blue-500 focus:outline-none"
              />
              <input
                type="password"
                required
                minLength={8}
                value={regPassword}
                onChange={(e) => setRegPassword(e.target.value)}
                placeholder="Password (min 8 chars)"
                className="w-full rounded-lg border border-slate-800 bg-[#070b14] px-3 py-2 text-sm text-slate-100 focus:border-blue-500 focus:outline-none"
              />
              <ActionButton type="submit" loading={loadingKey === "register"} className="w-full py-2.5">
                Create Account
              </ActionButton>
            </form>

            <div className="pt-3 border-t border-slate-800">
              <p className="text-xs text-slate-400 mb-2">Verify your email token:</p>
              <div className="flex gap-2">
                <input
                  value={verifyToken}
                  onChange={(e) => setVerifyToken(e.target.value)}
                  placeholder="Paste verification token"
                  className="flex-1 rounded-lg border border-slate-800 bg-[#070b14] px-3 py-1.5 text-sm text-slate-100 focus:border-blue-500 focus:outline-none"
                />
                <ActionButton
                  type="button"
                  variant="secondary"
                  loading={loadingKey === "verify"}
                  onClick={handleVerifyEmail}
                >
                  Verify
                </ActionButton>
              </div>
            </div>
          </div>
        )}

        {tab === "reset" && (
          <div className="space-y-4 animate-fade-in">
            <form onSubmit={handleForgot} className="space-y-2.5">
              <input
                type="email"
                required
                value={forgotEmail}
                onChange={(e) => setForgotEmail(e.target.value)}
                placeholder="Account email"
                className="w-full rounded-lg border border-slate-800 bg-[#070b14] px-3 py-2 text-sm text-slate-100 focus:border-blue-500 focus:outline-none"
              />
              <ActionButton type="submit" variant="secondary" loading={loadingKey === "forgot"} className="w-full">
                Send Reset Token
              </ActionButton>
            </form>
            <div className="border-t border-slate-800 pt-3">
              <form onSubmit={handleReset} className="space-y-2.5">
                <input
                  required
                  value={resetToken}
                  onChange={(e) => setResetToken(e.target.value)}
                  placeholder="Paste reset token"
                  className="w-full rounded-lg border border-slate-800 bg-[#070b14] px-3 py-2 text-sm text-slate-100 focus:border-blue-500 focus:outline-none"
                />
                <input
                  type="password"
                  required
                  minLength={8}
                  value={newPassword}
                  onChange={(e) => setNewPassword(e.target.value)}
                  placeholder="New password (min 8 chars)"
                  className="w-full rounded-lg border border-slate-800 bg-[#070b14] px-3 py-2 text-sm text-slate-100 focus:border-blue-500 focus:outline-none"
                />
                <ActionButton type="submit" loading={loadingKey === "reset"} className="w-full">
                  Update Password
                </ActionButton>
              </form>
            </div>
          </div>
        )}
      </div>
    </div>
  );
}
