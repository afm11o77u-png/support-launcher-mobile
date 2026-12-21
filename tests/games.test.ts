import { describe, expect, it } from "vitest";
import {
  filterRoms,
  normalizeJapaneseSearch,
  parseGamesState,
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
});
