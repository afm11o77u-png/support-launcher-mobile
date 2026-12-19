import { DEFAULT_FOLDER_NAME, normalizeFolderName } from "./domain/constants";
import { asNote, type Note } from "./domain/notes";
import type { PlaybackState } from "./domain/playback";
import { emptyBook, parseShortcutsJson, type ShortcutBook } from "./domain/shortcuts";

const SETTINGS = "slm.v1.settings";
const PLAYBACK = "slm.v1.playback";
const META = "slm.v1.playbackMeta";
const SHORTCUTS = "slm.v1.shortcuts";
const SHORTCUT_BASE = "slm.v1.shortcutBase";
const NOTES = "slm.v1.notes";
const STATUS = "slm.v1.status";

export interface Settings {
  clientId: string;
  folderName: string;
}

export interface PlaybackMeta {
  lastLocalSavedAt: string | null;
  lastAppliedRemoteAt: string | null;
}

export interface SyncStatus {
  at: string | null;
  message: string;
}

function readRaw<T>(key: string): T | null {
  try {
    const raw = localStorage.getItem(key);
    if (!raw) return null;
    return JSON.parse(raw) as T;
  } catch {
    return null;
  }
}

function writeRaw(key: string, value: unknown): void {
  try {
    localStorage.setItem(key, JSON.stringify(value));
  } catch {
    /* 容量超過でも画面上の編集は続ける */
  }
}

export function loadSettings(): Settings {
  const raw = readRaw<Partial<Settings>>(SETTINGS);
  return {
    clientId: typeof raw?.clientId === "string" ? raw.clientId : "",
    folderName: normalizeFolderName(typeof raw?.folderName === "string" ? raw.folderName : DEFAULT_FOLDER_NAME),
  };
}

export function saveSettings(settings: Settings): void {
  writeRaw(SETTINGS, {
    clientId: settings.clientId.trim(),
    folderName: normalizeFolderName(settings.folderName),
  });
}

export function loadPlayback(): PlaybackState | null {
  const raw = readRaw<PlaybackState>(PLAYBACK);
  if (!raw || typeof raw.videoId !== "string" || !raw.videoId) return null;
  return raw;
}

export function savePlayback(state: PlaybackState | null): void {
  if (!state) localStorage.removeItem(PLAYBACK);
  else writeRaw(PLAYBACK, state);
}

export function loadMeta(): PlaybackMeta {
  const raw = readRaw<PlaybackMeta>(META);
  return {
    lastLocalSavedAt: raw?.lastLocalSavedAt ?? null,
    lastAppliedRemoteAt: raw?.lastAppliedRemoteAt ?? null,
  };
}

export function saveMeta(meta: PlaybackMeta): void {
  writeRaw(META, meta);
}

export function loadShortcuts(): ShortcutBook {
  const raw = readRaw<unknown>(SHORTCUTS);
  if (!raw) return emptyBook();
  const parsed = parseShortcutsJson(JSON.stringify(raw));
  return parsed.ok ? parsed.book : emptyBook();
}

export function saveShortcuts(book: ShortcutBook): void {
  writeRaw(SHORTCUTS, book);
}

export function loadShortcutBase(): Record<string, string> {
  const raw = readRaw<Record<string, string>>(SHORTCUT_BASE);
  return raw && typeof raw === "object" ? raw : {};
}

export function saveShortcutBase(base: Record<string, string>): void {
  writeRaw(SHORTCUT_BASE, base);
}

export function loadNotes(): Note[] {
  const raw = readRaw<unknown[]>(NOTES);
  if (!Array.isArray(raw)) return [];
  return raw.map(asNote).filter((note): note is Note => note !== null);
}

export function saveNotes(notes: Note[]): void {
  writeRaw(NOTES, notes);
}

export function loadStatus(): SyncStatus {
  return readRaw<SyncStatus>(STATUS) ?? { at: null, message: "" };
}

export function saveStatus(status: SyncStatus): void {
  writeRaw(STATUS, status);
}
