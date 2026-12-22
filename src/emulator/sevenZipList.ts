export interface SevenZipListEntry {
  path: string;
  size: number;
}

export interface SevenZipStoreSlot {
  path: string;
  offset: number;
  size: number;
}

export interface SevenZipStoreLayout {
  totalSize: number;
  slots: SevenZipStoreSlot[];
  byPath: Map<string, SevenZipStoreSlot>;
}

function normalizeArchivePath(path: string): string {
  return path.replace(/\\/g, "/").replace(/^\/+/, "");
}

function isDirectoryEntry(folder: string | undefined, attributes: string | undefined): boolean {
  if (folder === "+") return true;
  if (!attributes) return false;
  return /(^|\s)D/i.test(attributes);
}

export function parseSevenZipSltList(text: string): SevenZipListEntry[] {
  const lines = text.split(/\r?\n/);
  let inFiles = false;
  const entries: SevenZipListEntry[] = [];
  let path = "";
  let size = 0;
  let folder: string | undefined;
  let attributes: string | undefined;

  const flush = () => {
    if (!path) return;
    const normalized = normalizeArchivePath(path);
    if (normalized && !isDirectoryEntry(folder, attributes) && !normalized.endsWith("/")) {
      entries.push({ path: normalized, size });
    }
    path = "";
    size = 0;
    folder = undefined;
    attributes = undefined;
  };

  for (const raw of lines) {
    const line = raw.replace(/\s+$/, "");
    if (line.startsWith("----------")) {
      inFiles = true;
      continue;
    }
    if (!inFiles) continue;
    if (!line.trim()) {
      flush();
      continue;
    }
    const sep = line.indexOf(" = ");
    if (sep < 0) continue;
    const key = line.slice(0, sep);
    const value = line.slice(sep + 3);
    if (key === "Path") path = value;
    else if (key === "Size") size = Number(value) || 0;
    else if (key === "Folder") folder = value.trim();
    else if (key === "Attributes") attributes = value;
  }
  flush();
  return entries;
}

export function buildSevenZipStoreLayout(entries: SevenZipListEntry[]): SevenZipStoreLayout {
  const slots: SevenZipStoreSlot[] = [];
  const byPath = new Map<string, SevenZipStoreSlot>();
  let offset = 0;
  for (const entry of entries) {
    if (entry.path.includes("..")) {
      throw new Error(`不正なアーカイブエントリ名です: ${entry.path}`);
    }
    const slot = { path: entry.path, offset, size: Math.max(0, entry.size) };
    slots.push(slot);
    byPath.set(entry.path, slot);
    offset += slot.size;
  }
  return { totalSize: offset, slots, byPath };
}
