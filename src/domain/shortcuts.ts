import { DEVICE_MOBILE, SHORTCUT_BASE_PREFIX, SHORTCUT_TOMBSTONE_MS, newHexId } from "./constants";
import { bool, clone, extrasOf, isRecord, num, parseJson, sameText, str, stringifyJson } from "./records";
import { contentHash } from "./sha256";
import { compareUtc, olderThan } from "./time";
import { iconUrlFor, parseShortcutLink, resolveShortcutTitle } from "./youtubeUrl";

export interface ShortcutFolder {
  id: string;
  parentId: string;
  name: string;
  order: number;
  deleted: boolean;
  updatedAt: string;
  updatedBy?: string;
  extras?: Record<string, unknown>;
}

export interface ShortcutItem {
  id: string;
  folderId: string;
  url: string;
  title: string;
  iconUrl?: string;
  order: number;
  deleted: boolean;
  updatedAt: string;
  updatedBy?: string;
  extras?: Record<string, unknown>;
}

export interface ShortcutBook {
  folders: ShortcutFolder[];
  items: ShortcutItem[];
}

export interface ShortcutsMergeResult {
  book: ShortcutBook;
  newBase: Record<string, string>;
}

const FOLDER_KEYS = ["id", "parentId", "name", "order", "deleted", "updatedAt", "updatedBy", "extras"] as const;
const ITEM_KEYS = ["id", "folderId", "url", "title", "iconUrl", "order", "deleted", "updatedAt", "updatedBy", "extras"] as const;

function csharpBool(value: boolean): string {
  return value ? "True" : "False";
}

function formatR(value: number): string {
  if (!Number.isFinite(value)) return "NaN";
  if (Object.is(value, -0)) return "0";
  return String(value);
}

export function folderContentHash(folder: ShortcutFolder): string {
  return contentHash(`${folder.id}\n${folder.parentId}\n${folder.name}\n${formatR(folder.order)}\n${csharpBool(folder.deleted)}`);
}

export function itemContentHash(item: ShortcutItem): string {
  return contentHash(
    `${item.id}\n${item.folderId}\n${item.url}\n${item.title}\n${item.iconUrl ?? ""}\n${formatR(item.order)}\n${csharpBool(item.deleted)}`,
  );
}

export function emptyBook(): ShortcutBook {
  return { folders: [], items: [] };
}

function asFolder(raw: unknown): ShortcutFolder | null {
  if (!isRecord(raw)) return null;
  const id = str(raw.id).trim();
  if (!id) return null;
  return {
    id,
    parentId: str(raw.parentId),
    name: str(raw.name),
    order: num(raw.order),
    deleted: bool(raw.deleted),
    updatedAt: str(raw.updatedAt),
    updatedBy: raw.updatedBy == null || str(raw.updatedBy) === "" ? undefined : str(raw.updatedBy),
    extras: extrasOf(raw, FOLDER_KEYS),
  };
}

function asItem(raw: unknown): ShortcutItem | null {
  if (!isRecord(raw)) return null;
  const id = str(raw.id).trim();
  if (!id) return null;
  const icon = raw.iconUrl == null ? undefined : str(raw.iconUrl);
  return {
    id,
    folderId: str(raw.folderId),
    url: str(raw.url),
    title: str(raw.title),
    iconUrl: icon || undefined,
    order: num(raw.order),
    deleted: bool(raw.deleted),
    updatedAt: str(raw.updatedAt),
    updatedBy: raw.updatedBy == null || str(raw.updatedBy) === "" ? undefined : str(raw.updatedBy),
    extras: extrasOf(raw, ITEM_KEYS),
  };
}

export function parseShortcutsJson(json: string): { ok: true; book: ShortcutBook } | { ok: false; error: string } {
  try {
    const data = parseJson(json);
    if (!isRecord(data)) return { ok: false, error: "youtube-shortcuts.json の形式が違います" };
    const folders = Array.isArray(data.folders) ? data.folders.map(asFolder).filter((folder): folder is ShortcutFolder => !!folder) : [];
    const items = Array.isArray(data.items) ? data.items.map(asItem).filter((item): item is ShortcutItem => !!item) : [];
    return { ok: true, book: { folders, items } };
  } catch {
    return { ok: false, error: "youtube-shortcuts.json を読めません" };
  }
}

function compareUpdated(a: string, b: string): number {
  return compareUtc(a, b);
}

function toMap<T extends { id: string; updatedAt: string }>(list: readonly T[]): Map<string, T> {
  const map = new Map<string, T>();
  for (const entry of list) {
    if (!entry.id || !entry.id.trim()) continue;
    const key = entry.id.toLowerCase();
    const current = map.get(key);
    if (!current || compareUpdated(entry.updatedAt, current.updatedAt) > 0) map.set(key, entry);
  }
  return map;
}

function lookupBase(base: Record<string, string>, key: string): string | undefined {
  if (key in base) return base[key];
  const found = Object.keys(base).find((candidate) => candidate.toLowerCase() === key.toLowerCase());
  return found ? base[found] : undefined;
}

function mergeList<T extends { id: string; deleted: boolean; updatedAt: string }>(
  local: readonly T[],
  remote: readonly T[],
  base: Record<string, string>,
  prefix: string,
  nowIso: string,
  hash: (value: T) => string,
  newBase: Record<string, string>,
): T[] {
  const left = toMap(local);
  const right = toMap(remote);
  const ids = [...left.keys(), ...[...right.keys()].filter((id) => !left.has(id))];
  const dest: T[] = [];
  for (const id of ids) {
    const a = left.get(id);
    const b = right.get(id);
    let chosen: T;
    if (a && !b) chosen = clone(a);
    else if (!a && b) chosen = clone(b);
    else if (a && b) {
      const ha = hash(a);
      const hb = hash(b);
      if (ha === hb) chosen = clone(compareUpdated(a.updatedAt, b.updatedAt) >= 0 ? a : b);
      else {
        const h0 = lookupBase(base, prefix + (a.id || b.id));
        const aChanged = h0 == null || ha !== h0;
        const bChanged = h0 == null || hb !== h0;
        if (aChanged && !bChanged) chosen = clone(a);
        else if (bChanged && !aChanged) chosen = clone(b);
        else if (a.deleted !== b.deleted) chosen = clone(a.deleted ? b : a);
        else chosen = clone(compareUpdated(a.updatedAt, b.updatedAt) >= 0 ? a : b);
      }
    } else {
      continue;
    }
    if (chosen.deleted && olderThan(chosen.updatedAt, nowIso, SHORTCUT_TOMBSTONE_MS)) continue;
    dest.push(chosen);
    newBase[prefix + chosen.id] = hash(chosen);
  }
  return dest;
}

export function mergeShortcuts(
  local: ShortcutBook | null | undefined,
  remote: ShortcutBook | null | undefined,
  base: Record<string, string> | null | undefined,
  nowIso: string,
): ShortcutsMergeResult {
  const left = local ?? emptyBook();
  const right = remote ?? emptyBook();
  const syncBase = base ?? {};
  const newBase: Record<string, string> = {};
  const folders = mergeList(left.folders, right.folders, syncBase, `${SHORTCUT_BASE_PREFIX}f:`, nowIso, folderContentHash, newBase);
  const items = mergeList(left.items, right.items, syncBase, `${SHORTCUT_BASE_PREFIX}i:`, nowIso, itemContentHash, newBase);
  return { book: { folders, items }, newBase };
}

export function bookSignature(book: ShortcutBook): string {
  const folders = [...book.folders].sort((a, b) => cmpId(a.id, b.id)).map(folderContentHash);
  const items = [...book.items].sort((a, b) => cmpId(a.id, b.id)).map(itemContentHash);
  return `${folders.join("|")}||${items.join("|")}`;
}

function cmpId(a: string, b: string): number {
  const x = a.toLowerCase();
  const y = b.toLowerCase();
  if (x < y) return -1;
  if (x > y) return 1;
  return 0;
}

export function shortcutsChanged(before: ShortcutBook, after: ShortcutBook): boolean {
  return bookSignature(before) !== bookSignature(after);
}

function serializeFolder(folder: ShortcutFolder): Record<string, unknown> {
  return {
    ...(folder.extras ?? {}),
    id: folder.id,
    parentId: folder.parentId,
    name: folder.name,
    order: folder.order,
    deleted: folder.deleted,
    updatedAt: folder.updatedAt,
    updatedBy: folder.updatedBy,
  };
}

function serializeItem(item: ShortcutItem): Record<string, unknown> {
  return {
    ...(item.extras ?? {}),
    id: item.id,
    folderId: item.folderId,
    url: item.url,
    title: item.title,
    iconUrl: item.iconUrl,
    order: item.order,
    deleted: item.deleted,
    updatedAt: item.updatedAt,
    updatedBy: item.updatedBy,
  };
}

export function serializeShortcutsDocument(book: ShortcutBook, updatedAt: string, device = DEVICE_MOBILE): string {
  return stringifyJson({
    schemaVersion: 1,
    updatedAt,
    device,
    folders: book.folders.map(serializeFolder),
    items: book.items.map(serializeItem),
  });
}

export function sameFolder(a: string | null | undefined, b: string | null | undefined): boolean {
  return (a ?? "") === "" && (b ?? "") === "" ? true : sameText(a, b);
}

export function visibleFolders(book: ShortcutBook, parentId = ""): ShortcutFolder[] {
  return book.folders
    .filter((folder) => !folder.deleted && sameFolder(folder.parentId, parentId))
    .sort((a, b) => a.order - b.order || cmpId(a.name, b.name));
}

export function visibleItems(book: ShortcutBook, folderId = ""): ShortcutItem[] {
  return book.items
    .filter((item) => !item.deleted && sameFolder(item.folderId, folderId))
    .sort((a, b) => a.order - b.order || cmpId(a.title, b.title));
}

function nextOrder(values: number[]): number {
  if (values.length === 0) return 10;
  return Math.max(...values) + 10;
}

export function addFolder(book: ShortcutBook, name: string, parentId: string, nowIso: string, device = DEVICE_MOBILE): ShortcutBook {
  const next = clone(book);
  let dest = "";
  if (parentId) {
    const parent = next.folders.find((folder) => !folder.deleted && sameText(folder.id, parentId));
    if (parent) dest = parent.id;
  }
  const folder: ShortcutFolder = {
    id: newHexId("ysf-", 12),
    parentId: dest,
    name: name.trim() || "新しいフォルダ",
    order: nextOrder(visibleFolders(next, dest).map((item) => item.order)),
    deleted: false,
    updatedAt: nowIso,
    updatedBy: device,
  };
  next.folders.push(folder);
  return next;
}

export function ensureDefaultFolder(book: ShortcutBook, nowIso: string, device = DEVICE_MOBILE): { book: ShortcutBook; folderId: string } {
  const existing = visibleFolders(book, "")[0];
  if (existing) return { book, folderId: existing.id };
  const next = addFolder(book, "未分類", "", nowIso, device);
  const created = next.folders[next.folders.length - 1];
  return { book: next, folderId: created.id };
}

export function addShortcutItem(
  book: ShortcutBook,
  input: { folderId?: string; url: string; title?: string; nowIso: string; device?: string },
): { ok: true; book: ShortcutBook; item: ShortcutItem } | { ok: false; error: string } {
  const parsed = parseShortcutLink(input.url);
  if (!parsed) return { ok: false, error: "YouTube のアドレスだけ追加できます" };
  const device = input.device ?? DEVICE_MOBILE;
  let next = clone(book);
  let folderId = input.folderId ?? "";
  if (folderId) {
    const folder = next.folders.find((entry) => !entry.deleted && sameText(entry.id, folderId));
    if (!folder) {
      const ensured = ensureDefaultFolder(next, input.nowIso, device);
      next = ensured.book;
      folderId = ensured.folderId;
    } else {
      folderId = folder.id;
    }
  }
  const duplicate = next.items.find(
    (item) => !item.deleted && sameFolder(item.folderId, folderId) && item.url.toLowerCase() === parsed.url.toLowerCase(),
  );
  if (duplicate) return { ok: true, book: next, item: duplicate };
  const item: ShortcutItem = {
    id: newHexId("ysi-", 12),
    folderId,
    url: parsed.url,
    title: resolveShortcutTitle(parsed.url, input.title, parsed.fallbackTitle),
    iconUrl: parsed.iconUrl ?? iconUrlFor(parsed.url),
    order: nextOrder(visibleItems(next, folderId).map((entry) => entry.order)),
    deleted: false,
    updatedAt: input.nowIso,
    updatedBy: device,
  };
  next.items.push(item);
  return { ok: true, book: next, item };
}

export function deleteShortcutItem(book: ShortcutBook, id: string, nowIso: string, device = DEVICE_MOBILE): ShortcutBook {
  const next = clone(book);
  const item = next.items.find((entry) => sameText(entry.id, id) && !entry.deleted);
  if (!item) return next;
  item.deleted = true;
  item.updatedAt = nowIso;
  item.updatedBy = device;
  return next;
}

export function deleteShortcutFolder(book: ShortcutBook, id: string, nowIso: string, device = DEVICE_MOBILE): ShortcutBook {
  const next = clone(book);
  const kill = (folderId: string) => {
    const folder = next.folders.find((entry) => sameText(entry.id, folderId) && !entry.deleted);
    if (!folder) return;
    folder.deleted = true;
    folder.updatedAt = nowIso;
    folder.updatedBy = device;
    for (const child of next.folders.filter((entry) => !entry.deleted && sameText(entry.parentId, folder.id))) kill(child.id);
    for (const item of next.items) {
      if (!item.deleted && sameText(item.folderId, folder.id)) {
        item.deleted = true;
        item.updatedAt = nowIso;
        item.updatedBy = device;
      }
    }
  };
  kill(id);
  return next;
}
