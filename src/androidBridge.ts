import { parseGuideDocument, parseGuideIndex } from "./domain/guides";
import { asNote, type Note } from "./domain/notes";
import type { GuidesHandle } from "./ui/guides";
import type { NotesHandle } from "./ui/notes";

export interface AndroidNativeBridge {
  onWebReady(): void;
  onNotesChanged(notesJson: string): void;
  onOpenGuide(fileName: string): void;
  onRequestSync?(): void;
}

export interface AndroidWebApi {
  setTab(tab: "notes" | "guides"): void;
  setNotes(notesJson: string): void;
  getNotesJson(): string;
  setGuideEntries(indexJson: string): void;
  showGuideDocument(docJson: string | null, error?: string): void;
}

declare global {
  interface Window {
    AndroidBridge?: AndroidNativeBridge;
    __slmAndroid?: AndroidWebApi;
  }
}

export function hasAndroidBridge(): boolean {
  return typeof window !== "undefined" && Boolean(window.AndroidBridge);
}

export function installAndroidBridge(deps: {
  notes: NotesHandle;
  guides: GuidesHandle;
  showTab: (name: "youtube" | "notes" | "guides") => void;
  saveNotes: (notes: Note[]) => void;
}): void {
  const bridge = window.AndroidBridge;
  if (!bridge) return;

  window.__slmAndroid = {
    setTab(tab) {
      deps.showTab(tab);
    },
    setNotes(notesJson) {
      try {
        const parsed = JSON.parse(notesJson) as unknown;
        const rawList = Array.isArray(parsed)
          ? parsed
          : parsed && typeof parsed === "object" && Array.isArray((parsed as { notes?: unknown }).notes)
            ? (parsed as { notes: unknown[] }).notes
            : [];
        const list = rawList.map(asNote).filter((note): note is Note => note !== null);
        deps.saveNotes(list);
        deps.notes.setNotes(list);
      } catch {
        /* ignore malformed payload */
      }
    },
    getNotesJson() {
      const list = deps.notes.flush();
      deps.saveNotes(list);
      return JSON.stringify(list);
    },
    setGuideEntries(indexJson) {
      if (!indexJson) {
        deps.guides.setEntries([]);
        return;
      }
      const parsed = parseGuideIndex(indexJson);
      if (parsed.ok) deps.guides.setEntries(parsed.guides);
    },
    showGuideDocument(docJson, error) {
      if (!docJson) {
        deps.guides.showDocument(null, error || "手順書を表示できません。");
        return;
      }
      const parsed = parseGuideDocument(docJson);
      if (!parsed.ok) deps.guides.showDocument(null, parsed.error);
      else deps.guides.showDocument(parsed.document);
    },
  };

  bridge.onWebReady();
}
