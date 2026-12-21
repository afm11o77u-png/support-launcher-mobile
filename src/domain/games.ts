export type GameConsole = "fc" | "sfc";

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
}

export interface GamesState {
  packs: {
    fc: PackStatus;
    sfc: PackStatus;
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
  const consoleId = obj.console === "fc" || obj.console === "sfc" ? obj.console : null;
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
