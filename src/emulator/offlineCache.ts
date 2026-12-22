import manifest from "../../scripts/emulatorjs-assets.json";

export const EMULATORJS_CACHE_NAME = "emulatorjs-assets-v1";
export const EMULATORJS_ASSET_FILES: readonly string[] = manifest.files;

export interface OfflineCacheStatus {
  supported: boolean;
  ready: boolean;
  cachedCount: number;
  totalCount: number;
  missing: string[];
}

export interface OfflineCacheUiState {
  supported: boolean;
  ready: boolean;
  preparing: boolean;
  cachedCount: number;
  totalCount: number;
  message: string;
  error?: string;
}

export function resolveEmulatorDataPath(baseHref?: string, baseUrl?: string): string {
  const docBase = baseHref ?? (typeof document !== "undefined" ? document.baseURI : "http://localhost/");
  const envBase =
    baseUrl ??
    (typeof import.meta !== "undefined" && typeof import.meta.env?.BASE_URL === "string"
      ? import.meta.env.BASE_URL
      : "./");
  const normalizedBase = envBase.endsWith("/") ? envBase : `${envBase}/`;
  return new URL(`${normalizedBase}emulatorjs/`, docBase).href;
}

export function getEmulatorOfflineUrls(baseHref?: string, baseUrl?: string): string[] {
  const dataPath = resolveEmulatorDataPath(baseHref, baseUrl);
  return EMULATORJS_ASSET_FILES.map((relPath) => new URL(relPath, dataPath).href);
}

export async function checkEmulatorOfflineStatus(
  baseHref?: string,
  baseUrl?: string,
): Promise<OfflineCacheStatus> {
  const totalCount = EMULATORJS_ASSET_FILES.length;
  if (typeof caches === "undefined") {
    return {
      supported: false,
      ready: false,
      cachedCount: 0,
      totalCount,
      missing: [...EMULATORJS_ASSET_FILES],
    };
  }

  const urls = getEmulatorOfflineUrls(baseHref, baseUrl);
  const missing: string[] = [];
  let cachedCount = 0;

  for (let i = 0; i < urls.length; i += 1) {
    const match = await caches.match(urls[i], { ignoreSearch: true });
    if (match) {
      cachedCount += 1;
    } else {
      missing.push(EMULATORJS_ASSET_FILES[i]);
    }
  }

  return {
    supported: true,
    ready: missing.length === 0 && totalCount > 0,
    cachedCount,
    totalCount,
    missing,
  };
}

export async function prepareEmulatorOfflineCache(
  onProgress?: (done: number, total: number, file: string) => void,
  baseHref?: string,
  baseUrl?: string,
): Promise<OfflineCacheStatus> {
  if (typeof caches === "undefined") {
    throw new Error("このブラウザでは Cache Storage を利用できません。");
  }

  const cache = await caches.open(EMULATORJS_CACHE_NAME);
  const urls = getEmulatorOfflineUrls(baseHref, baseUrl);
  const total = urls.length;

  for (let i = 0; i < total; i += 1) {
    const url = urls[i];
    const relPath = EMULATORJS_ASSET_FILES[i];
    const response = await fetch(url, { credentials: "same-origin", cache: "reload" });
    if (!response.ok) {
      throw new Error(`オフライン用ファイル (${relPath}) の取得に失敗しました (HTTP ${response.status})。`);
    }
    await cache.put(url, response.clone());
    onProgress?.(i + 1, total, relPath);
  }

  // Best-effort: also trigger Service Worker registration update so app shell is fresh.
  if (typeof navigator !== "undefined" && "serviceWorker" in navigator) {
    try {
      const reg = await navigator.serviceWorker.getRegistration();
      await reg?.update();
    } catch {
      /* ignore SW update errors */
    }
  }

  return checkEmulatorOfflineStatus(baseHref, baseUrl);
}
