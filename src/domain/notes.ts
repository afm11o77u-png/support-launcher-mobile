import { DEVICE_MOBILE, NOTES_TOMBSTONE_MS, newHexId } from "./constants";
import { emptyGrid, ensureSize, type NoteGrid } from "./grid";
import { bool, clone, cmpIgnoreCase, extrasOf, isRecord, num, parseJson, str, stringifyJson } from "./records";
import { contentHash } from "./sha256";
import { compareUtc, olderThan } from "./time";

export interface SecretField {
  id: string;
  label: string;
  value: string;
  kind: string;
  extras?: Record<string, unknown>;
}

export interface NoteBox {
  id: string;
  title: string;
  x: number;
  y: number;
  width: number;
  height: number;
  text: string;
  extras?: Record<string, unknown>;
}

export type NoteScope = "personal" | "work";

export interface Note {
  id: string;
  title: string;
  body: string;
  kind: string;
  scope: NoteScope;
  boxes: NoteBox[];
  grid?: NoteGrid;
  category: string;
  tags: string[];
  secrets: SecretField[];
  mailAccountId?: string;
  protectedData?: string;
  order: number;
  deleted: boolean;
  updatedAt: string;
  updatedBy?: string;
  extras?: Record<string, unknown>;
}

export interface NotesMergeResult {
  merged: Note[];
  localChanged: boolean;
  remoteChanged: boolean;
  conflictsResolved: number;
}

const NOTE_KEYS = [
  "id",
  "title",
  "body",
  "kind",
  "scope",
  "boxes",
  "grid",
  "category",
  "tags",
  "secrets",
  "mailAccountId",
  "protectedData",
  "order",
  "deleted",
  "updatedAt",
  "updatedBy",
  "extras",
] as const;

const BOX_KEYS = ["id", "title", "x", "y", "width", "height", "text", "extras"] as const;
const SECRET_KEYS = ["id", "label", "value", "kind", "extras"] as const;
const GRID_KEYS = [
  "schemaVersion",
  "rowCount",
  "columnCount",
  "columnWidths",
  "rowHeights",
  "cells",
  "updatedAt",
  "extras",
] as const;

export function normalizeNoteScope(value: unknown): NoteScope {
  return typeof value === "string" && value.trim().toLowerCase() === "work" ? "work" : "personal";
}

export function isGridNote(note: Note): boolean {
  return note.kind.toLowerCase() === "grid";
}

export function isCanvasNote(note: Note): boolean {
  return !isGridNote(note) && (note.kind.toLowerCase() === "canvas" || note.boxes.length > 0);
}

export function isProtectedNote(note: Note): boolean {
  return typeof note.protectedData === "string" && note.protectedData.length > 0;
}

export function kindBadge(note: Note): string {
  if (isGridNote(note)) return "セル表";
  if (isCanvasNote(note)) return "自由枠";
  return "メモ帳";
}

function csharpBool(value: boolean): string {
  return value ? "True" : "False";
}

function formatR(value: number): string {
  if (!Number.isFinite(value)) return "NaN";
  if (Object.is(value, -0)) return "0";
  return String(value);
}

function roundDigits(value: number, digits: number): number {
  const scale = 10 ** digits;
  return Math.round(value * scale) / scale;
}

function gridSignature(grid: NoteGrid): string {
  const sized = ensureSize(grid);
  const cells = sized.cells.join("\u001d");
  const cols = sized.columnWidths.map((width) => formatR(roundDigits(width, 2))).join(",");
  const rows = sized.rowHeights.map((height) => formatR(roundDigits(height, 2))).join(",");
  return `${sized.rowCount}x${sized.columnCount}|${cols}|${rows}|${cells}`;
}

export function noteContentHash(note: Note): string {
  const kindSig = isGridNote(note) ? "grid" : isCanvasNote(note) ? "canvas" : "text";
  const tags = note.tags.join("\u001f");
  const scope = normalizeNoteScope(note.scope);
  if (isProtectedNote(note)) {
    const payload = [
      note.id,
      note.title,
      kindSig,
      note.protectedData ?? "",
      note.category,
      tags,
      note.mailAccountId ?? "",
      scope,
      formatR(note.order),
      csharpBool(note.deleted),
    ].join("\n");
    return contentHash(payload);
  }
  const secrets = note.secrets.map((secret) => `${secret.id}\n${secret.label}\n${secret.kind}\n${secret.value}`).join("\u001e");
  const boxes =
    note.boxes.length === 0
      ? ""
      : note.boxes
          .map(
            (box) =>
              `${box.id}\n${box.title}\n${formatR(roundDigits(box.x, 1))}\n${formatR(roundDigits(box.y, 1))}\n${formatR(roundDigits(box.width, 1))}\n${formatR(roundDigits(box.height, 1))}\n${box.text}`,
          )
          .join("\u001c");
  const gridSig = note.grid ? gridSignature(note.grid) : "";
  const payload = [
    note.id,
    note.title,
    note.body,
    kindSig,
    boxes,
    gridSig,
    note.category,
    tags,
    secrets,
    note.mailAccountId ?? "",
    scope,
    formatR(note.order),
    csharpBool(note.deleted),
  ].join("\n");
  return contentHash(payload);
}

function asBox(raw: unknown): NoteBox | null {
  if (!isRecord(raw)) return null;
  const id = str(raw.id);
  if (!id) return null;
  return {
    id,
    title: str(raw.title),
    x: num(raw.x),
    y: num(raw.y),
    width: num(raw.width, 280),
    height: num(raw.height, 160),
    text: str(raw.text),
    extras: extrasOf(raw, BOX_KEYS),
  };
}

function asSecret(raw: unknown): SecretField | null {
  if (!isRecord(raw)) return null;
  return {
    id: str(raw.id),
    label: str(raw.label),
    value: str(raw.value),
    kind: str(raw.kind) || "password",
    extras: extrasOf(raw, SECRET_KEYS),
  };
}

function asGrid(raw: unknown): NoteGrid | undefined {
  if (!isRecord(raw)) return undefined;
  const cells = Array.isArray(raw.cells) ? raw.cells.map((cell) => (cell == null ? "" : String(cell))) : [];
  const widths = Array.isArray(raw.columnWidths) ? raw.columnWidths.map((value) => num(value, 100)) : [];
  const heights = Array.isArray(raw.rowHeights) ? raw.rowHeights.map((value) => num(value, 24)) : [];
  return {
    schemaVersion: num(raw.schemaVersion, 2),
    rowCount: num(raw.rowCount),
    columnCount: num(raw.columnCount),
    columnWidths: widths,
    rowHeights: heights,
    cells,
    updatedAt: raw.updatedAt == null ? undefined : str(raw.updatedAt),
    extras: extrasOf(raw, GRID_KEYS),
  };
}

export function asNote(raw: unknown): Note | null {
  if (!isRecord(raw)) return null;
  const id = str(raw.id).trim();
  if (!id) return null;
  const boxes = Array.isArray(raw.boxes) ? raw.boxes.map(asBox).filter((box): box is NoteBox => box !== null) : [];
  const secrets = Array.isArray(raw.secrets)
    ? raw.secrets.map(asSecret).filter((secret): secret is SecretField => secret !== null)
    : [];
  const tags = Array.isArray(raw.tags) ? raw.tags.map((tag) => String(tag)) : [];
  const note: Note = {
    id,
    title: str(raw.title),
    body: str(raw.body),
    kind: str(raw.kind) || "text",
    scope: normalizeNoteScope(raw.scope),
    boxes,
    category: str(raw.category),
    tags,
    secrets,
    order: num(raw.order),
    deleted: bool(raw.deleted),
    updatedAt: str(raw.updatedAt),
    extras: extrasOf(raw, NOTE_KEYS),
  };
  const grid = asGrid(raw.grid);
  if (grid) note.grid = grid;
  if (typeof raw.protectedData === "string" && raw.protectedData.length > 0) note.protectedData = raw.protectedData;
  if (typeof raw.mailAccountId === "string" && raw.mailAccountId.length > 0) note.mailAccountId = raw.mailAccountId;
  if (raw.updatedBy != null && str(raw.updatedBy)) note.updatedBy = str(raw.updatedBy);
  return note;
}

export function parseNotesJson(json: string): { ok: true; notes: Note[] } | { ok: false; error: string } {
  try {
    const data = parseJson(json);
    const list = Array.isArray(data) ? data : isRecord(data) ? data.notes : null;
    if (!Array.isArray(list)) return { ok: false, error: "notes.json の形式が違います" };
    const notes = list.map(asNote).filter((note): note is Note => note !== null);
    return { ok: true, notes };
  } catch {
    return { ok: false, error: "notes.json を読めません" };
  }
}

function withEnsuredGrid(note: Note): Note {
  if (!note.grid || isProtectedNote(note)) return note;
  return { ...note, grid: ensureSize(note.grid) };
}

export function mergeNotes(local: readonly Note[] | null | undefined, remote: readonly Note[] | null | undefined, nowIso: string): NotesMergeResult {
  const localMap = new Map<string, Note>();
  for (const note of local ?? []) {
    if (!note.id || !note.id.trim()) continue;
    localMap.set(note.id.toLowerCase(), clone(note));
  }
  const remoteMap = new Map<string, Note>();
  for (const note of remote ?? []) {
    if (!note.id || !note.id.trim()) continue;
    remoteMap.set(note.id.toLowerCase(), clone(note));
  }
  const ids = [...new Set([...localMap.keys(), ...remoteMap.keys()])].sort(cmpIgnoreCase);
  const merged: Note[] = [];
  let localChanged = false;
  let remoteChanged = false;
  let conflictsResolved = 0;

  for (const id of ids) {
    const left = localMap.get(id);
    const right = remoteMap.get(id);
    let chosen: Note;
    if (left && !right) {
      chosen = clone(left);
      remoteChanged = true;
    } else if (!left && right) {
      chosen = clone(right);
      localChanged = true;
    } else if (left && right) {
      const leftHash = noteContentHash(left);
      const rightHash = noteContentHash(right);
      if (leftHash === rightHash) {
        chosen = clone(compareUpdated(right, left) > 0 ? right : left);
      } else {
        conflictsResolved++;
        if (compareUpdated(right, left) > 0) {
          chosen = clone(right);
          localChanged = true;
        } else {
          chosen = clone(left);
          remoteChanged = true;
        }
      }
    } else {
      continue;
    }
    if (chosen.deleted && olderThan(chosen.updatedAt, nowIso, NOTES_TOMBSTONE_MS)) continue;
    chosen.scope = normalizeNoteScope(chosen.scope);
    merged.push(withEnsuredGrid(chosen));
  }

  return { merged, localChanged, remoteChanged, conflictsResolved };
}

function compareUpdated(a: Note, b: Note): number {
  return compareUtc(a.updatedAt, b.updatedAt);
}

function serializeBox(box: NoteBox): Record<string, unknown> {
  return {
    ...(box.extras ?? {}),
    id: box.id,
    title: box.title,
    x: box.x,
    y: box.y,
    width: box.width,
    height: box.height,
    text: box.text,
  };
}

function serializeSecret(secret: SecretField): Record<string, unknown> {
  return {
    ...(secret.extras ?? {}),
    id: secret.id,
    label: secret.label,
    value: secret.value,
    kind: secret.kind,
  };
}

function serializeGrid(grid: NoteGrid): Record<string, unknown> {
  const sized = ensureSize(grid);
  return {
    ...(sized.extras ?? {}),
    schemaVersion: sized.schemaVersion,
    rowCount: sized.rowCount,
    columnCount: sized.columnCount,
    columnWidths: sized.columnWidths,
    rowHeights: sized.rowHeights,
    cells: sized.cells,
    updatedAt: sized.updatedAt,
  };
}

export function serializeNote(note: Note): Record<string, unknown> {
  const stored = withEnsuredGrid(note);
  return {
    ...(stored.extras ?? {}),
    id: stored.id,
    title: stored.title,
    body: stored.body,
    kind: stored.kind,
    scope: normalizeNoteScope(stored.scope),
    boxes: stored.boxes.map(serializeBox),
    grid: stored.grid ? serializeGrid(stored.grid) : undefined,
    category: stored.category,
    tags: stored.tags,
    secrets: stored.secrets.map(serializeSecret),
    mailAccountId: stored.mailAccountId,
    protectedData: stored.protectedData,
    order: stored.order,
    deleted: stored.deleted,
    updatedAt: stored.updatedAt,
    updatedBy: stored.updatedBy,
  };
}

export function serializeNotesDocument(notes: readonly Note[], updatedAt: string, device = DEVICE_MOBILE): string {
  return stringifyJson({
    schemaVersion: 1,
    updatedAt,
    device,
    notes: notes.map(serializeNote),
  });
}

export function visibleNotes(notes: readonly Note[]): Note[] {
  return notes
    .filter((note) => !note.deleted)
    .sort((a, b) => a.order - b.order || cmpIgnoreCase(a.title, b.title));
}

export function createNote(
  kind: "text" | "canvas" | "grid",
  notes: readonly Note[],
  nowIso: string,
  device = DEVICE_MOBILE,
  scope: NoteScope = "personal",
): Note {
  const order = notes.reduce((max, note) => Math.max(max, note.order), 0) + 1;
  const base: Note = {
    id: newHexId("note-", 12),
    title: kind === "grid" ? "新しいセル表" : kind === "canvas" ? "新しい自由枠" : "新しいメモ",
    body: "",
    kind,
    scope: normalizeNoteScope(scope),
    boxes: [],
    category: "",
    tags: [],
    secrets: [],
    order,
    deleted: false,
    updatedAt: nowIso,
    updatedBy: device,
  };
  if (kind === "canvas") {
    base.boxes = [
      {
        id: newHexId("box-", 10),
        title: "枠1",
        x: 16,
        y: 16,
        width: 280,
        height: 160,
        text: "",
      },
    ];
  }
  if (kind === "grid") base.grid = emptyGrid(8, 4, nowIso);
  return base;
}

export function markNoteDeleted(note: Note, nowIso: string, device = DEVICE_MOBILE): Note {
  return { ...clone(note), deleted: true, updatedAt: nowIso, updatedBy: device };
}

export function nextBox(note: Note): NoteBox {
  const index = note.boxes.length + 1;
  return {
    id: newHexId("box-", 10),
    title: `枠${index}`,
    x: 16 + note.boxes.length * 18,
    y: 16 + note.boxes.length * 18,
    width: 280,
    height: 160,
    text: "",
  };
}
