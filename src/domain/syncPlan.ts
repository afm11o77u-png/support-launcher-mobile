import { DEVICE_MOBILE } from "./constants";
import { mergeNotes, parseNotesJson, serializeNotesDocument, type Note } from "./notes";
import {
  makePlaybackState,
  shouldOfferResume,
  shouldUploadPlaybackState,
  type PlaybackState,
  type ResumeContext,
} from "./playback";
import { isRecord, parseJson, str } from "./records";
import {
  bookSignature,
  mergeShortcuts,
  parseShortcutsJson,
  serializeShortcutsDocument,
  shortcutsChanged,
  type ShortcutBook,
} from "./shortcuts";

export interface NotesSyncPlan {
  ok: true;
  merged: Note[];
  uploadJson: string | null;
  localChanged: boolean;
  remoteChanged: boolean;
  conflictsResolved: number;
}

export interface ShortcutsSyncPlan {
  ok: true;
  book: ShortcutBook;
  newBase: Record<string, string>;
  uploadJson: string | null;
  localChanged: boolean;
  remoteChanged: boolean;
}

export interface PlaybackSyncPlan {
  ok: true;
  remote: PlaybackState | null;
  offerResume: boolean;
  uploadJson: string | null;
}

export interface SyncError {
  ok: false;
  error: string;
}

function playbackFromJson(json: string): { ok: true; state: PlaybackState | null } | SyncError {
  try {
    const data = parseJson(json);
    if (data == null) return { ok: true, state: null };
    if (!isRecord(data)) return { ok: false, error: "youtube-state.json の形式が違います" };
    const videoId = str(data.videoId).trim();
    if (!videoId) return { ok: true, state: null };
    const position = typeof data.positionSeconds === "number" ? data.positionSeconds : Number(data.positionSeconds);
    return {
      ok: true,
      state: {
        schemaVersion: typeof data.schemaVersion === "number" ? data.schemaVersion : 1,
        videoId,
        title: str(data.title),
        positionSeconds: Number.isFinite(position) ? position : 0,
        updatedAt: str(data.updatedAt),
        device: str(data.device),
        url: data.url == null ? undefined : str(data.url),
      },
    };
  } catch {
    return { ok: false, error: "youtube-state.json を読めません" };
  }
}

export function serializePlayback(state: PlaybackState): string {
  return JSON.stringify(
    {
      schemaVersion: state.schemaVersion || 1,
      videoId: state.videoId,
      title: state.title,
      positionSeconds: state.positionSeconds,
      updatedAt: state.updatedAt,
      device: state.device,
      url: state.url,
    },
    null,
    2,
  );
}

export function planNotesSync(local: readonly Note[], remoteJson: string | null, nowIso: string, device = DEVICE_MOBILE): NotesSyncPlan | SyncError {
  let remote: Note[] = [];
  if (remoteJson != null) {
    const parsed = parseNotesJson(remoteJson);
    if (!parsed.ok) return parsed;
    remote = parsed.notes;
  }
  const merged = mergeNotes(local, remote, nowIso);
  const missing = remoteJson == null;
  const upload = merged.remoteChanged || missing;
  return {
    ok: true,
    merged: merged.merged,
    uploadJson: upload ? serializeNotesDocument(merged.merged, nowIso, device) : null,
    localChanged: merged.localChanged,
    remoteChanged: merged.remoteChanged,
    conflictsResolved: merged.conflictsResolved,
  };
}

export function planShortcutsSync(
  local: ShortcutBook,
  remoteJson: string | null,
  base: Record<string, string>,
  nowIso: string,
  device = DEVICE_MOBILE,
): ShortcutsSyncPlan | SyncError {
  let remote: ShortcutBook = { folders: [], items: [] };
  if (remoteJson != null) {
    const parsed = parseShortcutsJson(remoteJson);
    if (!parsed.ok) return parsed;
    remote = parsed.book;
  }
  const result = mergeShortcuts(local, remote, base, nowIso);
  const missing = remoteJson == null;
  const remoteChanged = shortcutsChanged(remote, result.book);
  const localChanged = shortcutsChanged(local, result.book);
  const upload = remoteChanged || missing;
  return {
    ok: true,
    book: result.book,
    newBase: result.newBase,
    uploadJson: upload ? serializeShortcutsDocument(result.book, nowIso, device) : null,
    localChanged,
    remoteChanged,
  };
}

export function planPlaybackSync(
  local: PlaybackState | null,
  remoteJson: string | null,
  ctx: ResumeContext,
): PlaybackSyncPlan | SyncError {
  let remote: PlaybackState | null = null;
  if (remoteJson != null && remoteJson.trim()) {
    const parsed = playbackFromJson(remoteJson);
    if (!parsed.ok) return parsed;
    remote = parsed.state;
  }
  const device = ctx.localDevice ?? DEVICE_MOBILE;
  const offerResume = shouldOfferResume(remote, { ...ctx, localDevice: device });
  const upload = local != null && shouldUploadPlaybackState(local, remote, device);
  return {
    ok: true,
    remote,
    offerResume,
    uploadJson: upload && local ? serializePlayback(local) : null,
  };
}

export function playbackFromInput(input: {
  videoId: string;
  title?: string;
  positionSeconds: number;
  updatedAt: string;
  device?: string;
}): PlaybackState {
  return makePlaybackState({ ...input, device: input.device ?? DEVICE_MOBILE });
}

export function signaturesEqual(a: ShortcutBook, b: ShortcutBook): boolean {
  return bookSignature(a) === bookSignature(b);
}
