import { describe, expect, it } from "vitest";
import { DRIVE_FILE_SCOPE, DRIVE_READONLY_SCOPE, DRIVE_WEB_SCOPES } from "../src/domain/constants";
import {
  detectConsoleFromFileName,
  FALLBACK_ROM_PACK_CATALOG,
  filterRoms,
  formatDisplayTitle,
  isBoxartFileName,
  mergeEmulatorFavorites,
  normalizeJapaneseSearch,
  parseEmulatorFavorites,
  parseGamesState,
  parseLatestRomPackJson,
  recentRoms,
  type RomEntry,
} from "../src/domain/games";

const SAMPLE_ROMS: RomEntry[] = [
  {
    console: "fc",
    fileName: "Super Mario Bros. (J) [!].nes",
    title: "Super Mario Bros.",
    boxartUrl: "https://appassets.androidplatform.net/boxarts/fc/Super%20Mario%20Bros.%20(J)%20%5B!%5D.jpg",
    isFavorite: true,
    lastPlayedAt: 2000,
    hasSave: false,
  },
  {
    console: "sfc",
    fileName: "クロノ・トリガー (J).sfc",
    title: "クロノ・トリガー",
    boxartUrl: "",
    isFavorite: false,
    lastPlayedAt: 5000,
    hasSave: true,
  },
  {
    console: "sfc",
    fileName: "ドラゴンクエストVI 幻の大地 (J).sfc",
    title: "ドラゴンクエストVI 幻の大地",
    boxartUrl: "",
    isFavorite: true,
    lastPlayedAt: 0,
    hasSave: true,
  },
];

describe("games domain", () => {
  it("normalizes Japanese katakana, fullwidth, and spaces for search", () => {
    expect(normalizeJapaneseSearch("ドラゴンクエストＶＩ　幻の大地")).toBe("どらごんくえすとvi 幻の大地");
    expect(normalizeJapaneseSearch("スーパーマリオ")).toBe("すーぱーまりお");
  });

  it("filters by console, favorites, and Japanese query", () => {
    expect(filterRoms(SAMPLE_ROMS, { consoleFilter: "fc", query: "", favoritesOnly: false })).toHaveLength(1);
    expect(filterRoms(SAMPLE_ROMS, { consoleFilter: "all", query: "", favoritesOnly: true })).toHaveLength(2);
    expect(filterRoms(SAMPLE_ROMS, { consoleFilter: "all", query: "くろの", favoritesOnly: false })).toHaveLength(1);
    expect(filterRoms(SAMPLE_ROMS, { consoleFilter: "sfc", query: "どらごん 幻", favoritesOnly: true })).toHaveLength(1);
  });

  it("returns recent roms sorted by lastPlayedAt descending", () => {
    const recents = recentRoms(SAMPLE_ROMS);
    expect(recents.map((r) => r.fileName)).toEqual([
      "クロノ・トリガー (J).sfc",
      "Super Mario Bros. (J) [!].nes",
    ]);
  });

  it("parses valid and invalid games state JSON safely", () => {
    expect(parseGamesState("{invalid")).toBeNull();
    const parsed = parseGamesState(
      JSON.stringify({
        packs: {
          fc: { installed: true, romCount: 10, boxartCount: 8, sha256: "abc" },
          sfc: { installed: false, romCount: 0, boxartCount: 0, sha256: "" },
        },
        roms: SAMPLE_ROMS,
      }),
    );
    expect(parsed).not.toBeNull();
    expect(parsed?.packs.fc.installed).toBe(true);
    expect(parsed?.packs.fc.romCount).toBe(10);
    expect(parsed?.roms).toHaveLength(3);
  });

  it("formats ROM display titles and detects consoles from extensions", () => {
    expect(formatDisplayTitle("Super Mario Bros. (J) [!].nes")).toBe("Super Mario Bros.");
    expect(formatDisplayTitle("クロノ・トリガー (Japan).sfc")).toBe("クロノ・トリガー");
    expect(detectConsoleFromFileName("mario.nes")).toBe("fc");
    expect(detectConsoleFromFileName("zelda.fds")).toBe("fc");
    expect(detectConsoleFromFileName("chrono.sfc")).toBe("sfc");
    expect(detectConsoleFromFileName("dq6.smc")).toBe("sfc");
    expect(detectConsoleFromFileName("readme.txt")).toBeNull();
    expect(isBoxartFileName("boxart.jpg")).toBe(true);
    expect(isBoxartFileName("boxart.png")).toBe(true);
    expect(isBoxartFileName(".hidden.jpg")).toBe(false);
  });

  it("parses latest.json rom pack catalog with fallback", () => {
    expect(parseLatestRomPackJson("{invalid")).toEqual(FALLBACK_ROM_PACK_CATALOG);
    const custom = parseLatestRomPackJson(
      JSON.stringify({
        romPack: {
          fileName: "fc-custom.7z",
          fileId: "id-fc",
          sha256: "ABC123",
          size: 12345,
          count: 42,
          console: "fc",
        },
        sfcBoxartPack: {
          fileName: "sfc-art.zip",
          fileId: "id-sfc-art",
          sha256: "DEF456",
          size: 67890,
          count: 100,
          console: "sfc",
        },
      }),
    );
    expect(custom.fcRom.fileId).toBe("id-fc");
    expect(custom.fcRom.sha256).toBe("abc123");
    expect(custom.sfcBoxart.fileId).toBe("id-sfc-art");
    expect(custom.sfcRom.fileId).toBe(FALLBACK_ROM_PACK_CATALOG.sfcRom.fileId);
  });

  it("merges emulator favorites with LWW semantics compatible with PC and Android", () => {
    const local = {
      "fc/Mario.nes": { favorite: true, updatedAt: "2026-12-22T10:00:00.0000000Z" },
      "sfc/Chrono.sfc": { favorite: false, updatedAt: "2026-12-22T09:00:00.0000000Z" },
      "fc/Tie.nes": { favorite: true, updatedAt: "2026-12-22T08:00:00.0000000Z" },
    };
    const remoteJson = JSON.stringify({
      version: 1,
      updatedAt: "2026-12-22T09:30:00.0000000Z",
      entries: {
        "fc/Mario.nes": { favorite: false, updatedAt: "2026-12-22T09:30:00.0000000Z" },
        "sfc/Chrono.sfc": { favorite: true, updatedAt: "2026-12-22T09:30:00.0000000Z" },
        "fc/Tie.nes": { favorite: false, updatedAt: "2026-12-22T08:00:00.0000000Z" },
        "sfc/RemoteOnly.sfc": { favorite: true, updatedAt: "2026-12-22T07:00:00.0000000Z" },
      },
    });
    const res = mergeEmulatorFavorites(local, remoteJson, "2026-12-22T11:00:00.0000000Z");
    expect(res.localChanged).toBe(true);
    expect(res.uploadJson).not.toBeNull();
    expect(res.merged["fc/Mario.nes"].favorite).toBe(true);
    expect(res.merged["sfc/Chrono.sfc"].favorite).toBe(true);
    expect(res.merged["fc/Tie.nes"].favorite).toBe(true);
    expect(res.merged["sfc/RemoteOnly.sfc"].favorite).toBe(true);

    const parsedUpload = JSON.parse(res.uploadJson!) as { version: number; entries: Record<string, unknown> };
    expect(parsedUpload.version).toBe(1);
    expect(parseEmulatorFavorites(res.uploadJson)["fc/Mario.nes"].favorite).toBe(true);
  });

  it("includes both drive.file and drive.readonly in web OAuth scopes", () => {
    expect(DRIVE_WEB_SCOPES).toContain(DRIVE_FILE_SCOPE);
    expect(DRIVE_WEB_SCOPES).toContain(DRIVE_READONLY_SCOPE);
  });

  it("parses NAS PS metadata on RomEntry", () => {
    const state = parseGamesState(
      JSON.stringify({
        packs: {},
        roms: [
          {
            console: "ps",
            fileName: "Xenogears (J) [SLPS-01160].nas",
            title: "Xenogears",
            onDevice: false,
            fromNas: true,
            nasGameId: "Xenogears (J) [SLPS-01160]",
            sizeBytes: 820000000,
          },
          {
            console: "ps",
            fileName: "Arc the Lad (J) [SCPS-10008].cue",
            title: "Arc the Lad",
            onDevice: true,
            fromNas: true,
            nasGameId: "Arc the Lad (J) [SCPS-10008]",
            sizeBytes: 350000000,
          },
        ],
      }),
    );
    expect(state).not.toBeNull();
    expect(state!.roms).toHaveLength(2);
    expect(state!.roms[0].onDevice).toBe(false);
    expect(state!.roms[0].fromNas).toBe(true);
    expect(state!.roms[0].nasGameId).toBe("Xenogears (J) [SLPS-01160]");
    expect(state!.roms[0].sizeBytes).toBe(820000000);
    expect(state!.roms[1].onDevice).toBe(true);
  });

  it("searches PS games with hiragana, katakana, and ASCII queries", () => {
    const psRoms: RomEntry[] = [
      {
        console: "ps",
        fileName: "ゼノギアス.nas",
        title: "ゼノギアス",
        boxartUrl: "https://appassets.androidplatform.net/boxarts/ps/%E3%82%BC%E3%83%8E%E3%82%AE%E3%82%A2%E3%82%B9.png",
        isFavorite: false,
        lastPlayedAt: 0,
        hasSave: false,
        onDevice: false,
        fromNas: true,
        nasGameId: "ゼノギアス",
      },
      {
        console: "ps",
        fileName: "バイオハザード2 クレア編.m3u",
        title: "バイオハザード2 クレア編",
        boxartUrl: "",
        isFavorite: false,
        lastPlayedAt: 1000,
        hasSave: false,
        onDevice: true,
      },
      {
        console: "ps",
        fileName: "YAKATA.nas",
        title: "YAKATA",
        boxartUrl: "",
        isFavorite: false,
        lastPlayedAt: 0,
        hasSave: false,
        onDevice: false,
      },
    ];
    expect(filterRoms(psRoms, { consoleFilter: "ps", query: "ぜのぎあす", favoritesOnly: false })).toHaveLength(1);
    expect(filterRoms(psRoms, { consoleFilter: "ps", query: "ゼノ", favoritesOnly: false })).toHaveLength(1);
    expect(filterRoms(psRoms, { consoleFilter: "ps", query: "ばいお くれあ", favoritesOnly: false })).toHaveLength(1);
    expect(filterRoms(psRoms, { consoleFilter: "ps", query: "yakata", favoritesOnly: false })).toHaveLength(1);
  });
});
