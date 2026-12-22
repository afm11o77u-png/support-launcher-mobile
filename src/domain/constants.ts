export const DEVICE_MOBILE = "mobile";
export const DEVICE_PC = "pc";
export const DEFAULT_FOLDER_NAME = "SupportLauncherSync";
export const DRIVE_FILE_SCOPE = "https://www.googleapis.com/auth/drive.file";
export const DRIVE_READONLY_SCOPE = "https://www.googleapis.com/auth/drive.readonly";
export const DRIVE_WEB_SCOPES = `${DRIVE_FILE_SCOPE} ${DRIVE_READONLY_SCOPE}`;

export const FILE_YOUTUBE_STATE = "youtube-state.json";
export const FILE_YOUTUBE_SHORTCUTS = "youtube-shortcuts.json";
export const FILE_NOTES = "notes.json";
export const FILE_EMULATOR_FAVORITES = "emulator-favorites.json";
export const FOLDER_GUIDES = "guides";
export const FILE_GUIDES_INDEX = "index.json";
export const LATEST_JSON_FILE_ID = "1RdlI17Z2Wn98R_ZRcZxjbsB55RFn_JA7";

/** メモのトゥームストーン保持期間。PC 版 MobileSyncLogic.TombstoneLifetime。 */
export const NOTES_TOMBSTONE_MS = 90 * 24 * 60 * 60 * 1000;

/**
 * ショートカットのトゥームストーン保持期間。
 * 仕様書の目安は 90 日だが、PC 版の同期経路 YouTubeShortcutsMerger は
 * RegistryMerger.TombstoneLifetime（180 日）で整理する。こちらを合わせる。
 */
export const SHORTCUT_TOMBSTONE_MS = 180 * 24 * 60 * 60 * 1000;

export const SHORTCUT_BASE_PREFIX = "mobile:";

export function normalizeFolderName(folderName: string | null | undefined): string {
  if (folderName == null || !folderName.trim()) return DEFAULT_FOLDER_NAME;
  return folderName.trim();
}

export function newHexId(prefix: string, length: number): string {
  const bytes = new Uint8Array(Math.ceil(length / 2));
  crypto.getRandomValues(bytes);
  let hex = "";
  for (const byte of bytes) hex += byte.toString(16).padStart(2, "0");
  return prefix + hex.slice(0, length);
}
