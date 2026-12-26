"use client";

import { Loader2 } from "lucide-react";
import React from "react";

export function Spinner({ className = "w-4 h-4" }: { className?: string }) {
  return <Loader2 className={`animate-spin ${className}`} />;
}

interface ActionButtonProps extends React.ButtonHTMLAttributes<HTMLButtonElement> {
  loading?: boolean;
  variant?: "primary" | "secondary" | "outline" | "amber" | "danger";
}

export function ActionButton({
  loading = false,
  variant = "primary",
  children,
  className = "",
  disabled,
  ...props
}: ActionButtonProps) {
  const styles: Record<string, string> = {
    primary:
      "bg-blue-600 hover:bg-blue-500 text-white shadow-[0_0_20px_rgba(59,130,246,0.28)]",
    secondary:
      "bg-slate-800 hover:bg-slate-700 text-slate-100 border border-slate-700",
    outline:
      "bg-transparent hover:bg-slate-800/70 text-slate-200 border border-slate-700/80",
    amber:
      "bg-amber-500/90 hover:bg-amber-400 text-slate-950 font-semibold shadow-[0_0_20px_rgba(245,158,11,0.25)]",
    danger:
      "bg-red-500/15 hover:bg-red-500/25 text-red-300 border border-red-500/35",
  };

  return (
    <button
      disabled={loading || disabled}
      className={`inline-flex items-center justify-center gap-2 rounded-lg px-4 py-2 text-sm font-medium transition-all duration-150 active:scale-[0.98] disabled:opacity-55 disabled:cursor-not-allowed cursor-pointer ${styles[variant]} ${className}`}
      {...props}
    >
      {loading && <Spinner className="w-4 h-4" />}
      {children}
    </button>
  );
}
