import {
  fileStem,
  formatDisplayTitle,
  gameKey,
  type FavoriteEntry,
  type GameConsole,
  type GamesState,
  type RomEntry,
} from "../domain/games";

const DB_NAME = "slm-web-games-v1";
const DB_VERSION = 1;

const STORE_ROMS = "roms";
const STORE_BOXARTS = "boxarts";
const STORE_SAVES = "saves";
const STORE_STATES = "states";
const STORE_META = "meta";

export interface StoredRomRecord {
  key: string;
  console: GameConsole;
  fileName: string;
  title: string;
  data: Blob;
  size: number;
  addedAt: number;
  source: "pack" | "manual";
}

export interface StoredBoxartRecord {
  key: string;
  console: GameConsole;
  stem: string;
  fileName: string;
  data: Blob;
}

export interface StoredSaveRecord {
  key: string;
  console: GameConsole;
  stem: string;
  data: Uint8Array;
  updatedAt: number;
}

export interface StoredStateRecord {
  key: string;
  console: GameConsole;
  stem: string;
  slot: number;
  data: Uint8Array;
  updatedAt: number;
}

interface PackMetaRecord {
  romSha256: string;
  boxartSha256: string;
}

type PacksMetaMap = Record<GameConsole, PackMetaRecord>;

const EMPTY_PACKS_META: PacksMetaMap = {
  fc: { romSha256: "", boxartSha256: "" },
  sfc: { romSha256: "", boxartSha256: "" },
  ps: { romSha256: "", boxartSha256: "" },
};

function requestToPromise<T>(req: IDBRequest<T>): Promise<T> {
  return new Promise((resolve, reject) => {
    req.onsuccess = () => resolve(req.result);
    req.onerror = () => reject(req.error ?? new Error("IndexedDB エラー"));
  });
}

function txDone(tx: IDBTransaction): Promise<void> {
  return new Promise((resolve, reject) => {
    tx.oncomplete = () => resolve();
    tx.onerror = () => reject(tx.error ?? new Error("IndexedDB トランザクションエラー"));
    tx.onabort = () => reject(tx.error ?? new Error("IndexedDB トランザクションが中断されました"));
  });
}

export class WebGamesLibraryDb {
  private dbPromise: Promise<IDBDatabase> | null = null;
  private boxartUrlCache = new Map<string, string>();
  private persistRequested = false;

  private open(): Promise<IDBDatabase> {
    if (!this.persistRequested) {
      this.persistRequested = true;
      void navigator.storage?.persist?.().catch(() => undefined);
    }
    if (!this.dbPromise) {
      this.dbPromise = new Promise((resolve, reject) => {
        if (typeof indexedDB === "undefined") {
          reject(new Error("このブラウザでは IndexedDB が利用できません。"));
          return;
        }
        const req = indexedDB.open(DB_NAME, DB_VERSION);
        req.onupgradeneeded = () => {
          const db = req.result;
          if (!db.objectStoreNames.contains(STORE_ROMS)) {
            const store = db.createObjectStore(STORE_ROMS, { keyPath: "key" });
            store.createIndex("by_console", "console", { unique: false });
          }
          if (!db.objectStoreNames.contains(STORE_BOXARTS)) {
            const store = db.createObjectStore(STORE_BOXARTS, { keyPath: "key" });
            store.createIndex("by_console", "console", { unique: false });
          }
          if (!db.objectStoreNames.contains(STORE_SAVES)) {
            db.createObjectStore(STORE_SAVES, { keyPath: "key" });
          }
          if (!db.objectStoreNames.contains(STORE_STATES)) {
            db.createObjectStore(STORE_STATES, { keyPath: "key" });
          }
          if (!db.objectStoreNames.contains(STORE_META)) {
            db.createObjectStore(STORE_META);
          }
        };
        req.onsuccess = () => resolve(req.result);
        req.onerror = () => reject(req.error ?? new Error("IndexedDB を開けませんでした。"));
      });
    }
    return this.dbPromise;
  }

  private async getMeta<T>(key: string, fallback: T): Promise<T> {
    const db = await this.open();
    const tx = db.transaction(STORE_META, "readonly");
    const val = await requestToPromise<T | undefined>(tx.objectStore(STORE_META).get(key));
    return val === undefined ? fallback : val;
  }

  private async setMeta<T>(key: string, value: T): Promise<void> {
    const db = await this.open();
    const tx = db.transaction(STORE_META, "readwrite");
    tx.objectStore(STORE_META).put(value, key);
    await txDone(tx);
  }

  async getPacksMeta(): Promise<PacksMetaMap> {
    const raw = await this.getMeta<Partial<PacksMetaMap>>("packs", EMPTY_PACKS_META);
    return {
      fc: {
        romSha256: raw.fc?.romSha256 ?? "",
        boxartSha256: raw.fc?.boxartSha256 ?? "",
      },
      sfc: {
        romSha256: raw.sfc?.romSha256 ?? "",
        boxartSha256: raw.sfc?.boxartSha256 ?? "",
      },
      ps: {
        romSha256: raw.ps?.romSha256 ?? "",
        boxartSha256: raw.ps?.boxartSha256 ?? "",
      },
    };
  }

  async updatePackMeta(consoleId: GameConsole, patch: Partial<PackMetaRecord>): Promise<void> {
    const current = await this.getPacksMeta();
    current[consoleId] = { ...current[consoleId], ...patch };
    await this.setMeta("packs", current);
  }

  async clearPackMeta(consoleId: GameConsole): Promise<void> {
    await this.updatePackMeta(consoleId, { romSha256: "", boxartSha256: "" });
  }

  async deletePackSourcedAssets(consoleId: GameConsole): Promise<void> {
    const db = await this.open();
    const tx = db.transaction([STORE_ROMS, STORE_BOXARTS], "readwrite");

    const romIndex = tx.objectStore(STORE_ROMS).index("by_console");
    const romRecords = await requestToPromise<StoredRomRecord[]>(romIndex.getAll(consoleId));
    for (const rec of romRecords) {
      if (rec.source === "pack") tx.objectStore(STORE_ROMS).delete(rec.key);
    }

    const artIndex = tx.objectStore(STORE_BOXARTS).index("by_console");
    const artKeys = await requestToPromise<IDBValidKey[]>(artIndex.getAllKeys(consoleId));
    for (const k of artKeys) {
      tx.objectStore(STORE_BOXARTS).delete(k);
      const keyStr = String(k);
      const url = this.boxartUrlCache.get(keyStr);
      if (url) {
        URL.revokeObjectURL(url);
        this.boxartUrlCache.delete(keyStr);
      }
    }

    await txDone(tx);
    await this.clearPackMeta(consoleId);
  }

  async putRomsBatch(
    entries: Array<{ console: GameConsole; fileName: string; data: Blob; source: "pack" | "manual" }>,
  ): Promise<void> {
    if (!entries.length) return;
    const db = await this.open();
    const now = Date.now();
    const CHUNK = 80;
    for (let i = 0; i < entries.length; i += CHUNK) {
      const slice = entries.slice(i, i + CHUNK);
      const tx = db.transaction(STORE_ROMS, "readwrite");
      const store = tx.objectStore(STORE_ROMS);
      for (const item of slice) {
        const record: StoredRomRecord = {
          key: gameKey(item.console, item.fileName),
          console: item.console,
          fileName: item.fileName,
          title: formatDisplayTitle(item.fileName),
          data: item.data,
          size: item.data.size,
          addedAt: now,
          source: item.source,
        };
        store.put(record);
      }
      await txDone(tx);
    }
  }

  async putBoxartsBatch(
    entries: Array<{ console: GameConsole; fileName: string; data: Blob }>,
  ): Promise<void> {
    if (!entries.length) return;
    const db = await this.open();
    const CHUNK = 80;
    for (let i = 0; i < entries.length; i += CHUNK) {
      const slice = entries.slice(i, i + CHUNK);
      const tx = db.transaction(STORE_BOXARTS, "readwrite");
      const store = tx.objectStore(STORE_BOXARTS);
      for (const item of slice) {
        const stem = fileStem(item.fileName);
        const key = `${item.console}/${stem}`;
        const prevUrl = this.boxartUrlCache.get(key);
        if (prevUrl) {
          URL.revokeObjectURL(prevUrl);
          this.boxartUrlCache.delete(key);
        }
        const record: StoredBoxartRecord = {
          key,
          console: item.console,
          stem,
          fileName: item.fileName,
          data: item.data,
        };
        store.put(record);
      }
      await txDone(tx);
    }
  }

  async deleteConsolePack(consoleId: GameConsole): Promise<void> {
    const db = await this.open();
    const tx = db.transaction([STORE_ROMS, STORE_BOXARTS], "readwrite");

    const romIndex = tx.objectStore(STORE_ROMS).index("by_console");
    const romKeys = await requestToPromise<IDBValidKey[]>(romIndex.getAllKeys(consoleId));
    for (const k of romKeys) tx.objectStore(STORE_ROMS).delete(k);

    const artIndex = tx.objectStore(STORE_BOXARTS).index("by_console");
    const artKeys = await requestToPromise<IDBValidKey[]>(artIndex.getAllKeys(consoleId));
    for (const k of artKeys) {
      tx.objectStore(STORE_BOXARTS).delete(k);
      const keyStr = String(k);
      const url = this.boxartUrlCache.get(keyStr);
      if (url) {
        URL.revokeObjectURL(url);
        this.boxartUrlCache.delete(keyStr);
      }
    }

    await txDone(tx);
    await this.updatePackMeta(consoleId, { romSha256: "", boxartSha256: "" });
  }

  async getRomBlob(consoleId: GameConsole, fileName: string): Promise<Blob | null> {
    const db = await this.open();
    const tx = db.transaction(STORE_ROMS, "readonly");
    const rec = await requestToPromise<StoredRomRecord | undefined>(
      tx.objectStore(STORE_ROMS).get(gameKey(consoleId, fileName)),
    );
    return rec?.data ?? null;
  }

  private saveKey(consoleId: GameConsole, fileName: string): string {
    return `${consoleId}/${fileStem(fileName)}`;
  }

  async getSram(consoleId: GameConsole, fileName: string): Promise<Uint8Array | null> {
    const db = await this.open();
    const tx = db.transaction(STORE_SAVES, "readonly");
    const rec = await requestToPromise<StoredSaveRecord | undefined>(
      tx.objectStore(STORE_SAVES).get(this.saveKey(consoleId, fileName)),
    );
    if (!rec?.data) return null;
    return rec.data instanceof Uint8Array ? rec.data : new Uint8Array(rec.data);
  }

  async saveSram(consoleId: GameConsole, fileName: string, data: Uint8Array): Promise<void> {
    if (!data || data.byteLength === 0) return;
    const db = await this.open();
    const tx = db.transaction(STORE_SAVES, "readwrite");
    const record: StoredSaveRecord = {
      key: this.saveKey(consoleId, fileName),
      console: consoleId,
      stem: fileStem(fileName),
      data: new Uint8Array(data),
      updatedAt: Date.now(),
    };
    tx.objectStore(STORE_SAVES).put(record);
    await txDone(tx);
  }

  private stateKey(consoleId: GameConsole, fileName: string, slot: number): string {
    return `${consoleId}/${fileStem(fileName)}:slot${slot}`;
  }

  async getSaveState(consoleId: GameConsole, fileName: string, slot = 0): Promise<Uint8Array | null> {
    const db = await this.open();
    const tx = db.transaction(STORE_STATES, "readonly");
    const rec = await requestToPromise<StoredStateRecord | undefined>(
      tx.objectStore(STORE_STATES).get(this.stateKey(consoleId, fileName, slot)),
    );
    if (!rec?.data) return null;
    return rec.data instanceof Uint8Array ? rec.data : new Uint8Array(rec.data);
  }

  async saveSaveState(consoleId: GameConsole, fileName: string, data: Uint8Array, slot = 0): Promise<void> {
    if (!data || data.byteLength === 0) return;
    const db = await this.open();
    const tx = db.transaction(STORE_STATES, "readwrite");
    const record: StoredStateRecord = {
      key: this.stateKey(consoleId, fileName, slot),
      console: consoleId,
      stem: fileStem(fileName),
      slot,
      data: new Uint8Array(data),
      updatedAt: Date.now(),
    };
    tx.objectStore(STORE_STATES).put(record);
    await txDone(tx);
  }

  async getFavoriteEntries(): Promise<Record<string, FavoriteEntry>> {
    return this.getMeta<Record<string, FavoriteEntry>>("favorites", {});
  }

  async applySyncedFavoriteEntries(entries: Record<string, FavoriteEntry>): Promise<void> {
    await this.setMeta("favorites", entries);
  }

  async toggleFavorite(consoleId: GameConsole, fileName: string, nowIso: string): Promise<boolean> {
    const entries = { ...(await this.getFavoriteEntries()) };
    const key = gameKey(consoleId, fileName);
    const nextFav = !(entries[key]?.favorite ?? false);
    entries[key] = { favorite: nextFav, updatedAt: nowIso };
    await this.setMeta("favorites", entries);
    return nextFav;
  }

  async getRecentMap(): Promise<Record<string, number>> {
    return this.getMeta<Record<string, number>>("recent", {});
  }

  async markPlayed(consoleId: GameConsole, fileName: string, timestampMs = Date.now()): Promise<void> {
    const map = { ...(await this.getRecentMap()) };
    map[gameKey(consoleId, fileName)] = timestampMs;
    const trimmed = Object.entries(map)
      .sort((a, b) => b[1] - a[1])
      .slice(0, 60);
    await this.setMeta("recent", Object.fromEntries(trimmed));
  }

  async buildGamesState(): Promise<GamesState> {
    const db = await this.open();
    const tx = db.transaction([STORE_ROMS, STORE_BOXARTS, STORE_SAVES, STORE_META], "readonly");

    const [romRecords, boxartRecords, saveKeys, packsMetaRaw, favoritesRaw, recentRaw] = await Promise.all([
      requestToPromise<StoredRomRecord[]>(tx.objectStore(STORE_ROMS).getAll()),
      requestToPromise<StoredBoxartRecord[]>(tx.objectStore(STORE_BOXARTS).getAll()),
      requestToPromise<IDBValidKey[]>(tx.objectStore(STORE_SAVES).getAllKeys()),
      requestToPromise<Partial<PacksMetaMap> | undefined>(tx.objectStore(STORE_META).get("packs")),
      requestToPromise<Record<string, FavoriteEntry> | undefined>(tx.objectStore(STORE_META).get("favorites")),
      requestToPromise<Record<string, number> | undefined>(tx.objectStore(STORE_META).get("recent")),
    ]);

    const saveKeySet = new Set(saveKeys.map((k) => String(k)));
    const favorites = favoritesRaw ?? {};
    const recent = recentRaw ?? {};
    const packsMeta: PacksMetaMap = {
      fc: {
        romSha256: packsMetaRaw?.fc?.romSha256 ?? "",
        boxartSha256: packsMetaRaw?.fc?.boxartSha256 ?? "",
      },
      sfc: {
        romSha256: packsMetaRaw?.sfc?.romSha256 ?? "",
        boxartSha256: packsMetaRaw?.sfc?.boxartSha256 ?? "",
      },
      ps: {
        romSha256: packsMetaRaw?.ps?.romSha256 ?? "",
        boxartSha256: packsMetaRaw?.ps?.boxartSha256 ?? "",
      },
    };

    const boxartMap = new Map<string, StoredBoxartRecord>();
    let fcBoxartCount = 0;
    let sfcBoxartCount = 0;
    let psBoxartCount = 0;
    for (const art of boxartRecords) {
      boxartMap.set(art.key, art);
      if (art.console === "fc") fcBoxartCount += 1;
      else if (art.console === "sfc") sfcBoxartCount += 1;
      else if (art.console === "ps") psBoxartCount += 1;
    }

    let fcRomCount = 0;
    let sfcRomCount = 0;
    let psRomCount = 0;
    const roms: RomEntry[] = [];

    for (const rec of romRecords) {
      if (rec.console === "fc") fcRomCount += 1;
      else if (rec.console === "sfc") sfcRomCount += 1;
      else if (rec.console === "ps") psRomCount += 1;

      const stem = fileStem(rec.fileName);
      const artKey = `${rec.console}/${stem}`;
      let boxartUrl = "";
      const art = boxartMap.get(artKey);
      if (art) {
        const cached = this.boxartUrlCache.get(artKey);
        if (cached) {
          boxartUrl = cached;
        } else {
          const created = URL.createObjectURL(art.data);
          this.boxartUrlCache.set(artKey, created);
          boxartUrl = created;
        }
      }

      const key = gameKey(rec.console, rec.fileName);
      roms.push({
        console: rec.console,
        fileName: rec.fileName,
        title: rec.title || formatDisplayTitle(rec.fileName),
        boxartUrl,
        isFavorite: Boolean(favorites[key]?.favorite),
        lastPlayedAt: recent[key] ?? 0,
        hasSave: saveKeySet.has(artKey),
      });
    }

    roms.sort((a, b) => a.title.localeCompare(b.title, "ja"));

    return {
      packs: {
        fc: {
          installed: fcRomCount > 0 && Boolean(packsMeta.fc.romSha256) && Boolean(packsMeta.fc.boxartSha256),
          romCount: fcRomCount,
          boxartCount: fcBoxartCount,
          sha256: packsMeta.fc.romSha256,
        },
        sfc: {
          installed: sfcRomCount > 0 && Boolean(packsMeta.sfc.romSha256) && Boolean(packsMeta.sfc.boxartSha256),
          romCount: sfcRomCount,
          boxartCount: sfcBoxartCount,
          sha256: packsMeta.sfc.romSha256,
        },
        ps: {
          installed: psRomCount > 0,
          romCount: psRomCount,
          boxartCount: psBoxartCount,
          sha256: packsMeta.ps.romSha256,
        },
      },
      roms,
    };
  }
}
