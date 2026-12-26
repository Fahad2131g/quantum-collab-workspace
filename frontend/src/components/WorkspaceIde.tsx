"use client";

import React, { useCallback, useEffect, useRef, useState } from "react";
import Editor, { OnMount } from "@monaco-editor/react";
import {
  BarChart3,
  Bell,
  CheckCircle2,
  Code2,
  Download,
  FilePlus2,
  FolderPlus,
  GitBranch,
  KeyRound,
  KanbanSquare,
  LogOut,
  MessageSquare,
  Play,
  Plus,
  Save,
  ShieldCheck,
  Sparkles,
  Terminal,
  UserCheck,
  Wand2,
  X,
} from "lucide-react";
import {
  api,
  b64urlToBuf,
  clearTokens,
  serializeRegistrationCredential,
} from "@/lib/api";
import { FileTree, WorkspaceFileItem } from "./FileTree";
import { ActionButton, Spinner } from "./Spinner";

interface UserProfile {
  id: string;
  email: string;
  username: string;
  fullName: string;
  totpEnabled: boolean;
  trustScore: number;
}

interface Project {
  id: string;
  name: string;
  slug: string;
}

interface FileVersion {
  id: string;
  versionNumber: number;
  createdAt: string;
}

interface ScanFinding {
  id: string;
  severity: string;
  ruleId: string;
  lineNumber: number;
  message: string;
}

interface LineComment {
  id: string;
  lineNumber: number;
  body: string;
  resolved: boolean;
}

interface MaskedSecret {
  id: string;
  secretKey: string;
  maskedValue: string;
  description?: string;
  updatedAt: string;
}

interface TaskItem {
  id: string;
  title: string;
  priority: string;
  status: "TODO" | "IN_PROGRESS" | "REVIEW" | "DONE";
}

interface ChatMessage {
  id: string;
  body: string;
  createdAt: string;
}

interface SharedNote {
  id: string;
  title: string;
  content: string;
  updatedAt: string;
}

interface MemberContrib {
  userId: string;
  username: string;
  fullName: string;
  commits: number;
  pullRequests: number;
  tasksCompleted: number;
  fileSaves: number;
  loggedMinutes: number;
  explainableScore: number;
  sharePercent: number;
  evidenceFormula: string;
}

interface AuditLogItem {
  id: number;
  action: string;
  resourceType?: string;
  createdAt: string;
}

interface ProjectMember {
  id: string;
  userId: string;
  role: string;
  status: string;
}

interface Props {
  onSignedOut: () => void;
  notify: (msg: string, type?: "ok" | "err") => void;
}

type ViewId = "ide" | "vault" | "tasks" | "comms" | "analytics" | "security";

export function WorkspaceIde({ onSignedOut, notify }: Props) {
  const [user, setUser] = useState<UserProfile | null>(null);
  const [projects, setProjects] = useState<Project[]>([]);
  const [projectId, setProjectId] = useState<string>("");
  const [view, setView] = useState<ViewId>("ide");
  const [busy, setBusy] = useState<string>("");
  const [unreadCount, setUnreadCount] = useState<number>(0);

  // IDE state
  const [files, setFiles] = useState<WorkspaceFileItem[]>([]);
  const [openTabs, setOpenTabs] = useState<WorkspaceFileItem[]>([]);
  const [activeFile, setActiveFile] = useState<WorkspaceFileItem | null>(null);
  const [editorContent, setEditorContent] = useState<string>("");
  const [showConsole, setShowConsole] = useState<boolean>(false);
  const [runOutput, setRunOutput] = useState<string>("");
  const [previewHtml, setPreviewHtml] = useState<string>("");
  const [inspTab, setInspTab] = useState<"comments" | "versions" | "scans">("comments");
  const [comments, setComments] = useState<LineComment[]>([]);
  const [versions, setVersions] = useState<FileVersion[]>([]);
  const [scans, setScans] = useState<ScanFinding[]>([]);
  const [scanAlert, setScanAlert] = useState<string>("");
  const [commentLine, setCommentLine] = useState<number>(1);
  const [commentBody, setCommentBody] = useState<string>("");
  const editorRef = useRef<Parameters<OnMount>[0] | null>(null);

  // Vault state
  const [vaultAlgo, setVaultAlgo] = useState<string>("ML-KEM-768 (NIST FIPS 203) + AES-256-GCM");
  const [secrets, setSecrets] = useState<MaskedSecret[]>([]);

  // Tasks state
  const [tasks, setTasks] = useState<TaskItem[]>([]);
  const [activeTimerTask, setActiveTimerTask] = useState<string>("");

  // Comms state
  const [chatMsgs, setChatMsgs] = useState<ChatMessage[]>([]);
  const [chatInput, setChatInput] = useState<string>("");
  const [notes, setNotes] = useState<SharedNote[]>([]);
  const [noteTitle, setNoteTitle] = useState<string>("");
  const [noteContent, setNoteContent] = useState<string>("");

  // Analytics state
  const [contribMembers, setContribMembers] = useState<MemberContrib[]>([]);
  const [contribDisclaimer, setContribDisclaimer] = useState<string>("");
  const [budget, setBudget] = useState<number>(1000);
  const [paySplits, setPaySplits] = useState<{ username: string; sharePercent: number; payoutAmount: number }[]>([]);
  const [disputeReason, setDisputeReason] = useState<string>("");
  const [disputes, setDisputes] = useState<{ id: string; status: string; reason: string }[]>([]);

  // Security / Audit state
  const [members, setMembers] = useState<ProjectMember[]>([]);
  const [auditLogs, setAuditLogs] = useState<AuditLogItem[]>([]);
  const [chainValid, setChainValid] = useState<{ valid: boolean; totalRecords: number } | null>(null);

  // Modals
  const [modal, setModal] = useState<string>("");
  const [modalInput1, setModalInput1] = useState<string>("");
  const [modalInput2, setModalInput2] = useState<string>("");
  const [modalInput3, setModalInput3] = useState<string>("");
  const [modalResult, setModalResult] = useState<string>("");
  const [ghRepos, setGhRepos] = useState<{ fullName: string; defaultBranch: string }[]>([]);
  const [revealKey, setRevealKey] = useState<string>("");
  const [notifications, setNotifications] = useState<{ id: string; title: string; body: string }[]>([]);
  const [devices, setDevices] = useState<{ id: string; userAgent?: string; ipAddress?: string }[]>([]);
  const [totpSecret, setTotpSecret] = useState<string>("");

  const loadProjects = useCallback(async (preferredId?: string) => {
    const list = await api<Project[]>("/projects");
    setProjects(list);
    if (list.length === 0) {
      setProjectId("");
      return;
    }
    const saved = preferredId || localStorage.getItem("qcw_project_id") || "";
    const chosen = list.some((p) => p.id === saved) ? saved : list[0].id;
    setProjectId(chosen);
    localStorage.setItem("qcw_project_id", chosen);
  }, []);

  useEffect(() => {
    (async () => {
      try {
        const me = await api<UserProfile>("/auth/me");
        setUser(me);
        await loadProjects();
        const unread = await api<unknown[]>("/notifications?unreadOnly=true");
        setUnreadCount(unread.length);
      } catch {
        clearTokens();
        onSignedOut();
      }
    })();
  }, [loadProjects, onSignedOut]);

  const loadFiles = useCallback(async (pid: string) => {
    const list = await api<WorkspaceFileItem[]>(`/projects/${pid}/files`);
    setFiles(list);
  }, []);

  const loadViewData = useCallback(
    async (v: ViewId, pid: string) => {
      if (!pid) return;
      try {
        if (v === "ide") await loadFiles(pid);
        if (v === "vault") {
          const [st, sec] = await Promise.all([
            api<{ algorithm: string }>(`/projects/${pid}/vault/status`),
            api<MaskedSecret[]>(`/projects/${pid}/vault/secrets`),
          ]);
          setVaultAlgo(st.algorithm);
          setSecrets(sec);
        }
        if (v === "tasks") {
          setTasks(await api<TaskItem[]>(`/projects/${pid}/tasks`));
        }
        if (v === "comms") {
          const [c, n] = await Promise.all([
            api<ChatMessage[]>(`/projects/${pid}/chat`),
            api<SharedNote[]>(`/projects/${pid}/notes`),
          ]);
          setChatMsgs(c);
          setNotes(n);
        }
        if (v === "analytics") {
          const [rep, disp] = await Promise.all([
            api<{ disclaimer: string; members: MemberContrib[] }>(`/projects/${pid}/contributions`),
            api<{ id: string; status: string; reason: string }[]>(`/projects/${pid}/contributions/disputes`),
          ]);
          setContribDisclaimer(rep.disclaimer);
          setContribMembers(rep.members);
          setDisputes(disp);
        }
        if (v === "security") {
          const [m, logs, chain] = await Promise.all([
            api<ProjectMember[]>(`/projects/${pid}/members`),
            api<AuditLogItem[]>(`/audit/project/${pid}`),
            api<{ valid: boolean; totalRecords: number }>("/audit/verify"),
          ]);
          setMembers(m);
          setAuditLogs(logs);
          setChainValid(chain);
        }
      } catch (err) {
        notify((err as Error).message, "err");
      }
    },
    [loadFiles, notify]
  );

  useEffect(() => {
    if (projectId) {
      loadViewData(view, projectId);
    }
  }, [projectId, view, loadViewData]);

  async function openFile(f: WorkspaceFileItem) {
    if (f.folder || !projectId) return;
    setBusy(`open-${f.id}`);
    setScanAlert("");
    try {
      const res = await api<Response>(`/projects/${projectId}/files/${f.id}/download`, {
        rawResponse: true,
      });
      const text = await res.text();
      setActiveFile(f);
      setOpenTabs((prev) => (prev.some((t) => t.id === f.id) ? prev : [...prev, f]));
      setEditorContent(text);
      const [c, v, s] = await Promise.all([
        api<LineComment[]>(`/projects/${projectId}/files/${f.id}/comments`),
        api<FileVersion[]>(`/projects/${projectId}/files/${f.id}/versions`),
        api<ScanFinding[]>(`/projects/${projectId}/files/${f.id}/scans`),
      ]);
      setComments(c);
      setVersions(v);
      setScans(s);
    } catch (err) {
      notify((err as Error).message, "err");
    } finally {
      setBusy("");
    }
  }

  function closeTab(fileId: string) {
    setOpenTabs((prev) => {
      const next = prev.filter((t) => t.id !== fileId);
      if (activeFile?.id === fileId) {
        const fallback = next[next.length - 1] || null;
        if (fallback) {
          openFile(fallback);
        } else {
          setActiveFile(null);
          setEditorContent("");
        }
      }
      return next;
    });
  }

  function runCurrentFile() {
    if (!activeFile) return notify("Open a file to run.", "err");
    setShowConsole(true);
    const lang = detectLang(activeFile.path);
    setPreviewHtml("");
    if (lang === "html") {
      setPreviewHtml(editorContent);
      setRunOutput(`Rendered HTML preview for ${activeFile.path}`);
      return;
    }
    if (lang === "javascript") {
      const logs: string[] = [];
      try {
        const mockConsole = {
          log: (...args: unknown[]) => logs.push(args.map((a) => (typeof a === "object" ? JSON.stringify(a) : String(a))).join(" ")),
          error: (...args: unknown[]) => logs.push("ERR: " + args.map(String).join(" ")),
          warn: (...args: unknown[]) => logs.push("WARN: " + args.map(String).join(" ")),
        };
        const fn = new Function("console", editorContent);
        fn(mockConsole);
        setRunOutput(logs.length ? logs.join("\n") : "(Finished with no console output)");
      } catch (err) {
        setRunOutput("Runtime Error: " + (err as Error).message);
      }
      return;
    }
    setRunOutput(
      `[${lang.toUpperCase()} — ${activeFile.path}]\nBrowser preview supports HTML & JavaScript now.\nPython / Java / Node container execution will run in the Docker Sandbox (Section 4).`
    );
  }

  async function saveCurrentFile() {
    if (!projectId || !activeFile) {
      notify("Open a file first.", "err");
      return;
    }
    setBusy("save");
    setScanAlert("");
    try {
      const saved = await api<WorkspaceFileItem>(`/projects/${projectId}/files/content`, {
        method: "PUT",
        body: JSON.stringify({ path: activeFile.path, content: editorContent }),
      });
      setActiveFile(saved);
      await loadFiles(projectId);
      const [v, s] = await Promise.all([
        api<FileVersion[]>(`/projects/${projectId}/files/${saved.id}/versions`),
        api<ScanFinding[]>(`/projects/${projectId}/files/${saved.id}/scans`),
      ]);
      setVersions(v);
      setScans(s);
      if (s.length > 0) {
        setScanAlert(`${s.length} security finding(s) flagged — see Scans tab.`);
      }
      notify(`Saved ${saved.path} (v${saved.currentVersion}).`);
    } catch (err) {
      setScanAlert((err as Error).message);
      notify((err as Error).message, "err");
    } finally {
      setBusy("");
    }
  }

  function detectLang(path: string): string {
    const ext = path.split(".").pop()?.toLowerCase() || "";
    const map: Record<string, string> = {
      js: "javascript", jsx: "javascript", ts: "typescript", tsx: "typescript",
      py: "python", java: "java", html: "html", css: "css", json: "json",
      sql: "sql", md: "markdown", yml: "yaml", yaml: "yaml",
    };
    return map[ext] || "plaintext";
  }

  async function handleSignOut() {
    setBusy("logout");
    try {
      const rt = localStorage.getItem("qcw_refresh_token");
      if (rt) {
        await api("/auth/logout", { method: "POST", noAuth: true, body: JSON.stringify({ refreshToken: rt }) });
      }
    } catch {
      // ignore
    } finally {
      clearTokens();
      setBusy("");
      onSignedOut();
    }
  }

  async function downloadBlob(urlPath: string, filename: string, key: string) {
    setBusy(key);
    try {
      const res = await api<Response>(urlPath, { rawResponse: true });
      const blob = await res.blob();
      const url = URL.createObjectURL(blob);
      const a = document.createElement("a");
      a.href = url;
      a.download = filename;
      a.click();
      URL.revokeObjectURL(url);
    } catch (err) {
      notify((err as Error).message, "err");
    } finally {
      setBusy("");
    }
  }

  function resetModal(name: string) {
    setModal(name);
    setModalInput1("");
    setModalInput2("");
    setModalInput3("");
    setModalResult("");
    setTotpSecret("");
  }

  const navItems: { id: ViewId; label: string; icon: React.ReactNode }[] = [
    { id: "ide", label: "IDE", icon: <Code2 className="w-5 h-5" /> },
    { id: "vault", label: "Vault", icon: <KeyRound className="w-5 h-5" /> },
    { id: "tasks", label: "Tasks", icon: <KanbanSquare className="w-5 h-5" /> },
    { id: "comms", label: "Comms", icon: <MessageSquare className="w-5 h-5" /> },
    { id: "analytics", label: "Team", icon: <BarChart3 className="w-5 h-5" /> },
    { id: "security", label: "Audit", icon: <ShieldCheck className="w-5 h-5" /> },
  ];

  return (
    <div className="h-screen flex flex-col bg-[#070b14] text-slate-200 overflow-hidden">
      {/* TOP BAR */}
      <header className="h-12 shrink-0 border-b border-slate-800/90 bg-[#090e1a] px-3 flex items-center justify-between gap-3">
        <div className="flex items-center gap-2.5 min-w-0">
          <div className="h-7 w-7 rounded-lg bg-gradient-to-br from-blue-500 to-amber-400 flex items-center justify-center shadow-[0_0_14px_rgba(59,130,246,0.35)] shrink-0">
            <Sparkles className="w-4 h-4 text-slate-950" />
          </div>
          <span className="font-semibold text-sm text-white hidden sm:inline">Quantum Workspace</span>
          <select
            value={projectId}
            onChange={(e) => {
              setProjectId(e.target.value);
              localStorage.setItem("qcw_project_id", e.target.value);
              setActiveFile(null);
              setOpenTabs([]);
              setShowConsole(false);
            }}
            className="rounded-lg border border-slate-800 bg-[#0d1322] px-2.5 py-1 text-xs text-slate-200 focus:border-blue-500 focus:outline-none max-w-[200px]"
          >
            {projects.length === 0 ? (
              <option value="">No projects yet</option>
            ) : (
              projects.map((p) => (
                <option key={p.id} value={p.id}>
                  {p.name}
                </option>
              ))
            )}
          </select>
          <ActionButton
            variant="primary"
            className="px-2.5 py-1 text-xs"
            onClick={() => resetModal("newProject")}
          >
            <Plus className="w-3.5 h-3.5" /> New
          </ActionButton>
          <ActionButton
            variant="outline"
            className="px-2.5 py-1 text-xs"
            onClick={() => resetModal("joinInvite")}
          >
            Join Invite
          </ActionButton>
        </div>

        <div className="flex items-center gap-2">
          <span className="hidden md:inline-flex items-center gap-1.5 rounded-full border border-amber-500/30 bg-amber-500/10 px-2.5 py-0.5 text-[11px] font-medium text-amber-300">
            <ShieldCheck className="w-3 h-3" /> Quantum-Secured
          </span>
          <ActionButton
            variant="outline"
            className="px-2.5 py-1 text-xs"
            loading={busy === "notifs"}
            onClick={async () => {
              setBusy("notifs");
              try {
                setNotifications(await api("/notifications"));
                setUnreadCount(0);
                resetModal("notifications");
              } finally {
                setBusy("");
              }
            }}
          >
            <Bell className="w-3.5 h-3.5 text-amber-400" />
            {unreadCount > 0 && (
              <span className="rounded-full bg-blue-600 px-1.5 text-[10px] text-white">{unreadCount}</span>
            )}
          </ActionButton>
          <ActionButton
            variant="outline"
            className="px-2.5 py-1 text-xs"
            loading={busy === "account"}
            onClick={async () => {
              setBusy("account");
              try {
                setDevices(await api("/devices"));
                resetModal("account");
              } finally {
                setBusy("");
              }
            }}
          >
            <UserCheck className="w-3.5 h-3.5 text-blue-400" />
            <span className="hidden sm:inline">{user?.username || "Account"}</span>
          </ActionButton>
          <ActionButton
            variant="danger"
            className="px-2.5 py-1 text-xs"
            loading={busy === "logout"}
            onClick={handleSignOut}
          >
            <LogOut className="w-3.5 h-3.5" />
          </ActionButton>
        </div>
      </header>

      <div className="flex flex-1 overflow-hidden">
        {/* LEFT ACTIVITY RAIL */}
        <aside className="w-16 shrink-0 border-r border-slate-800/90 bg-[#090e1a] flex flex-col items-center py-3 gap-2">
          {navItems.map((item) => {
            const active = view === item.id;
            return (
              <button
                key={item.id}
                onClick={() => setView(item.id)}
                className={`w-12 py-2.5 rounded-xl flex flex-col items-center gap-1 transition-all cursor-pointer ${
                  active
                    ? "bg-blue-600/20 text-blue-400 border border-blue-500/40 shadow-[0_0_16px_rgba(59,130,246,0.2)]"
                    : "text-slate-400 hover:text-slate-200 hover:bg-slate-800/60"
                }`}
              >
                {item.icon}
                <span className="text-[10px] font-medium">{item.label}</span>
              </button>
            );
          })}
        </aside>

        {/* MAIN CONTENT */}
        <main className="flex-1 overflow-hidden relative ambient-glow">
          {/* ================= 1. IDE VIEW ================= */}
          {view === "ide" && (
            <div className="h-full grid grid-cols-[230px_1fr_280px] animate-fade-in">
              {/* Explorer */}
              <div className="border-r border-slate-800/80 bg-[#0b101d]/95 flex flex-col overflow-hidden">
                <div className="px-3 py-2.5 border-b border-slate-800/80 flex items-center justify-between">
                  <span className="text-[11px] font-semibold uppercase tracking-wider text-slate-400">
                    Explorer
                  </span>
                  <div className="flex items-center gap-1">
                    <button
                      onClick={() => resetModal("newFile")}
                      className="p-1 rounded hover:bg-slate-800 text-slate-400 hover:text-blue-400 cursor-pointer"
                      title="New File"
                    >
                      <FilePlus2 className="w-3.5 h-3.5" />
                    </button>
                    <button
                      onClick={() => resetModal("newFolder")}
                      className="p-1 rounded hover:bg-slate-800 text-slate-400 hover:text-amber-400 cursor-pointer"
                      title="New Folder"
                    >
                      <FolderPlus className="w-3.5 h-3.5" />
                    </button>
                    <button
                      onClick={() => projectId && downloadBlob(`/projects/${projectId}/files/export-zip`, `project-${projectId}.zip`, "zip")}
                      className="p-1 rounded hover:bg-slate-800 text-slate-400 hover:text-slate-200 cursor-pointer"
                      title="Export ZIP"
                    >
                      {busy === "zip" ? <Spinner className="w-3.5 h-3.5" /> : <Download className="w-3.5 h-3.5" />}
                    </button>
                  </div>
                </div>

                <div className="flex-1 overflow-y-auto p-1.5">
                  <FileTree
                    files={files}
                    activeFileId={activeFile?.id}
                    busyFileId={busy.startsWith("open-") ? busy.slice(5) : undefined}
                    onSelectFile={openFile}
                    onCreateInFolder={(folderPath, type) => {
                      resetModal(type === "folder" ? "newFolder" : "newFile");
                      setModalInput1(`${folderPath}/`);
                    }}
                  />
                </div>

                <div className="p-2.5 border-t border-slate-800/80 space-y-1.5">
                  <ActionButton
                    variant="outline"
                    className="w-full py-1.5 text-xs"
                    loading={busy === "loadGh"}
                    onClick={async () => {
                      if (!projectId) return notify("Select a project first.", "err");
                      setBusy("loadGh");
                      try {
                        const repos = await api<{ fullName: string; defaultBranch: string }[]>("/github/repos");
                        setGhRepos(repos);
                        resetModal("importGithub");
                        if (repos.length > 0) {
                          setModalInput1(repos[0].fullName);
                          setModalInput2(repos[0].defaultBranch || "main");
                        }
                      } catch (err) {
                        notify((err as Error).message, "err");
                      } finally {
                        setBusy("");
                      }
                    }}
                  >
                    <GitBranch className="w-3.5 h-3.5 text-amber-400" /> Import GitHub Repo
                  </ActionButton>
                  <ActionButton
                    variant="secondary"
                    className="w-full py-1.5 text-xs"
                    onClick={() => resetModal("pushGithub")}
                  >
                    Commit &amp; Push
                  </ActionButton>
                </div>
              </div>

              {/* Monaco Center */}
              <div className="flex flex-col overflow-hidden bg-[#111622]">
                <div className="h-10 border-b border-slate-800 bg-[#0d1322] px-2 flex items-center justify-between gap-2">
                  <div className="flex items-center gap-1 overflow-x-auto no-scrollbar">
                    {openTabs.length === 0 ? (
                      <span className="px-2 text-xs text-slate-500">Welcome</span>
                    ) : (
                      openTabs.map((t) => (
                        <div
                          key={t.id}
                          onClick={() => openFile(t)}
                          className={`group flex items-center gap-1.5 px-2.5 py-1 rounded-md text-xs cursor-pointer shrink-0 ${
                            activeFile?.id === t.id
                              ? "bg-blue-600/20 text-blue-300 border border-blue-500/30"
                              : "text-slate-400 hover:bg-slate-800/70"
                          }`}
                        >
                          <span>{t.path.split("/").pop()}</span>
                          <button
                            type="button"
                            onClick={(e) => {
                              e.stopPropagation();
                              closeTab(t.id);
                            }}
                            className="text-slate-500 hover:text-white cursor-pointer"
                          >
                            ×
                          </button>
                        </div>
                      ))
                    )}
                  </div>
                  <div className="flex items-center gap-1.5 shrink-0">
                    {activeFile && (
                      <>
                        <ActionButton
                          variant="outline"
                          className="px-2.5 py-1 text-xs"
                          onClick={() => editorRef.current?.getAction("editor.action.formatDocument")?.run()}
                        >
                          <Wand2 className="w-3.5 h-3.5 text-amber-400" /> Format
                        </ActionButton>
                        <ActionButton
                          variant="amber"
                          className="px-2.5 py-1 text-xs"
                          onClick={runCurrentFile}
                        >
                          <Play className="w-3.5 h-3.5" /> Run
                        </ActionButton>
                        <ActionButton
                          variant="primary"
                          className="px-3 py-1 text-xs"
                          loading={busy === "save"}
                          onClick={saveCurrentFile}
                        >
                          <Save className="w-3.5 h-3.5" /> Save
                        </ActionButton>
                      </>
                    )}
                    <button
                      type="button"
                      onClick={() => setShowConsole((s) => !s)}
                      className="p-1.5 rounded hover:bg-slate-800 text-slate-400 hover:text-slate-200 cursor-pointer"
                      title="Toggle Output Console"
                    >
                      <Terminal className="w-3.5 h-3.5" />
                    </button>
                  </div>
                </div>

                <div className="flex-1 min-h-0 relative">
                  {!activeFile ? (
                    <div className="h-full flex flex-col items-center justify-center p-6 text-center ambient-glow select-none">
                      <div className="h-16 w-16 rounded-2xl bg-gradient-to-br from-blue-500/25 to-amber-400/25 border border-blue-500/30 flex items-center justify-center mb-4 shadow-[0_0_40px_rgba(59,130,246,0.2)]">
                        <Sparkles className="w-8 h-8 text-blue-400" />
                      </div>
                      <h2 className="text-lg font-semibold text-white">Quantum Workspace</h2>
                      <p className="text-xs text-slate-400 max-w-sm mt-1 mb-6">
                        Select a file from the Explorer on the left, create a new file or folder, or import a repository from GitHub.
                      </p>
                      <div className="flex flex-wrap justify-center gap-2.5">
                        <ActionButton variant="primary" className="text-xs" onClick={() => resetModal("newFile")}>
                          <FilePlus2 className="w-3.5 h-3.5" /> New File
                        </ActionButton>
                        <ActionButton variant="outline" className="text-xs" onClick={() => resetModal("newFolder")}>
                          <FolderPlus className="w-3.5 h-3.5 text-amber-400" /> New Folder
                        </ActionButton>
                      </div>
                    </div>
                  ) : (
                    <Editor
                      height="100%"
                      theme="vs-dark"
                      language={detectLang(activeFile.path)}
                      value={editorContent}
                      onChange={(val) => setEditorContent(val ?? "")}
                      onMount={(ed) => {
                        editorRef.current = ed;
                      }}
                      options={{
                        fontSize: 13.5,
                        minimap: { enabled: false },
                        automaticLayout: true,
                        padding: { top: 12 },
                      }}
                    />
                  )}
                </div>

                {showConsole && (
                  <div className="h-44 border-t border-slate-800 bg-[#070b14] flex flex-col">
                    <div className="px-3 py-1.5 border-b border-slate-800 flex items-center justify-between text-[11px] text-slate-400">
                      <span className="font-semibold uppercase tracking-wider">Output / Preview</span>
                      <button onClick={() => setShowConsole(false)} className="hover:text-white cursor-pointer">✕</button>
                    </div>
                    {previewHtml ? (
                      <iframe
                        title="Live Preview"
                        sandbox="allow-scripts"
                        srcDoc={previewHtml}
                        className="flex-1 w-full bg-white"
                      />
                    ) : (
                      <pre className="flex-1 overflow-auto p-3 font-mono text-xs text-slate-300 whitespace-pre-wrap">
                        {runOutput || "Click Run to execute JavaScript or preview HTML."}
                      </pre>
                    )}
                  </div>
                )}

                {scanAlert && (
                  <div className="px-3 py-2 text-xs bg-amber-500/15 border-t border-amber-500/40 text-amber-200">
                    {scanAlert}
                  </div>
                )}
              </div>

              {/* Right Inspector */}
              <div className="border-l border-slate-800/80 bg-[#0b101d]/95 flex flex-col overflow-hidden">
                <div className="grid grid-cols-3 border-b border-slate-800/80">
                  {(["comments", "versions", "scans"] as const).map((t) => (
                    <button
                      key={t}
                      onClick={() => setInspTab(t)}
                      className={`py-2.5 text-xs font-medium capitalize cursor-pointer ${
                        inspTab === t
                          ? "text-blue-400 border-b-2 border-blue-500 bg-blue-500/5"
                          : "text-slate-400 hover:text-slate-200"
                      }`}
                    >
                      {t}
                    </button>
                  ))}
                </div>

                <div className="flex-1 overflow-y-auto p-3 space-y-2.5">
                  {inspTab === "comments" && (
                    <>
                      <form
                        onSubmit={async (e) => {
                          e.preventDefault();
                          if (!activeFile) return notify("Open a file first.", "err");
                          setBusy("addComment");
                          try {
                            await api(`/projects/${projectId}/files/${activeFile.id}/comments`, {
                              method: "POST",
                              body: JSON.stringify({ lineNumber: commentLine, body: commentBody }),
                            });
                            setCommentBody("");
                            setComments(await api(`/projects/${projectId}/files/${activeFile.id}/comments`));
                          } catch (err) {
                            notify((err as Error).message, "err");
                          } finally {
                            setBusy("");
                          }
                        }}
                        className="space-y-2"
                      >
                        <div className="flex gap-1.5">
                          <input
                            type="number"
                            min={1}
                            value={commentLine}
                            onChange={(e) => setCommentLine(Number(e.target.value))}
                            className="w-16 rounded-lg border border-slate-800 bg-[#070b14] px-2 py-1.5 text-xs"
                          />
                          <input
                            required
                            value={commentBody}
                            onChange={(e) => setCommentBody(e.target.value)}
                            placeholder="Line comment..."
                            className="flex-1 rounded-lg border border-slate-800 bg-[#070b14] px-2.5 py-1.5 text-xs"
                          />
                        </div>
                        <ActionButton type="submit" loading={busy === "addComment"} className="w-full py-1.5 text-xs">
                          Post Comment
                        </ActionButton>
                      </form>
                      {comments.map((c) => (
                        <div key={c.id} className="rounded-lg border border-slate-800 bg-[#070b14] p-2.5 text-xs">
                          <div className="flex justify-between items-center mb-1">
                            <span className="font-semibold text-blue-400">Line {c.lineNumber}</span>
                            {c.resolved ? (
                              <span className="text-emerald-400 text-[11px]">Resolved</span>
                            ) : (
                              <button
                                onClick={async () => {
                                  await api(`/projects/${projectId}/comments/${c.id}/resolve`, {
                                    method: "PATCH",
                                    body: JSON.stringify({ resolved: true }),
                                  });
                                  if (activeFile) {
                                    setComments(await api(`/projects/${projectId}/files/${activeFile.id}/comments`));
                                  }
                                }}
                                className="text-amber-400 hover:underline cursor-pointer text-[11px]"
                              >
                                Resolve
                              </button>
                            )}
                          </div>
                          <p className="text-slate-300">{c.body}</p>
                        </div>
                      ))}
                    </>
                  )}

                  {inspTab === "versions" &&
                    versions.map((v) => (
                      <div key={v.id} className="rounded-lg border border-slate-800 bg-[#070b14] p-2.5 text-xs flex items-center justify-between">
                        <div>
                          <div className="font-semibold text-slate-200">Version {v.versionNumber}</div>
                          <div className="text-[11px] text-slate-500">
                            {new Date(v.createdAt).toLocaleString()}
                          </div>
                        </div>
                        <ActionButton
                          variant="outline"
                          className="px-2 py-1 text-[11px]"
                          loading={busy === `rest-${v.versionNumber}`}
                          onClick={async () => {
                            if (!activeFile) return;
                            setBusy(`rest-${v.versionNumber}`);
                            try {
                              const restored = await api<WorkspaceFileItem>(
                                `/projects/${projectId}/files/${activeFile.id}/versions/${v.versionNumber}/restore`,
                                { method: "POST" }
                              );
                              notify(`Restored v${v.versionNumber}`);
                              await openFile(restored);
                            } finally {
                              setBusy("");
                            }
                          }}
                        >
                          Restore
                        </ActionButton>
                      </div>
                    ))}

                  {inspTab === "scans" &&
                    (scans.length === 0 ? (
                      <p className="text-xs text-emerald-400">Clean — no security findings.</p>
                    ) : (
                      scans.map((s) => (
                        <div key={s.id} className="rounded-lg border border-amber-500/30 bg-amber-500/10 p-2.5 text-xs">
                          <div className="font-semibold text-amber-300">
                            [{s.severity}] {s.ruleId} (Line {s.lineNumber})
                          </div>
                          <p className="text-slate-300 mt-1">{s.message}</p>
                        </div>
                      ))
                    ))}
                </div>
              </div>
            </div>
          )}

          {/* ================= 2. VAULT VIEW ================= */}
          {view === "vault" && (
            <div className="h-full overflow-y-auto p-6 space-y-4 animate-fade-in">
              <div className="flex items-center justify-between">
                <div>
                  <h2 className="text-xl font-semibold text-white">Secret Vault</h2>
                  <p className="text-xs text-slate-400">Encrypted with {vaultAlgo}</p>
                </div>
                <ActionButton variant="amber" onClick={() => resetModal("addSecret")}>
                  <Plus className="w-4 h-4" /> Add Secret
                </ActionButton>
              </div>
              <div className="rounded-xl border border-slate-800 bg-[#0d1322]/90 overflow-hidden">
                <table className="w-full text-sm text-left">
                  <thead className="bg-[#090e1a] text-xs text-slate-400 uppercase">
                    <tr>
                      <th className="px-4 py-3">Key</th>
                      <th className="px-4 py-3">Value</th>
                      <th className="px-4 py-3">Description</th>
                      <th className="px-4 py-3 text-right">Action</th>
                    </tr>
                  </thead>
                  <tbody className="divide-y divide-slate-800/80">
                    {secrets.length === 0 ? (
                      <tr>
                        <td colSpan={4} className="px-4 py-6 text-center text-slate-500">
                          No secrets saved yet.
                        </td>
                      </tr>
                    ) : (
                      secrets.map((s) => (
                        <tr key={s.id} className="hover:bg-slate-800/30">
                          <td className="px-4 py-3 font-medium text-blue-300">{s.secretKey}</td>
                          <td className="px-4 py-3 font-mono text-slate-400">{s.maskedValue}</td>
                          <td className="px-4 py-3 text-slate-400">{s.description || "—"}</td>
                          <td className="px-4 py-3 text-right">
                            <ActionButton
                              variant="outline"
                              className="px-3 py-1 text-xs"
                              onClick={() => {
                                setRevealKey(s.secretKey);
                                resetModal("revealSecret");
                              }}
                            >
                              Reveal
                            </ActionButton>
                          </td>
                        </tr>
                      ))
                    )}
                  </tbody>
                </table>
              </div>
            </div>
          )}

          {/* ================= 3. TASKS VIEW ================= */}
          {view === "tasks" && (
            <div className="h-full overflow-y-auto p-6 space-y-4 animate-fade-in">
              <div className="flex items-center justify-between flex-wrap gap-3">
                <div>
                  <h2 className="text-xl font-semibold text-white">Kanban Task Board</h2>
                  <p className="text-xs text-slate-400">Prerequisite locks, timers &amp; 2-way GitHub issue sync</p>
                </div>
                <div className="flex gap-2">
                  <ActionButton
                    variant="outline"
                    loading={busy === "syncIssues"}
                    onClick={async () => {
                      setBusy("syncIssues");
                      try {
                        setTasks(await api(`/projects/${projectId}/tasks/import-github-issues`, { method: "POST" }));
                        notify("Imported GitHub issues.");
                      } catch (err) {
                        notify((err as Error).message, "err");
                      } finally {
                        setBusy("");
                      }
                    }}
                  >
                    Sync GitHub Issues
                  </ActionButton>
                  <ActionButton onClick={() => resetModal("newTask")}>
                    <Plus className="w-4 h-4" /> New Task
                  </ActionButton>
                </div>
              </div>
              <div className="grid grid-cols-1 md:grid-cols-4 gap-3">
                {(["TODO", "IN_PROGRESS", "REVIEW", "DONE"] as const).map((col) => (
                  <div key={col} className="rounded-xl border border-slate-800 bg-[#0d1322]/90 p-3 min-h-[420px]">
                    <h3 className="text-xs font-semibold uppercase tracking-wider text-slate-400 mb-3">
                      {col.replace("_", " ")}
                    </h3>
                    <div className="space-y-2.5">
                      {tasks
                        .filter((t) => t.status === col)
                        .map((t) => (
                          <div key={t.id} className="rounded-lg border border-slate-800 bg-[#070b14] p-3 space-y-2">
                            <div className="font-medium text-sm text-slate-100">{t.title}</div>
                            <span className="inline-block rounded bg-blue-500/15 px-2 py-0.5 text-[10px] text-blue-300">
                              {t.priority}
                            </span>
                            <div className="flex flex-wrap gap-1 pt-1">
                              {(["TODO", "IN_PROGRESS", "REVIEW", "DONE"] as const)
                                .filter((s) => s !== t.status)
                                .map((next) => (
                                  <ActionButton
                                    key={next}
                                    variant="outline"
                                    className="px-2 py-0.5 text-[10px]"
                                    loading={busy === `mv-${t.id}-${next}`}
                                    onClick={async () => {
                                      setBusy(`mv-${t.id}-${next}`);
                                      try {
                                        await api(`/projects/${projectId}/tasks/${t.id}/status`, {
                                          method: "PATCH",
                                          body: JSON.stringify({ status: next }),
                                        });
                                        setTasks(await api(`/projects/${projectId}/tasks`));
                                      } catch (err) {
                                        notify((err as Error).message, "err");
                                      } finally {
                                        setBusy("");
                                      }
                                    }}
                                  >
                                    {next.replace("_", " ")}
                                  </ActionButton>
                                ))}
                              <ActionButton
                                variant="amber"
                                className="px-2 py-0.5 text-[10px]"
                                loading={busy === `tm-${t.id}`}
                                onClick={async () => {
                                  setBusy(`tm-${t.id}`);
                                  try {
                                    if (activeTimerTask === t.id) {
                                      const res = await api<{ durationSeconds: number }>(
                                        `/projects/${projectId}/tasks/${t.id}/timer/stop`,
                                        { method: "POST" }
                                      );
                                      setActiveTimerTask("");
                                      notify(`Logged ${res.durationSeconds}s.`);
                                    } else {
                                      await api(`/projects/${projectId}/tasks/${t.id}/timer/start`, {
                                        method: "POST",
                                      });
                                      setActiveTimerTask(t.id);
                                      notify("Timer started.");
                                    }
                                  } catch (err) {
                                    notify((err as Error).message, "err");
                                  } finally {
                                    setBusy("");
                                  }
                                }}
                              >
                                {activeTimerTask === t.id ? "Stop Timer" : "Start Timer"}
                              </ActionButton>
                            </div>
                          </div>
                        ))}
                    </div>
                  </div>
                ))}
              </div>
            </div>
          )}

          {/* ================= 4. COMMS VIEW ================= */}
          {view === "comms" && (
            <div className="h-full overflow-y-auto p-6 grid grid-cols-1 md:grid-cols-2 gap-4 animate-fade-in">
              <div className="rounded-xl border border-slate-800 bg-[#0d1322]/90 p-4 flex flex-col h-[540px]">
                <h3 className="font-semibold text-white mb-1">Team Chat</h3>
                <p className="text-xs text-slate-400 mb-3">Mention teammates with @username</p>
                <div className="flex-1 overflow-y-auto space-y-2 pr-1">
                  {chatMsgs.map((m) => (
                    <div key={m.id} className="rounded-lg border border-slate-800 bg-[#070b14] p-2.5 text-sm">
                      <div>{m.body}</div>
                      <div className="text-[10px] text-slate-500 mt-1">
                        {new Date(m.createdAt).toLocaleTimeString()}
                      </div>
                    </div>
                  ))}
                </div>
                <form
                  onSubmit={async (e) => {
                    e.preventDefault();
                    if (!chatInput.trim()) return;
                    setBusy("sendChat");
                    try {
                      await api(`/projects/${projectId}/chat`, {
                        method: "POST",
                        body: JSON.stringify({ body: chatInput, encrypted: false }),
                      });
                      setChatInput("");
                      setChatMsgs(await api(`/projects/${projectId}/chat`));
                    } catch (err) {
                      notify((err as Error).message, "err");
                    } finally {
                      setBusy("");
                    }
                  }}
                  className="flex gap-2 mt-3"
                >
                  <input
                    value={chatInput}
                    onChange={(e) => setChatInput(e.target.value)}
                    placeholder="Type a message..."
                    className="flex-1 rounded-lg border border-slate-800 bg-[#070b14] px-3 py-2 text-sm focus:border-blue-500 focus:outline-none"
                  />
                  <ActionButton type="submit" loading={busy === "sendChat"}>
                    Send
                  </ActionButton>
                </form>
              </div>

              <div className="rounded-xl border border-slate-800 bg-[#0d1322]/90 p-4 flex flex-col h-[540px]">
                <div className="flex justify-between items-center mb-3">
                  <h3 className="font-semibold text-white">Shared Project Notes</h3>
                  <ActionButton
                    className="px-3 py-1 text-xs"
                    loading={busy === "saveNote"}
                    onClick={async () => {
                      if (!noteTitle.trim()) return notify("Enter a note title.", "err");
                      setBusy("saveNote");
                      try {
                        await api(`/projects/${projectId}/notes`, {
                          method: "POST",
                          body: JSON.stringify({ title: noteTitle, content: noteContent }),
                        });
                        setNotes(await api(`/projects/${projectId}/notes`));
                        notify("Note saved.");
                      } finally {
                        setBusy("");
                      }
                    }}
                  >
                    Save Note
                  </ActionButton>
                </div>
                <input
                  value={noteTitle}
                  onChange={(e) => setNoteTitle(e.target.value)}
                  placeholder="Note title"
                  className="rounded-lg border border-slate-800 bg-[#070b14] px-3 py-2 text-sm mb-2 focus:border-blue-500 focus:outline-none"
                />
                <textarea
                  value={noteContent}
                  onChange={(e) => setNoteContent(e.target.value)}
                  placeholder="Write meeting or sprint notes..."
                  className="flex-1 rounded-lg border border-slate-800 bg-[#070b14] p-3 text-sm resize-none focus:border-blue-500 focus:outline-none"
                />
                <div className="mt-3 max-h-28 overflow-y-auto space-y-1.5">
                  {notes.map((n) => (
                    <button
                      key={n.id}
                      onClick={() => {
                        setNoteTitle(n.title);
                        setNoteContent(n.content);
                      }}
                      className="w-full text-left rounded-lg border border-slate-800 bg-[#070b14] px-3 py-1.5 text-xs hover:border-blue-500/50 cursor-pointer"
                    >
                      <strong>{n.title}</strong>
                    </button>
                  ))}
                </div>
              </div>
            </div>
          )}

          {/* ================= 5. ANALYTICS VIEW ================= */}
          {view === "analytics" && (
            <div className="h-full overflow-y-auto p-6 space-y-5 animate-fade-in">
              <div className="flex items-center justify-between flex-wrap gap-3">
                <div>
                  <h2 className="text-xl font-semibold text-white">Team Contribution Engine</h2>
                  <p className="text-xs text-slate-400">{contribDisclaimer}</p>
                </div>
                <div className="flex gap-2">
                  {(["csv", "xlsx", "pdf"] as const).map((fmt) => (
                    <ActionButton
                      key={fmt}
                      variant={fmt === "pdf" ? "primary" : "outline"}
                      className="px-3 py-1.5 text-xs uppercase"
                      loading={busy === `exp-${fmt}`}
                      onClick={() =>
                        downloadBlob(
                          `/projects/${projectId}/contributions/export?format=${fmt}`,
                          `contributions-${projectId}.${fmt}`,
                          `exp-${fmt}`
                        )
                      }
                    >
                      Export {fmt}
                    </ActionButton>
                  ))}
                </div>
              </div>

              <div className="grid grid-cols-1 md:grid-cols-2 gap-3">
                {contribMembers.map((m) => (
                  <div key={m.userId} className="rounded-xl border border-slate-800 bg-[#0d1322]/90 p-4 space-y-2">
                    <div className="flex justify-between items-center">
                      <span className="font-semibold text-white">
                        {m.fullName} <span className="text-slate-400 text-xs">(@{m.username})</span>
                      </span>
                      <span className="rounded-full bg-amber-500/15 border border-amber-500/30 px-2.5 py-0.5 text-xs text-amber-300">
                        {m.sharePercent}%
                      </span>
                    </div>
                    <div className="h-2 rounded-full bg-slate-800 overflow-hidden">
                      <div
                        className="h-full bg-gradient-to-r from-blue-500 to-amber-400"
                        style={{ width: `${m.sharePercent}%` }}
                      />
                    </div>
                    <div className="text-xs text-slate-300">
                      Score: <strong>{m.explainableScore}</strong> | Commits: {m.commits} | PRs: {m.pullRequests} | Tasks: {m.tasksCompleted} | Saves: {m.fileSaves} | Time: {m.loggedMinutes}m
                    </div>
                    <div className="text-[11px] text-slate-500">{m.evidenceFormula}</div>
                  </div>
                ))}
              </div>

              <div className="grid grid-cols-1 md:grid-cols-2 gap-4">
                <div className="rounded-xl border border-slate-800 bg-[#0d1322]/90 p-4 space-y-3">
                  <h3 className="font-semibold text-white text-sm">Freelancer Pay-Split</h3>
                  <div className="flex gap-2">
                    <input
                      type="number"
                      min={1}
                      value={budget}
                      onChange={(e) => setBudget(Number(e.target.value))}
                      className="flex-1 rounded-lg border border-slate-800 bg-[#070b14] px-3 py-1.5 text-sm"
                    />
                    <ActionButton
                      variant="secondary"
                      loading={busy === "split"}
                      onClick={async () => {
                        setBusy("split");
                        try {
                          setPaySplits(
                            await api(`/projects/${projectId}/contributions/pay-split?totalBudget=${budget}`)
                          );
                        } finally {
                          setBusy("");
                        }
                      }}
                    >
                      Calculate
                    </ActionButton>
                  </div>
                  {paySplits.map((p) => (
                    <div key={p.username} className="rounded-lg border border-slate-800 bg-[#070b14] px-3 py-2 text-xs">
                      @{p.username} ({p.sharePercent}%) → <strong className="text-amber-300">${p.payoutAmount}</strong>
                    </div>
                  ))}
                </div>

                <div className="rounded-xl border border-slate-800 bg-[#0d1322]/90 p-4 space-y-3">
                  <h3 className="font-semibold text-white text-sm">Score Disputes</h3>
                  <form
                    onSubmit={async (e) => {
                      e.preventDefault();
                      setBusy("dispute");
                      try {
                        await api(`/projects/${projectId}/contributions/disputes`, {
                          method: "POST",
                          body: JSON.stringify({ reason: disputeReason }),
                        });
                        setDisputeReason("");
                        setDisputes(await api(`/projects/${projectId}/contributions/disputes`));
                        notify("Dispute opened.");
                      } finally {
                        setBusy("");
                      }
                    }}
                    className="flex gap-2"
                  >
                    <input
                      required
                      value={disputeReason}
                      onChange={(e) => setDisputeReason(e.target.value)}
                      placeholder="Reason for review..."
                      className="flex-1 rounded-lg border border-slate-800 bg-[#070b14] px-3 py-1.5 text-sm"
                    />
                    <ActionButton type="submit" variant="outline" loading={busy === "dispute"}>
                      Submit
                    </ActionButton>
                  </form>
                  {disputes.map((d) => (
                    <div key={d.id} className="rounded-lg border border-slate-800 bg-[#070b14] px-3 py-2 text-xs">
                      <span className="text-blue-400 font-semibold">{d.status}</span> — {d.reason}
                    </div>
                  ))}
                </div>
              </div>
            </div>
          )}

          {/* ================= 6. SECURITY & AUDIT VIEW ================= */}
          {view === "security" && (
            <div className="h-full overflow-y-auto p-6 space-y-4 animate-fade-in">
              <div className="flex items-center justify-between flex-wrap gap-3">
                <div>
                  <h2 className="text-xl font-semibold text-white">Access Control &amp; Security Audit</h2>
                  <p className="text-xs text-slate-400">Tamper-proof activity history with post-quantum verification</p>
                </div>
                <div className="flex items-center gap-2">
                  {chainValid && (
                    <span
                      className={`inline-flex items-center gap-1 rounded-full px-3 py-1 text-xs font-medium ${
                        chainValid.valid
                          ? "bg-emerald-500/15 text-emerald-300 border border-emerald-500/30"
                          : "bg-red-500/15 text-red-300 border border-red-500/30"
                      }`}
                    >
                      <CheckCircle2 className="w-3.5 h-3.5" />
                      {chainValid.valid ? `Integrity Verified (${chainValid.totalRecords})` : "Tampering Detected"}
                    </span>
                  )}
                  <ActionButton
                    variant="outline"
                    loading={busy === "verifyChain"}
                    onClick={async () => {
                      setBusy("verifyChain");
                      try {
                        const res = await api<{ valid: boolean; totalRecords: number }>("/audit/verify");
                        setChainValid(res);
                        notify(res.valid ? "Audit integrity verified." : "Tampering detected!", res.valid ? "ok" : "err");
                      } finally {
                        setBusy("");
                      }
                    }}
                  >
                    Verify Integrity
                  </ActionButton>
                  <ActionButton
                    loading={busy === "signBatch"}
                    onClick={async () => {
                      setBusy("signBatch");
                      try {
                        const res = await api<{ algorithm: string }>("/audit/sign-batch", { method: "POST" });
                        notify(`Batch signed with ${res.algorithm}`);
                      } finally {
                        setBusy("");
                      }
                    }}
                  >
                    Sign Batch
                  </ActionButton>
                </div>
              </div>

              <div className="grid grid-cols-1 md:grid-cols-2 gap-4">
                <div className="rounded-xl border border-slate-800 bg-[#0d1322]/90 p-4 space-y-2.5">
                  <div className="flex justify-between items-center">
                    <h3 className="font-semibold text-white text-sm">Project Members</h3>
                    <ActionButton className="px-2.5 py-1 text-xs" onClick={() => resetModal("inviteMember")}>
                      + Invite
                    </ActionButton>
                  </div>
                  {members.map((m) => (
                    <div key={m.id} className="rounded-lg border border-slate-800 bg-[#070b14] px-3 py-2 text-xs flex justify-between">
                      <span className="font-semibold text-blue-300">{m.role}</span>
                      <span className="text-slate-400">{m.status}</span>
                    </div>
                  ))}
                </div>

                <div className="rounded-xl border border-slate-800 bg-[#0d1322]/90 p-4 space-y-2">
                  <h3 className="font-semibold text-white text-sm">Recent Security Events</h3>
                  {auditLogs.slice(0, 15).map((l) => (
                    <div key={l.id} className="rounded-lg border border-slate-800 bg-[#070b14] px-3 py-2 text-xs flex justify-between">
                      <span className="font-medium text-slate-200">{l.action}</span>
                      <span className="text-slate-500">{new Date(l.createdAt).toLocaleString()}</span>
                    </div>
                  ))}
                </div>
              </div>
            </div>
          )}
        </main>
      </div>

      {/* ================= MODALS ================= */}
      {modal && (
        <div
          className="fixed inset-0 z-50 bg-black/70 backdrop-blur-sm flex items-center justify-center p-4"
          onClick={(e) => e.target === e.currentTarget && setModal("")}
        >
          <div className="w-full max-w-md rounded-2xl border border-slate-800 bg-[#0d1322] p-5 shadow-2xl animate-fade-in">
            <div className="flex items-center justify-between mb-4">
              <h3 className="font-semibold text-white">{modalTitle(modal, revealKey)}</h3>
              <button onClick={() => setModal("")} className="text-slate-400 hover:text-white cursor-pointer">
                <X className="w-4 h-4" />
              </button>
            </div>

            {modal === "newProject" && (
              <form
                onSubmit={async (e) => {
                  e.preventDefault();
                  setBusy("mProj");
                  try {
                    const p = await api<Project>("/projects", {
                      method: "POST",
                      body: JSON.stringify({
                        name: modalInput1,
                        slug: modalInput2,
                        description: modalInput3,
                        inviteOnly: true,
                      }),
                    });
                    setModal("");
                    await loadProjects(p.id);
                    notify(`Project "${p.name}" created.`);
                  } catch (err) {
                    notify((err as Error).message, "err");
                  } finally {
                    setBusy("");
                  }
                }}
                className="space-y-3"
              >
                <input required value={modalInput1} onChange={(e) => setModalInput1(e.target.value)} placeholder="Project Name" className="w-full rounded-lg border border-slate-800 bg-[#070b14] px-3 py-2 text-sm" />
                <input required value={modalInput2} onChange={(e) => setModalInput2(e.target.value)} placeholder="Slug (e.g. my-fyp)" className="w-full rounded-lg border border-slate-800 bg-[#070b14] px-3 py-2 text-sm" />
                <input value={modalInput3} onChange={(e) => setModalInput3(e.target.value)} placeholder="Description" className="w-full rounded-lg border border-slate-800 bg-[#070b14] px-3 py-2 text-sm" />
                <ActionButton type="submit" loading={busy === "mProj"} className="w-full">Create Project</ActionButton>
              </form>
            )}

            {modal === "joinInvite" && (
              <form
                onSubmit={async (e) => {
                  e.preventDefault();
                  setBusy("mJoin");
                  try {
                    const m = await api<{ projectId: string; role: string }>("/projects/invites/accept", {
                      method: "POST",
                      body: JSON.stringify({ inviteToken: modalInput1.trim() }),
                    });
                    setModal("");
                    await loadProjects(m.projectId);
                    notify(`Joined project as ${m.role}.`);
                  } catch (err) {
                    notify((err as Error).message, "err");
                  } finally {
                    setBusy("");
                  }
                }}
                className="space-y-3"
              >
                <input required value={modalInput1} onChange={(e) => setModalInput1(e.target.value)} placeholder="Paste invite token" className="w-full rounded-lg border border-slate-800 bg-[#070b14] px-3 py-2 text-sm" />
                <ActionButton type="submit" loading={busy === "mJoin"} className="w-full">Accept Invite</ActionButton>
              </form>
            )}

            {(modal === "newFile" || modal === "newFolder") && (
              <form
                onSubmit={async (e) => {
                  e.preventDefault();
                  setBusy("mFile");
                  try {
                    if (modal === "newFolder") {
                      await api(`/projects/${projectId}/files/folder`, {
                        method: "POST",
                        body: JSON.stringify({ path: modalInput1.trim() }),
                      });
                    } else {
                      const f = await api<WorkspaceFileItem>(`/projects/${projectId}/files/content`, {
                        method: "PUT",
                        body: JSON.stringify({ path: modalInput1.trim(), content: "" }),
                      });
                      await openFile(f);
                    }
                    setModal("");
                    await loadFiles(projectId);
                    notify("Created.");
                  } catch (err) {
                    notify((err as Error).message, "err");
                  } finally {
                    setBusy("");
                  }
                }}
                className="space-y-3"
              >
                <input required value={modalInput1} onChange={(e) => setModalInput1(e.target.value)} placeholder={modal === "newFolder" ? "src/utils" : "src/index.js"} className="w-full rounded-lg border border-slate-800 bg-[#070b14] px-3 py-2 text-sm" />
                <ActionButton type="submit" loading={busy === "mFile"} className="w-full">Create</ActionButton>
              </form>
            )}

            {modal === "importGithub" && (
              <form
                onSubmit={async (e) => {
                  e.preventDefault();
                  setBusy("mImp");
                  try {
                    const res = await api<{ importedFiles: number; repoFullName: string }>(
                      `/github/projects/${projectId}/import`,
                      {
                        method: "POST",
                        body: JSON.stringify({ repoFullName: modalInput1, branch: modalInput2 || "main" }),
                      }
                    );
                    setModal("");
                    await loadFiles(projectId);
                    notify(`Imported ${res.importedFiles} files from ${res.repoFullName}.`);
                  } catch (err) {
                    notify((err as Error).message, "err");
                  } finally {
                    setBusy("");
                  }
                }}
                className="space-y-3"
              >
                <select value={modalInput1} onChange={(e) => setModalInput1(e.target.value)} className="w-full rounded-lg border border-slate-800 bg-[#070b14] px-3 py-2 text-sm">
                  {ghRepos.map((r) => (
                    <option key={r.fullName} value={r.fullName}>{r.fullName}</option>
                  ))}
                </select>
                <input value={modalInput2} onChange={(e) => setModalInput2(e.target.value)} placeholder="Branch (main)" className="w-full rounded-lg border border-slate-800 bg-[#070b14] px-3 py-2 text-sm" />
                <ActionButton type="submit" loading={busy === "mImp"} className="w-full">Clone &amp; Import</ActionButton>
              </form>
            )}

            {modal === "pushGithub" && (
              <form
                onSubmit={async (e) => {
                  e.preventDefault();
                  setBusy("mPush");
                  try {
                    const res = await api<{ repoFullName: string; branch: string }>(`/github/projects/${projectId}/push`, {
                      method: "POST",
                      body: JSON.stringify({ commitMessage: modalInput1 || "Update from Quantum Workspace", branch: modalInput2 }),
                    });
                    setModal("");
                    notify(`Pushed to ${res.repoFullName} (${res.branch}).`);
                  } catch (err) {
                    notify((err as Error).message, "err");
                  } finally {
                    setBusy("");
                  }
                }}
                className="space-y-3"
              >
                <input required value={modalInput1} onChange={(e) => setModalInput1(e.target.value)} placeholder="Commit message" className="w-full rounded-lg border border-slate-800 bg-[#070b14] px-3 py-2 text-sm" />
                <input value={modalInput2} onChange={(e) => setModalInput2(e.target.value)} placeholder="Branch (optional)" className="w-full rounded-lg border border-slate-800 bg-[#070b14] px-3 py-2 text-sm" />
                <ActionButton type="submit" loading={busy === "mPush"} className="w-full">Commit &amp; Push</ActionButton>
              </form>
            )}

            {modal === "addSecret" && (
              <form
                onSubmit={async (e) => {
                  e.preventDefault();
                  setBusy("mSec");
                  try {
                    await api(`/projects/${projectId}/vault/secrets`, {
                      method: "PUT",
                      body: JSON.stringify({ secretKey: modalInput1, value: modalInput2, description: modalInput3 }),
                    });
                    setModal("");
                    await loadViewData("vault", projectId);
                    notify("Secret encrypted & saved.");
                  } catch (err) {
                    notify((err as Error).message, "err");
                  } finally {
                    setBusy("");
                  }
                }}
                className="space-y-3"
              >
                <input required value={modalInput1} onChange={(e) => setModalInput1(e.target.value)} placeholder="Key Name (e.g. STRIPE_KEY)" className="w-full rounded-lg border border-slate-800 bg-[#070b14] px-3 py-2 text-sm" />
                <input required type="password" value={modalInput2} onChange={(e) => setModalInput2(e.target.value)} placeholder="Secret Value" className="w-full rounded-lg border border-slate-800 bg-[#070b14] px-3 py-2 text-sm" />
                <input value={modalInput3} onChange={(e) => setModalInput3(e.target.value)} placeholder="Description" className="w-full rounded-lg border border-slate-800 bg-[#070b14] px-3 py-2 text-sm" />
                <ActionButton type="submit" variant="amber" loading={busy === "mSec"} className="w-full">Encrypt &amp; Save</ActionButton>
              </form>
            )}

            {modal === "revealSecret" && (
              <form
                onSubmit={async (e) => {
                  e.preventDefault();
                  setBusy("mRev");
                  try {
                    const res = await api<{ value: string }>(
                      `/projects/${projectId}/vault/secrets/${encodeURIComponent(revealKey)}/reveal`,
                      { method: "POST", body: JSON.stringify({ password: modalInput1, totpCode: modalInput2 }) }
                    );
                    setModalResult(res.value);
                  } catch (err) {
                    notify((err as Error).message, "err");
                  } finally {
                    setBusy("");
                  }
                }}
                className="space-y-3"
              >
                <p className="text-xs text-slate-400">Re-authentication is required to decrypt this secret.</p>
                <input type="password" value={modalInput1} onChange={(e) => setModalInput1(e.target.value)} placeholder="Password" className="w-full rounded-lg border border-slate-800 bg-[#070b14] px-3 py-2 text-sm" />
                <input value={modalInput2} onChange={(e) => setModalInput2(e.target.value)} placeholder="Or 6-digit 2FA code" className="w-full rounded-lg border border-slate-800 bg-[#070b14] px-3 py-2 text-sm" />
                <ActionButton type="submit" loading={busy === "mRev"} className="w-full">Verify &amp; Reveal</ActionButton>
                {modalResult && (
                  <div className="rounded-lg border border-amber-500/40 bg-amber-500/10 p-3 font-mono text-xs text-amber-200 break-all">
                    {revealKey} = {modalResult}
                  </div>
                )}
              </form>
            )}

            {modal === "newTask" && (
              <form
                onSubmit={async (e) => {
                  e.preventDefault();
                  setBusy("mTask");
                  try {
                    await api(`/projects/${projectId}/tasks`, {
                      method: "POST",
                      body: JSON.stringify({ title: modalInput1, description: modalInput2, priority: modalInput3 || "MEDIUM" }),
                    });
                    setModal("");
                    await loadViewData("tasks", projectId);
                    notify("Task created.");
                  } catch (err) {
                    notify((err as Error).message, "err");
                  } finally {
                    setBusy("");
                  }
                }}
                className="space-y-3"
              >
                <input required value={modalInput1} onChange={(e) => setModalInput1(e.target.value)} placeholder="Task Title" className="w-full rounded-lg border border-slate-800 bg-[#070b14] px-3 py-2 text-sm" />
                <input value={modalInput2} onChange={(e) => setModalInput2(e.target.value)} placeholder="Description" className="w-full rounded-lg border border-slate-800 bg-[#070b14] px-3 py-2 text-sm" />
                <select value={modalInput3 || "MEDIUM"} onChange={(e) => setModalInput3(e.target.value)} className="w-full rounded-lg border border-slate-800 bg-[#070b14] px-3 py-2 text-sm">
                  <option value="MEDIUM">MEDIUM</option>
                  <option value="HIGH">HIGH</option>
                  <option value="URGENT">URGENT</option>
                  <option value="LOW">LOW</option>
                </select>
                <ActionButton type="submit" loading={busy === "mTask"} className="w-full">Create Task</ActionButton>
              </form>
            )}

            {modal === "inviteMember" && (
              <form
                onSubmit={async (e) => {
                  e.preventDefault();
                  setBusy("mInv");
                  try {
                    const res = await api<{ inviteToken: string }>(`/projects/${projectId}/invites`, {
                      method: "POST",
                      body: JSON.stringify({ email: modalInput1, role: modalInput2 || "DEVELOPER", expiresInHours: 72 }),
                    });
                    setModalResult(res.inviteToken);
                  } catch (err) {
                    notify((err as Error).message, "err");
                  } finally {
                    setBusy("");
                  }
                }}
                className="space-y-3"
              >
                <input type="email" value={modalInput1} onChange={(e) => setModalInput1(e.target.value)} placeholder="Teammate email" className="w-full rounded-lg border border-slate-800 bg-[#070b14] px-3 py-2 text-sm" />
                <select value={modalInput2 || "DEVELOPER"} onChange={(e) => setModalInput2(e.target.value)} className="w-full rounded-lg border border-slate-800 bg-[#070b14] px-3 py-2 text-sm">
                  <option value="DEVELOPER">DEVELOPER</option>
                  <option value="FREELANCER">FREELANCER</option>
                  <option value="ADMIN">ADMIN</option>
                  <option value="VIEWER">VIEWER</option>
                </select>
                <ActionButton type="submit" loading={busy === "mInv"} className="w-full">Generate Invite Token</ActionButton>
                {modalResult && (
                  <div className="rounded-lg border border-blue-500/40 bg-blue-500/10 p-3 text-xs text-blue-200 break-all">
                    Invite Token: {modalResult}
                  </div>
                )}
              </form>
            )}

            {modal === "notifications" && (
              <div className="space-y-2 max-h-72 overflow-y-auto">
                {notifications.length === 0 ? (
                  <p className="text-xs text-slate-400">No notifications yet.</p>
                ) : (
                  notifications.map((n) => (
                    <div key={n.id} className="rounded-lg border border-slate-800 bg-[#070b14] p-2.5 text-xs">
                      <div className="font-semibold text-white">{n.title}</div>
                      <div className="text-slate-400 mt-0.5">{n.body}</div>
                    </div>
                  ))
                )}
              </div>
            )}

            {modal === "account" && user && (
              <div className="space-y-3 text-xs">
                <div className="rounded-lg border border-slate-800 bg-[#070b14] p-3">
                  <div className="font-semibold text-white">{user.fullName}</div>
                  <div className="text-slate-400">{user.email} • Trust {user.trustScore}/100</div>
                </div>
                <div className="space-y-2">
                  <div className="font-semibold text-slate-300">Register Fingerprint / Face ID Passkey</div>
                  <div className="flex gap-2">
                    <input value={modalInput1} onChange={(e) => setModalInput1(e.target.value)} placeholder="Device name (e.g. Laptop)" className="flex-1 rounded-lg border border-slate-800 bg-[#070b14] px-3 py-1.5" />
                    <ActionButton
                      variant="amber"
                      className="px-3 py-1.5 text-xs"
                      loading={busy === "regPk"}
                      onClick={async () => {
                        setBusy("regPk");
                        try {
                          const opts = await api<PublicKeyCredentialCreationOptions>("/auth/passkeys/register/options", { method: "POST" });
                          opts.challenge = b64urlToBuf(opts.challenge as unknown as string);
                          opts.user.id = b64urlToBuf(opts.user.id as unknown as string);
                          const cred = (await navigator.credentials.create({ publicKey: opts })) as PublicKeyCredential | null;
                          if (!cred) throw new Error("Cancelled");
                          await api("/auth/passkeys/register/finish", {
                            method: "POST",
                            body: JSON.stringify({
                              credentialJson: serializeRegistrationCredential(cred),
                              deviceName: modalInput1 || "My Device",
                            }),
                          });
                          notify("Passkey registered!");
                          setModal("");
                        } catch (err) {
                          notify((err as Error).message, "err");
                        } finally {
                          setBusy("");
                        }
                      }}
                    >
                      Register
                    </ActionButton>
                  </div>
                </div>
                <div className="space-y-2 border-t border-slate-800 pt-2">
                  <div className="flex justify-between items-center">
                    <span className="font-semibold text-slate-300">2FA ({user.totpEnabled ? "Enabled" : "Off"})</span>
                    <ActionButton
                      variant="outline"
                      className="px-2.5 py-1 text-xs"
                      loading={busy === "s2fa"}
                      onClick={async () => {
                        setBusy("s2fa");
                        try {
                          const res = await api<{ secret: string }>("/auth/2fa/setup", { method: "POST" });
                          setTotpSecret(res.secret);
                        } finally {
                          setBusy("");
                        }
                      }}
                    >
                      Setup 2FA
                    </ActionButton>
                  </div>
                  {totpSecret && (
                    <div className="space-y-2">
                      <div className="text-slate-400 break-all">Authenticator Key: <strong className="text-blue-300">{totpSecret}</strong></div>
                      <div className="flex gap-2">
                        <input value={modalInput2} onChange={(e) => setModalInput2(e.target.value)} placeholder="6-digit code" className="flex-1 rounded-lg border border-slate-800 bg-[#070b14] px-3 py-1.5" />
                        <ActionButton
                          className="px-3 py-1.5 text-xs"
                          loading={busy === "e2fa"}
                          onClick={async () => {
                            setBusy("e2fa");
                            try {
                              await api("/auth/2fa/enable", {
                                method: "POST",
                                body: JSON.stringify({ code: modalInput2 }),
                              });
                              notify("2FA Enabled!");
                              setModal("");
                            } catch (err) {
                              notify((err as Error).message, "err");
                            } finally {
                              setBusy("");
                            }
                          }}
                        >
                          Enable
                        </ActionButton>
                      </div>
                    </div>
                  )}
                </div>
                <div className="border-t border-slate-800 pt-2">
                  <div className="font-semibold text-slate-300 mb-1">Active Devices ({devices.length})</div>
                  {devices.slice(0, 3).map((d) => (
                    <div key={d.id} className="text-slate-400">
                      • {d.userAgent || "Web"} ({d.ipAddress || "local"})
                    </div>
                  ))}
                </div>
              </div>
            )}
          </div>
        </div>
      )}
    </div>
  );
}

function modalTitle(modal: string, revealKey: string): string {
  const map: Record<string, string> = {
    newProject: "Create New Project",
    joinInvite: "Join Project via Invite",
    newFile: "Create New File",
    newFolder: "Create New Folder",
    importGithub: "Import GitHub Repository",
    pushGithub: "Commit & Push to GitHub",
    addSecret: "Add Secret to Vault",
    revealSecret: `Reveal ${revealKey}`,
    newTask: "Create Task",
    inviteMember: "Invite Team Member",
    notifications: "Notifications",
    account: "Account & Security",
  };
  return map[modal] || "Workspace";
}
