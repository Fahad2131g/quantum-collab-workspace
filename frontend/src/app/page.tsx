"use client";

import React, { useCallback, useEffect, useState } from "react";
import { AuthScreen } from "@/components/AuthScreen";
import { WorkspaceIde } from "@/components/WorkspaceIde";
import { getToken, setTokens } from "@/lib/api";

interface ToastItem {
  id: number;
  msg: string;
  type: "ok" | "err";
}

export default function HomePage() {
  const [authenticated, setAuthenticated] = useState<boolean>(false);
  const [ready, setReady] = useState<boolean>(false);
  const [toasts, setToasts] = useState<ToastItem[]>([]);

  const notify = useCallback((msg: string, type: "ok" | "err" = "ok") => {
    const id = Date.now() + Math.random();
    setToasts((prev) => [...prev, { id, msg, type }]);
    setTimeout(() => {
      setToasts((prev) => prev.filter((t) => t.id !== id));
    }, 4500);
  }, []);

  useEffect(() => {
    const params = new URLSearchParams(window.location.search);
    const oauthToken = params.get("oauthToken");
    const provider = params.get("provider");
    if (oauthToken) {
      setTokens(oauthToken);
      window.history.replaceState({}, document.title, window.location.pathname);
      notify(`Signed in with ${provider || "OAuth"}!`);
    }
    setAuthenticated(Boolean(getToken()));
    setReady(true);
  }, [notify]);

  return (
    <>
      <div className="fixed top-4 right-4 z-[9999] flex flex-col gap-2 pointer-events-none">
        {toasts.map((t) => (
          <div
            key={t.id}
            className={`pointer-events-auto max-w-sm rounded-xl border px-4 py-2.5 text-sm shadow-2xl backdrop-blur-md animate-fade-in ${
              t.type === "ok"
                ? "border-emerald-500/40 bg-slate-900/95 text-emerald-200"
                : "border-red-500/40 bg-slate-900/95 text-red-200"
            }`}
          >
            {t.msg}
          </div>
        ))}
      </div>

      {!ready ? (
        <div className="min-h-screen bg-[#070b14]" />
      ) : authenticated ? (
        <WorkspaceIde onSignedOut={() => setAuthenticated(false)} notify={notify} />
      ) : (
        <AuthScreen onSuccess={() => setAuthenticated(true)} notify={notify} />
      )}
    </>
  );
}
