import { compareUtc } from "./time";

export type GameConsole = "fc" | "sfc" | "ps";

export const FC_ROM_EXTENSIONS = new Set(["nes", "fds", "unf", "unif"]);
export const SFC_ROM_EXTENSIONS = new Set(["sfc", "smc", "fig", "swc", "bs"]);
export const PS_ROM_EXTENSIONS = new Set(["cue", "chd", "iso", "m3u"]);
export const BOXART_EXTENSIONS = new Set(["jpg", "jpeg", "png", "webp"]);

export interface RomPackEntry {
  fileName: string;
  fileId: string;
  sha256: string;
  size: number;
  count: number;
  console: GameConsole;
}

export interface RomPackCatalog {
  fcRom: RomPackEntry;
  fcBoxart: RomPackEntry;
  sfcRom: RomPackEntry;
  sfcBoxart: RomPackEntry;
}

export interface FavoriteEntry {
  favorite: boolean;
  updatedAt: string;
}

export interface FavoritesMergeResult {
  merged: Record<string, FavoriteEntry>;
  uploadJson: string | null;
  localChanged: boolean;
}

export interface PackStatus {
  installed: boolean;
  romCount: number;
  boxartCount: number;
  sha256: string;
}

export interface RomEntry {
  console: GameConsole;
  fileName: string;
  title: string;
  boxartUrl: string;
  isFavorite: boolean;
  lastPlayedAt: number;
  hasSave: boolean;
  onDevice?: boolean;
  fromNas?: boolean;
  nasGameId?: string;
  sizeBytes?: number;
}

export interface GamesState {
  packs: {
    fc: PackStatus;
    sfc: PackStatus;
    ps: PackStatus;
  };
  roms: RomEntry[];
}

export interface EmulatorProgress {
  console: GameConsole;
  phase: string;
  message: string;
  percent: number;
  indeterminate: boolean;
  active: boolean;
  error?: string;
}

const EMPTY_PACK: PackStatus = {
  installed: false,
  romCount: 0,
  boxartCount: 0,
  sha256: "",
};

export function emptyGamesState(): GamesState {
  return {
    packs: {
      fc: { ...EMPTY_PACK },
      sfc: { ...EMPTY_PACK },
      ps: { ...EMPTY_PACK },
    },
    roms: [],
  };
}

function asPackStatus(raw: unknown): PackStatus {
  if (!raw || typeof raw !== "object") return { ...EMPTY_PACK };
  const obj = raw as Record<string, unknown>;
  return {
    installed: Boolean(obj.installed),
    romCount: typeof obj.romCount === "number" && Number.isFinite(obj.romCount) ? obj.romCount : 0,
    boxartCount: typeof obj.boxartCount === "number" && Number.isFinite(obj.boxartCount) ? obj.boxartCount : 0,
    sha256: typeof obj.sha256 === "string" ? obj.sha256 : "",
  };
}

function asRomEntry(raw: unknown): RomEntry | null {
  if (!raw || typeof raw !== "object") return null;
  const obj = raw as Record<string, unknown>;
  const consoleId = obj.console === "fc" || obj.console === "sfc" || obj.console === "ps" ? obj.console : null;
  const fileName = typeof obj.fileName === "string" ? obj.fileName : "";
  if (!consoleId || !fileName) return null;
  return {
    console: consoleId,
    fileName,
    title: typeof obj.title === "string" && obj.title ? obj.title : fileName,
    boxartUrl: typeof obj.boxartUrl === "string" ? obj.boxartUrl : "",
    isFavorite: Boolean(obj.isFavorite),
    lastPlayedAt: typeof obj.lastPlayedAt === "number" && Number.isFinite(obj.lastPlayedAt) ? obj.lastPlayedAt : 0,
    hasSave: Boolean(obj.hasSave),
    onDevice: typeof obj.onDevice === "boolean" ? obj.onDevice : true,
    fromNas: Boolean(obj.fromNas),
    nasGameId: typeof obj.nasGameId === "string" && obj.nasGameId ? obj.nasGameId : undefined,
    sizeBytes: typeof obj.sizeBytes === "number" && Number.isFinite(obj.sizeBytes) ? obj.sizeBytes : undefined,
  };
}

export function parseGamesState(json: string): GamesState | null {
  try {
    const parsed = JSON.parse(json) as unknown;
    if (!parsed || typeof parsed !== "object") return null;
    const obj = parsed as Record<string, unknown>;
    const packsRaw = (obj.packs && typeof obj.packs === "object" ? obj.packs : {}) as Record<string, unknown>;
    const romsRaw = Array.isArray(obj.roms) ? obj.roms : [];
    const roms = romsRaw.map(asRomEntry).filter((r): r is RomEntry => r !== null);
    return {
      packs: {
        fc: asPackStatus(packsRaw.fc),
        sfc: asPackStatus(packsRaw.sfc),
        ps: asPackStatus(packsRaw.ps),
      },
      roms,
    };
  } catch {
    return null;
  }
}

export function normalizeJapaneseSearch(text: string): string {
  if (!text) return "";
  const nfkc = text.normalize("NFKC");
  let out = "";
  let prevSpace = false;
  for (const ch of nfkc) {
    const code = ch.charCodeAt(0);
    if (code >= 0x30a1 && code <= 0x30f6) {
      out += String.fromCharCode(code - 0x60);
      prevSpace = false;
    } else if (code === 0x30f4) {
      out += "\u3094";
      prevSpace = false;
    } else if (/\s/.test(ch)) {
      if (!prevSpace && out.length > 0) {
        out += " ";
        prevSpace = true;
      }
    } else {
      out += ch.toLowerCase();
      prevSpace = false;
    }
  }
  return out.trim();
}

export function filterRoms(
  roms: RomEntry[],
  opts: { consoleFilter: "all" | GameConsole; query: string; favoritesOnly: boolean },
): RomEntry[] {
  const terms = normalizeJapaneseSearch(opts.query).split(" ").filter(Boolean);
  return roms.filter((rom) => {
    if (opts.consoleFilter !== "all" && rom.console !== opts.consoleFilter) return false;
    if (opts.favoritesOnly && !rom.isFavorite) return false;
    if (terms.length > 0) {
      const normTitle = normalizeJapaneseSearch(rom.title);
      const normFile = normalizeJapaneseSearch(rom.fileName);
      for (const term of terms) {
        if (!normTitle.includes(term) && !normFile.includes(term)) return false;
      }
    }
    return true;
  });
}

export function recentRoms(roms: RomEntry[], limit = 12): RomEntry[] {
  return roms
    .filter((r) => r.lastPlayedAt > 0)
    .sort((a, b) => b.lastPlayedAt - a.lastPlayedAt)
    .slice(0, limit);
}

const TAG_BRACKET_RE = /\s*[([][^)\]]*[)\]]/g;
const MULTI_SPACE_RE = /\s{2,}/g;

export function baseFileName(path: string): string {
  const normalized = path.replace(/\\/g, "/");
  const idx = normalized.lastIndexOf("/");
  return idx >= 0 ? normalized.slice(idx + 1) : normalized;
}

export function fileExtension(fileName: string): string {
  const base = baseFileName(fileName);
  const dot = base.lastIndexOf(".");
  if (dot <= 0 || dot === base.length - 1) return "";
  return base.slice(dot + 1).toLowerCase();
}

export function fileStem(fileName: string): string {
  const base = baseFileName(fileName);
  const dot = base.lastIndexOf(".");
  return dot > 0 ? base.slice(0, dot) : base;
}

export function detectConsoleFromFileName(fileName: string): GameConsole | null {
  const ext = fileExtension(fileName);
  if (FC_ROM_EXTENSIONS.has(ext)) return "fc";
  if (SFC_ROM_EXTENSIONS.has(ext)) return "sfc";
  return null;
}

export function isBoxartFileName(fileName: string): boolean {
  const base = baseFileName(fileName);
  if (!base || base.startsWith(".")) return false;
  return BOXART_EXTENSIONS.has(fileExtension(base));
}

export function formatDisplayTitle(fileName: string): string {
  const stem = fileStem(fileName).trim();
  if (!stem) return "";
  const cleaned = stem.replace(TAG_BRACKET_RE, " ");
  const collapsed = cleaned.replace(MULTI_SPACE_RE, " ").trim();
  return collapsed || stem;
}

export function gameKey(consoleId: GameConsole, fileName: string): string {
  return `${consoleId}/${fileName}`;
}

export const FALLBACK_ROM_PACK_CATALOG: RomPackCatalog = {
  fcRom: {
    fileName: "fc-roms-pack.7z",
    fileId: "1ichow5uBUJvlpH_0nUuf5Q_S2yiGrNj8",
    sha256: "bb8627437ad4d8f9a675d4642dde7c75ff6a26c85c648ef076b199ebf95eedd5",
    size: 93054123,
    count: 1059,
    console: "fc",
  },
  fcBoxart: {
    fileName: "fc-boxarts-pack.zip",
    fileId: "1Z0rF1XY30FCvuu5zVehiIuvM9dJy0YuB",
    sha256: "cb859c96068efbd1d534afb58494815dda24250b534fcafa61b18c5b5d0b3090",
    size: 9932474,
    count: 1009,
    console: "fc",
  },
  sfcRom: {
    fileName: "sfc-roms-pack.7z",
    fileId: "1qYKBXAWjtA5xTOAkVOU7_WrbpIxLPUi2",
    sha256: "15342991ea4bf64490768bbcc35b353e9b23aa35fa09b7105d5cb9463c41c333",
    size: 1153020982,
    count: 1448,
    console: "sfc",
  },
  sfcBoxart: {
    fileName: "sfc-boxarts-pack.zip",
    fileId: "1a-NC3_q3R_Pungv7QDmaBPTDzH2zFBPm",
    sha256: "0bf37997cde941ae6798ecd0a99455c80576da05a630b2ec72400abfc982b709",
    size: 10285252,
    count: 1436,
    console: "sfc",
  },
};

function parsePackEntry(raw: unknown, fallback: RomPackEntry): RomPackEntry {
  if (!raw || typeof raw !== "object") return { ...fallback };
  const obj = raw as Record<string, unknown>;
  const fileName = typeof obj.fileName === "string" && obj.fileName.trim() ? obj.fileName.trim() : fallback.fileName;
  const fileId = typeof obj.fileId === "string" && obj.fileId.trim() ? obj.fileId.trim() : fallback.fileId;
  const sha256 = typeof obj.sha256 === "string" && obj.sha256.trim() ? obj.sha256.trim().toLowerCase() : fallback.sha256;
  const size = typeof obj.size === "number" && Number.isFinite(obj.size) && obj.size > 0 ? obj.size : fallback.size;
  const count = typeof obj.count === "number" && Number.isFinite(obj.count) && obj.count >= 0 ? obj.count : fallback.count;
  const consoleId: GameConsole = obj.console === "fc" || obj.console === "sfc" ? obj.console : fallback.console;
  return { fileName, fileId, sha256, size, count, console: consoleId };
}

export function parseLatestRomPackJson(json: string): RomPackCatalog {
  try {
    const root = JSON.parse(json) as Record<string, unknown>;
    if (!root || typeof root !== "object") return { ...FALLBACK_ROM_PACK_CATALOG };
    return {
      fcRom: parsePackEntry(root.romPack, FALLBACK_ROM_PACK_CATALOG.fcRom),
      fcBoxart: parsePackEntry(root.boxartPack, FALLBACK_ROM_PACK_CATALOG.fcBoxart),
      sfcRom: parsePackEntry(root.sfcRomPack, FALLBACK_ROM_PACK_CATALOG.sfcRom),
      sfcBoxart: parsePackEntry(root.sfcBoxartPack, FALLBACK_ROM_PACK_CATALOG.sfcBoxart),
    };
  } catch {
    return { ...FALLBACK_ROM_PACK_CATALOG };
  }
}

export function parseEmulatorFavorites(json: string | null | undefined): Record<string, FavoriteEntry> {
  if (!json || !json.trim()) return {};
  try {
    const root = JSON.parse(json) as Record<string, unknown>;
    if (!root || typeof root !== "object") return {};
    const entriesRaw = root.entries;
    if (!entriesRaw || typeof entriesRaw !== "object" || Array.isArray(entriesRaw)) return {};
    const out: Record<string, FavoriteEntry> = {};
    for (const [rawKey, rawVal] of Object.entries(entriesRaw as Record<string, unknown>)) {
      const key = rawKey.trim();
      if (!key || !rawVal || typeof rawVal !== "object") continue;
      const obj = rawVal as Record<string, unknown>;
      out[key] = {
        favorite: Boolean(obj.favorite),
        updatedAt: typeof obj.updatedAt === "string" ? obj.updatedAt : "",
      };
    }
    return out;
  } catch {
    return {};
  }
}

export function mergeEmulatorFavorites(
  localEntries: Record<string, FavoriteEntry>,
  remoteFileJson: string | null,
  stampIso: string,
): FavoritesMergeResult {
  const remoteEntries = parseEmulatorFavorites(remoteFileJson);
  const allKeys = Array.from(new Set([...Object.keys(remoteEntries), ...Object.keys(localEntries)])).sort();

  const merged: Record<string, FavoriteEntry> = {};
  let shouldUpload = false;
  let localChanged = false;

  for (const key of allKeys) {
    const local = localEntries[key];
    const remote = remoteEntries[key];
    if (local && !remote) {
      merged[key] = local;
      shouldUpload = true;
    } else if (!local && remote) {
      merged[key] = remote;
      localChanged = true;
    } else if (local && remote) {
      const cmp = compareUtc(local.updatedAt, remote.updatedAt);
      if (cmp > 0) {
        merged[key] = local;
        shouldUpload = true;
      } else if (cmp < 0) {
        merged[key] = remote;
        localChanged = true;
      } else if (local.favorite === remote.favorite) {
        merged[key] = local;
      } else if (local.favorite && !remote.favorite) {
        merged[key] = local;
        shouldUpload = true;
      } else {
        merged[key] = remote;
        localChanged = true;
      }
    }
  }

  const uploadJson = shouldUpload
    ? JSON.stringify(
        {
          version: 1,
          updatedAt: stampIso,
          entries: merged,
        },
        null,
        2,
      )
    : null;

  return { merged, uploadJson, localChanged };
}
