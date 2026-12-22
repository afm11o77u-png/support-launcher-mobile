import { afterEach, describe, expect, it, vi } from "vitest";
import {
  checkEmulatorOfflineStatus,
  EMULATORJS_ASSET_FILES,
  EMULATORJS_CACHE_NAME,
  getEmulatorOfflineUrls,
  prepareEmulatorOfflineCache,
  resolveEmulatorDataPath,
} from "../src/emulator/offlineCache";

afterEach(() => {
  vi.unstubAllGlobals();
});

describe("web offline emulator assets", () => {
  it("bundles only minimal EmulatorJS files and FC (fceumm) / SFC (snes9x) cores", () => {
    expect(EMULATORJS_ASSET_FILES).toContain("loader.js");
    expect(EMULATORJS_ASSET_FILES).toContain("emulator.min.js");
    expect(EMULATORJS_ASSET_FILES).toContain("emulator.min.css");
    expect(EMULATORJS_ASSET_FILES).toContain("localization/ja-JA.json");
    expect(EMULATORJS_ASSET_FILES).toContain("localization/en-US.json");
    expect(EMULATORJS_ASSET_FILES).toContain("cores/fceumm-wasm.data");
    expect(EMULATORJS_ASSET_FILES).toContain("cores/snes9x-wasm.data");

    const coreFiles = EMULATORJS_ASSET_FILES.filter((f) => f.startsWith("cores/"));
    for (const file of coreFiles) {
      expect(file).toMatch(/^cores\/(reports\/)?(fceumm|snes9x)/);
    }
  });

  it("resolves same-origin emulatorjs data path without external CDN", () => {
    const pagesPath = resolveEmulatorDataPath(
      "https://afm11o77u-png.github.io/support-launcher-mobile/",
      "/support-launcher-mobile/",
    );
    expect(pagesPath).toBe("https://afm11o77u-png.github.io/support-launcher-mobile/emulatorjs/");
    expect(pagesPath).not.toContain("cdn.emulatorjs.org");

    const urls = getEmulatorOfflineUrls(
      "https://afm11o77u-png.github.io/support-launcher-mobile/",
      "/support-launcher-mobile/",
    );
    expect(urls.length).toBe(EMULATORJS_ASSET_FILES.length);
    for (const url of urls) {
      expect(url.startsWith("https://afm11o77u-png.github.io/support-launcher-mobile/emulatorjs/")).toBe(true);
    }
  });

  it("checks and populates Cache Storage for offline readiness", async () => {
    const store = new Map<string, Response>();
    const fakeCache = {
      put: vi.fn(async (req: string, res: Response) => {
        store.set(req, res);
      }),
    };
    const fakeCaches = {
      open: vi.fn(async (name: string) => {
        expect(name).toBe(EMULATORJS_CACHE_NAME);
        return fakeCache;
      }),
      match: vi.fn(async (url: string, options?: CacheQueryOptions) => {
        expect(options?.ignoreSearch).toBe(true);
        return store.get(url);
      }),
    };
    const fakeFetch = vi.fn(async () => new Response("ok", { status: 200 }));

    vi.stubGlobal("caches", fakeCaches);
    vi.stubGlobal("fetch", fakeFetch);

    const baseHref = "https://example.com/support-launcher-mobile/";
    const before = await checkEmulatorOfflineStatus(baseHref, "/support-launcher-mobile/");
    expect(before.supported).toBe(true);
    expect(before.ready).toBe(false);
    expect(before.cachedCount).toBe(0);
    expect(before.totalCount).toBe(EMULATORJS_ASSET_FILES.length);

    const progressSteps: number[] = [];
    const after = await prepareEmulatorOfflineCache(
      (done) => progressSteps.push(done),
      baseHref,
      "/support-launcher-mobile/",
    );
    expect(after.ready).toBe(true);
    expect(after.cachedCount).toBe(EMULATORJS_ASSET_FILES.length);
    expect(after.missing).toEqual([]);
    expect(progressSteps.length).toBe(EMULATORJS_ASSET_FILES.length);
    expect(fakeFetch).toHaveBeenCalledTimes(EMULATORJS_ASSET_FILES.length);
  });
});
