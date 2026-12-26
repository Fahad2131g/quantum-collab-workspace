"use client";

import React, { useMemo, useState } from "react";
import {
  ChevronDown,
  ChevronRight,
  FileCode2,
  FilePlus2,
  Folder,
  FolderOpen,
  FolderPlus,
} from "lucide-react";

export interface WorkspaceFileItem {
  id: string;
  path: string;
  folder: boolean;
  currentVersion: number;
}

interface TreeNode {
  name: string;
  fullPath: string;
  isFolder: boolean;
  file?: WorkspaceFileItem;
  children: TreeNode[];
}

function buildTree(items: WorkspaceFileItem[]): TreeNode[] {
  const root: TreeNode[] = [];

  function findOrCreateFolder(nodes: TreeNode[], name: string, fullPath: string): TreeNode {
    let existing = nodes.find((n) => n.isFolder && n.name === name);
    if (!existing) {
      existing = { name, fullPath, isFolder: true, children: [] };
      nodes.push(existing);
    }
    return existing;
  }

  for (const item of items) {
    const parts = item.path.split("/").filter(Boolean);
    let currentLevel = root;
    let runningPath = "";

    for (let i = 0; i < parts.length; i++) {
      const part = parts[i];
      runningPath = runningPath ? `${runningPath}/${part}` : part;
      const isLast = i === parts.length - 1;

      if (isLast && !item.folder) {
        currentLevel.push({
          name: part,
          fullPath: runningPath,
          isFolder: false,
          file: item,
          children: [],
        });
      } else {
        const folderNode = findOrCreateFolder(currentLevel, part, runningPath);
        if (isLast && item.folder) {
          folderNode.file = item;
        }
        currentLevel = folderNode.children;
      }
    }
  }

  function sortNodes(nodes: TreeNode[]) {
    nodes.sort((a, b) => {
      if (a.isFolder !== b.isFolder) return a.isFolder ? -1 : 1;
      return a.name.localeCompare(b.name);
    });
    nodes.forEach((n) => n.isFolder && sortNodes(n.children));
  }

  sortNodes(root);
  return root;
}

interface FileTreeProps {
  files: WorkspaceFileItem[];
  activeFileId?: string;
  busyFileId?: string;
  onSelectFile: (file: WorkspaceFileItem) => void;
  onCreateInFolder: (folderPath: string, type: "file" | "folder") => void;
}

export function FileTree({
  files,
  activeFileId,
  busyFileId,
  onSelectFile,
  onCreateInFolder,
}: FileTreeProps) {
  const [expanded, setExpanded] = useState<Record<string, boolean>>({});
  const tree = useMemo(() => buildTree(files), [files]);

  function toggleFolder(path: string) {
    setExpanded((prev) => ({ ...prev, [path]: !prev[path] }));
  }

  function renderNode(node: TreeNode, depth: number) {
    const isOpen = !!expanded[node.fullPath];
    const paddingLeft = 8 + depth * 14;

    if (node.isFolder) {
      return (
        <div key={`dir-${node.fullPath}`}>
          <div
            style={{ paddingLeft }}
            onClick={() => toggleFolder(node.fullPath)}
            className="group flex items-center justify-between pr-1.5 py-1 rounded-md text-xs text-slate-300 hover:bg-slate-800/70 cursor-pointer select-none"
          >
            <div className="flex items-center gap-1.5 min-w-0">
              {isOpen ? (
                <ChevronDown className="w-3.5 h-3.5 text-slate-400 shrink-0" />
              ) : (
                <ChevronRight className="w-3.5 h-3.5 text-slate-400 shrink-0" />
              )}
              {isOpen ? (
                <FolderOpen className="w-3.5 h-3.5 text-amber-400 shrink-0" />
              ) : (
                <Folder className="w-3.5 h-3.5 text-amber-400/90 shrink-0" />
              )}
              <span className="truncate font-medium">{node.name}</span>
            </div>
            <div className="hidden group-hover:flex items-center gap-0.5 shrink-0">
              <button
                type="button"
                title={`New file inside ${node.fullPath}`}
                onClick={(e) => {
                  e.stopPropagation();
                  setExpanded((p) => ({ ...p, [node.fullPath]: true }));
                  onCreateInFolder(node.fullPath, "file");
                }}
                className="p-0.5 rounded hover:bg-slate-700 text-slate-400 hover:text-blue-400 cursor-pointer"
              >
                <FilePlus2 className="w-3 h-3" />
              </button>
              <button
                type="button"
                title={`New folder inside ${node.fullPath}`}
                onClick={(e) => {
                  e.stopPropagation();
                  setExpanded((p) => ({ ...p, [node.fullPath]: true }));
                  onCreateInFolder(node.fullPath, "folder");
                }}
                className="p-0.5 rounded hover:bg-slate-700 text-slate-400 hover:text-amber-400 cursor-pointer"
              >
                <FolderPlus className="w-3 h-3" />
              </button>
            </div>
          </div>
          {isOpen && (
            <div>
              {node.children.length === 0 ? (
                <div
                  style={{ paddingLeft: paddingLeft + 20 }}
                  className="py-1 text-[11px] text-slate-500 italic"
                >
                  Empty folder
                </div>
              ) : (
                node.children.map((child) => renderNode(child, depth + 1))
              )}
            </div>
          )}
        </div>
      );
    }

    const f = node.file!;
    const active = activeFileId === f.id;
    return (
      <button
        key={f.id}
        type="button"
        style={{ paddingLeft: paddingLeft + 16 }}
        onClick={() => onSelectFile(f)}
        className={`w-full text-left pr-2 py-1 rounded-md text-xs flex items-center justify-between transition-colors cursor-pointer ${
          active
            ? "bg-blue-600/20 text-blue-300 border border-blue-500/30"
            : "text-slate-300 hover:bg-slate-800/60"
        }`}
      >
        <span className="flex items-center gap-1.5 min-w-0">
          <FileCode2 className="w-3.5 h-3.5 text-blue-400/90 shrink-0" />
          <span className="truncate">{node.name}</span>
        </span>
        <span className="text-[10px] text-slate-500 shrink-0 ml-1">
          {busyFileId === f.id ? "..." : `v${f.currentVersion}`}
        </span>
      </button>
    );
  }

  if (tree.length === 0) {
    return (
      <p className="p-3 text-xs text-slate-500">
        No files yet. Click +File, +Dir, or Import a GitHub repo.
      </p>
    );
  }

  return <div className="space-y-0.5">{tree.map((n) => renderNode(n, 0))}</div>;
}
