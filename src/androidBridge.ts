import { parseGamesState } from "./domain/games";
import { parseGuideDocument, parseGuideIndex } from "./domain/guides";
import { asNote, type Note } from "./domain/notes";
import type { GamesHandle } from "./ui/games";
import type { GuidesHandle } from "./ui/guides";
import type { NotesHandle } from "./ui/notes";

export interface AndroidNativeBridge {
  onWebReady(): void;
  onNotesChanged(notesJson: string): void;
  onOpenGuide(fileName: string): void;
  onRequestSync?(): void;
  onRequestGamesState?(): void;
  onInstallRomPack?(consoleId: string): void;
  onCancelRomPackInstall?(): void;
  onDeleteRomPack?(consoleId: string): void;
  onImportPsRoms?(): void;
  onDownloadNasPsGame?(nasGameId: string): void;
  onDeletePsGame?(fileName: string): void;
  onLaunchGame?(consoleId: string, fileName: string): void;
  onToggleFavoriteGame?(consoleId: string, fileName: string): void;
}

export interface AndroidWebApi {
  setTab(tab: "notes" | "guides" | "games"): void;
  setNotes(notesJson: string): void;
  getNotesJson(): string;
  setGuideEntries(indexJson: string): void;
  showGuideDocument(docJson: string | null, error?: string): void;
  setGamesState(stateJson: string): void;
  onEmulatorProgress(progressJson: string): void;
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
  games: GamesHandle;
  showTab: (name: "youtube" | "notes" | "guides" | "games") => void;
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
    setGamesState(stateJson) {
      const parsed = parseGamesState(stateJson);
      if (parsed) deps.games.setState(parsed);
    },
    onEmulatorProgress(progressJson) {
      try {
        const parsed = JSON.parse(progressJson) as unknown;
        if (parsed && typeof parsed === "object") {
          deps.games.setProgress(parsed as Parameters<GamesHandle["setProgress"]>[0]);
        }
      } catch {
        /* ignore malformed payload */
      }
    },
  };

  bridge.onWebReady();
}
