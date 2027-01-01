import { registerSW } from "virtual:pwa-register";
import { hasAndroidBridge, installAndroidBridge } from "./androidBridge";
import { clearToken, readToken, requestAccessToken } from "./auth/gis";
import {
  DEVICE_MOBILE,
  FILE_EMULATOR_FAVORITES,
  FILE_NOTES,
  FILE_YOUTUBE_SHORTCUTS,
  FILE_YOUTUBE_STATE,
  normalizeFolderName,
} from "./domain/constants";
import { mergeEmulatorFavorites, type GameConsole } from "./domain/games";
import { parseGuideDocument, parseGuideIndex } from "./domain/guides";
import { noteContentHash } from "./domain/notes";
import { formatPosition } from "./domain/playback";
import { planNotesSync, planPlaybackSync, planShortcutsSync } from "./domain/syncPlan";
import { compareUtc, nowIso } from "./domain/time";
import { DriveApiError, DriveSession } from "./drive/client";
import { checkEmulatorOfflineStatus, prepareEmulatorOfflineCache } from "./emulator/offlineCache";
import { cleanupOpfsPackTemps } from "./emulator/opfsSupport";
import { WebRomPackInstaller } from "./emulator/packInstaller";
import { WebEmulatorOverlay } from "./emulator/webEmulatorOverlay";
import { WebGamesLibraryDb } from "./emulator/webLibraryDb";
import {
  loadMeta,
  loadNotes,
  loadPlayback,
  loadSettings,
  loadShortcutBase,
  loadShortcuts,
  loadStatus,
  saveMeta,
  saveNotes,
  savePlayback,
  saveSettings,
  saveShortcutBase,
  saveShortcuts,
  saveStatus,
  type PlaybackMeta,
  type Settings,
} from "./storage";
import "./style.css";
import { mountGames } from "./ui/games";
import { mountGuides } from "./ui/guides";
import { mountNotes } from "./ui/notes";
import { renderSettings } from "./ui/settings";
import { mountYouTube } from "./ui/youtube";
import { h } from "./ui/dom";

const isAndroid = hasAndroidBridge();
if (!isAndroid) {
  try {
    registerSW({ immediate: true });
  } catch {
    /* オフラインや SW 非対応環境でも起動をブロックしない */
  }
}

const app = document.querySelector<HTMLElement>("#app");
if (!app) throw new Error("アプリの描画先がありません");

const header = h("header", { class: "top" });
const brand = h("div", { class: "brand" });
brand.append(h("strong", { text: "サポートランチャー" }), h("span", { text: "スマホ" }));
const syncButton = h("button", { class: "primary", type: "button", text: "同期" });
const settingsButton = h("button", { class: "icon-btn", type: "button", text: "設定" });
header.append(brand, h("div", { class: "header-actions" }, syncButton, settingsButton));
const status = h("div", { class: "status", attrs: { role: "status" } });
const youtubePanel = h("section", { class: "panel", hidden: true });
const notesPanel = h("section", { class: "panel" });
const guidesPanel = h("section", { class: "panel", hidden: true });
const gamesPanel = h("section", { class: "panel", hidden: true });
const main = h("main");
main.append(youtubePanel, notesPanel, guidesPanel, gamesPanel);
const tabs = h("nav", { class: "tabs" });
const tabButtons = {
  notes: h("button", { class: "tab active", type: "button", text: "メモ" }),
  guides: h("button", { class: "tab", type: "button", text: "手順書" }),
  games: h("button", { class: "tab", type: "button", text: "ゲーム" }),
  youtube: h("button", { class: "tab", type: "button", text: "YouTube" }),
};
tabs.append(tabButtons.notes, tabButtons.guides, tabButtons.games, tabButtons.youtube);
const settingsLayer = h("div", { class: "overlay", hidden: true });
app.append(header, status, main, tabs, settingsLayer);

const youtube = mountYouTube(youtubePanel);
const notes = mountNotes(notesPanel);
const guides = mountGuides(guidesPanel);
const games = mountGames(gamesPanel, isAndroid);
let meta: PlaybackMeta = loadMeta();
let busy = false;

youtube.setBook(loadShortcuts());
notes.setNotes(loadNotes());
const cachedPlayback = loadPlayback();
if (cachedPlayback) youtube.load(cachedPlayback.videoId, cachedPlayback.positionSeconds, cachedPlayback.title);
const previous = loadStatus();
setStatus(previous.message || (readToken() ? "サインイン済みです。同期で PC の続きを読みます。" : "設定でクライアント ID を入れてサインインしてください。"), false);

function setStatus(message: string, isError = false): void {
  status.textContent = message;
  status.classList.toggle("error", isError);
  saveStatus({ at: nowIso(), message });
}

function showTab(name: "youtube" | "notes" | "guides" | "games"): void {
  youtubePanel.hidden = name !== "youtube";
  notesPanel.hidden = name !== "notes";
  guidesPanel.hidden = name !== "guides";
  gamesPanel.hidden = name !== "games";
  for (const [key, button] of Object.entries(tabButtons)) button.classList.toggle("active", key === name);
}

tabButtons.youtube.addEventListener("click", () => showTab("youtube"));
tabButtons.notes.addEventListener("click", () => showTab("notes"));
tabButtons.guides.addEventListener("click", () => {
  showTab("guides");
  if (!isAndroid && readToken() && navigator.onLine !== false) {
    void refreshGuideIndex();
  }
});
tabButtons.games.addEventListener("click", () => {
  showTab("games");
  if (!isAndroid) {
    void refreshOfflineStatus();
  }
});

const webGamesDb = isAndroid ? null : new WebGamesLibraryDb();
const webPackInstaller = webGamesDb ? new WebRomPackInstaller(webGamesDb) : null;
const webEmulator = webGamesDb ? new WebEmulatorOverlay(webGamesDb) : null;
let offlinePreparing = false;

async function refreshOfflineStatus(): Promise<void> {
  if (isAndroid || offlinePreparing) return;
  try {
    const info = await checkEmulatorOfflineStatus();
    games.setOfflineStatus({
      supported: info.supported,
      ready: info.ready,
      preparing: false,
      cachedCount: info.cachedCount,
      totalCount: info.totalCount,
      message: !info.supported
        ? "このブラウザではオフラインキャッシュが利用できません。"
        : info.ready
          ? "エミュレーター本体と FC / SFC コアを端末に保存済みです。Wi-Fi なしでも起動・セーブできます。"
          : "初回にオンラインで「オフライン準備」を押すと、Wi-Fi なしでも FC / SFC を起動・セーブできます。",
    });
  } catch (error) {
    games.setOfflineStatus({
      supported: true,
      ready: false,
      preparing: false,
      cachedCount: 0,
      totalCount: 0,
      message: "オフライン状態の確認に失敗しました。",
      error: errorText(error),
    });
  }
}

async function runPrepareOffline(): Promise<void> {
  if (isAndroid || offlinePreparing) return;
  if (navigator.onLine === false) {
    games.setOfflineStatus({
      supported: true,
      ready: false,
      preparing: false,
      cachedCount: 0,
      totalCount: 0,
      message: "オフラインのため準備できません。",
      error: "現在オフラインです。Wi-Fi 等に接続してから「オフライン準備」を押してください。",
    });
    return;
  }
  offlinePreparing = true;
  games.setOfflineStatus({
    supported: true,
    ready: false,
    preparing: true,
    cachedCount: 0,
    totalCount: 0,
    message: "エミュレーター本体と FC / SFC コアを保存しています…",
  });
  try {
    const result = await prepareEmulatorOfflineCache((done, total, file) => {
      games.setOfflineStatus({
        supported: true,
        ready: false,
        preparing: true,
        cachedCount: done,
        totalCount: total,
        message: `オフライン用ファイルを保存中… (${done} / ${total}: ${file})`,
      });
    });
    offlinePreparing = false;
    games.setOfflineStatus({
      supported: result.supported,
      ready: result.ready,
      preparing: false,
      cachedCount: result.cachedCount,
      totalCount: result.totalCount,
      message: result.ready
        ? "オフライン準備が完了しました。Wi-Fi なしでも FC / SFC を起動・セーブできます。"
        : `一部のファイル (${result.missing.length} 件) を保存できませんでした。もう一度お試しください。`,
    });
    if (result.ready) {
      setStatus("オフライン準備が完了しました。");
    }
  } catch (error) {
    offlinePreparing = false;
    const msg = errorText(error);
    games.setOfflineStatus({
      supported: true,
      ready: false,
      preparing: false,
      cachedCount: 0,
      totalCount: 0,
      message: "オフライン準備に失敗しました。",
      error: msg,
    });
    setStatus(msg, true);
  }
}

async function refreshWebGamesState(): Promise<void> {
  if (!webGamesDb) return;
  try {
    const state = await webGamesDb.buildGamesState();
    games.setState(state);
  } catch (error) {
    setStatus(errorText(error), true);
  }
}

async function installWebRomPack(consoleId: GameConsole): Promise<void> {
  if (!webPackInstaller || !webGamesDb) return;
  if (consoleId === "sfc") {
    const ok = window.confirm(
      "SFC パックは約 1.15GB あります。Wi-Fi 環境での導入をおすすめします。\n\nこのまま SFC パックの導入を始めますか？",
    );
    if (!ok) return;
  }
  if (!loadSettings().clientId.trim()) {
    openSettings();
    setStatus("先にウェブ用クライアント ID を保存して Google にサインインしてください。", true);
    return;
  }
  try {
    await withDrive(async (drive) => {
      await webPackInstaller.installConsolePack(consoleId, drive, (p) => games.setProgress(p));
    });
  } catch (error) {
    setStatus(errorText(error), true);
  } finally {
    await refreshWebGamesState();
  }
}

async function syncWebFavoritesWithDrive(drive: DriveSession, stamp: string): Promise<string | null> {
  if (!webGamesDb) return null;
  const localEntries = await webGamesDb.getFavoriteEntries();
  const remoteJson = await drive.readRootFile(FILE_EMULATOR_FAVORITES);
  const plan = mergeEmulatorFavorites(localEntries, remoteJson, stamp);
  if (plan.uploadJson) {
    await drive.writeRootFile(FILE_EMULATOR_FAVORITES, plan.uploadJson);
  }
  if (plan.localChanged) {
    await webGamesDb.applySyncedFavoriteEntries(plan.merged);
    await refreshWebGamesState();
  }
  if (plan.uploadJson) return "ゲームお気に入りを送りました";
  if (plan.localChanged) return "ゲームお気に入りを受け取りました";
  return null;
}

if (isAndroid) {
  games.onInstallPack((consoleId) => window.AndroidBridge?.onInstallRomPack?.(consoleId));
  games.onCancelInstall(() => window.AndroidBridge?.onCancelRomPackInstall?.());
  games.onDeletePack((consoleId) => window.AndroidBridge?.onDeleteRomPack?.(consoleId));
  games.onImportPsRoms(() => window.AndroidBridge?.onImportPsRoms?.());
  games.onDownloadNasGame((rom) => {
    if (rom.nasGameId) {
      window.AndroidBridge?.onDownloadNasPsGame?.(rom.nasGameId);
    }
  });
  games.onDeletePsGame((rom) => window.AndroidBridge?.onDeletePsGame?.(rom.fileName));
  games.onLaunchGame((rom) => window.AndroidBridge?.onLaunchGame?.(rom.console, rom.fileName));
  games.onToggleFavorite((rom) => window.AndroidBridge?.onToggleFavoriteGame?.(rom.console, rom.fileName));
} else {
  games.onInstallPack((consoleId) => {
    void installWebRomPack(consoleId);
  });
  games.onCancelInstall(() => {
    webPackInstaller?.cancel();
  });
  games.onDeletePack((consoleId) => {
    void (async () => {
      if (!webGamesDb) return;
      try {
        await webGamesDb.deleteConsolePack(consoleId);
        await refreshWebGamesState();
        setStatus(`${consoleId.toUpperCase()} パックを削除しました（セーブデータは残しています）。`);
      } catch (error) {
        setStatus(errorText(error), true);
      }
    })();
  });
  games.onImportFiles((files) => {
    void (async () => {
      if (!webPackInstaller) return;
      try {
        await webPackInstaller.importManualFiles(files, (p) => games.setProgress(p));
      } catch (error) {
        setStatus(errorText(error), true);
      } finally {
        await refreshWebGamesState();
      }
    })();
  });
  games.onPrepareOffline(() => {
    void runPrepareOffline();
  });
  games.onLaunchGame((rom) => {
    if (!webEmulator) return;
    void webEmulator
      .launch(rom, () => {
        void refreshWebGamesState();
      })
      .catch((error: unknown) => setStatus(errorText(error), true));
  });
  games.onToggleFavorite((rom) => {
    void (async () => {
      if (!webGamesDb) return;
      const stamp = nowIso();
      await webGamesDb.toggleFavorite(rom.console, rom.fileName, stamp);
      await refreshWebGamesState();
      if (readToken()) {
        try {
          await withDrive(async (drive) => {
            await syncWebFavoritesWithDrive(drive, stamp);
          });
        } catch {
          /* オフラインや権限未設定でもローカルのお気に入り変更は保持 */
        }
      }
    })();
  });
}

youtube.onBook((book) => saveShortcuts(book));
notes.onChange((list) => {
  saveNotes(list);
  window.AndroidBridge?.onNotesChanged(JSON.stringify(list));
});
notes.onSave(() => {
  if (isAndroid) {
    window.AndroidBridge?.onRequestSync?.();
  } else if (readToken()) {
    void syncAll();
  }
});

youtube.onPersist((force) => {
  void pushPlayback(force);
});

guides.onOpen((entry) => {
  if (isAndroid) {
    window.AndroidBridge?.onOpenGuide(entry.fileName);
    return;
  }
  void openGuide(entry.fileName);
});

settingsButton.addEventListener("click", () => openSettings());
syncButton.addEventListener("click", () => {
  void syncAll();
});

function openSettings(): void {
  settingsLayer.hidden = false;
  renderSettings(settingsLayer, loadSettings(), {
    signedIn: readToken() != null,
    onSave: (settings) => {
      persistSettings(settings);
      setStatus("設定をこのブラウザに保存しました。");
    },
    onSignIn: (settings) => {
      persistSettings(settings);
      void signIn(true).catch((error: unknown) => setStatus(errorText(error), true));
    },
    onSignOut: () => {
      clearToken();
      setStatus("サインアウトしました。");
      openSettings();
    },
    onClose: () => {
      settingsLayer.hidden = true;
    },
  });
}

function persistSettings(settings: Settings): void {
  const previousId = loadSettings().clientId;
  saveSettings(settings);
  if (previousId.trim() !== settings.clientId.trim()) clearToken();
}

async function signIn(consent: boolean): Promise<string> {
  const settings = loadSettings();
  if (!settings.clientId.trim()) {
    openSettings();
    throw new Error("ウェブ用クライアント ID を入力してください。");
  }
  const token = await requestAccessToken(settings.clientId, consent);
  setStatus("Google にサインインしました。");
  return token.accessToken;
}

async function tokenString(): Promise<string> {
  const existing = readToken();
  if (existing) return existing.accessToken;
  return signIn(false);
}

async function withDrive<T>(fn: (drive: DriveSession) => Promise<T>): Promise<T> {
  if (typeof navigator !== "undefined" && navigator.onLine === false) {
    throw new Error("オフラインのため Google ドライブに接続できません。");
  }
  const settings = loadSettings();
  const run = (token: string) => fn(new DriveSession(token, normalizeFolderName(settings.folderName)));
  try {
    return await run(await tokenString());
  } catch (error) {
    if (error instanceof DriveApiError && error.status === 401) {
      clearToken();
      return run(await signIn(true));
    }
    throw error;
  }
}

async function pushPlayback(force: boolean): Promise<void> {
  const stamp = nowIso();
  const state = youtube.getPlayback(stamp, force);
  if (!state) return;
  savePlayback(state);
  meta = { ...meta, lastLocalSavedAt: state.updatedAt };
  saveMeta(meta);
  if (!readToken() && !loadSettings().clientId.trim()) {
    setStatus("再生位置をこの端末に保存しました。");
    return;
  }
  try {
    await withDrive(async (drive) => {
      const remote = await drive.readRootFile(FILE_YOUTUBE_STATE);
      const plan = planPlaybackSync(state, remote, { localDevice: DEVICE_MOBILE });
      if (!plan.ok) throw new Error(plan.error);
      if (!plan.uploadJson) {
        setStatus("PC側の再生位置の方が新しいので、上書きしませんでした。");
        return;
      }
      await drive.writeRootFile(FILE_YOUTUBE_STATE, plan.uploadJson);
      setStatus("再生位置を PC と同期しました。");
    });
  } catch (error) {
    setStatus(`${errorText(error)} 再生位置は端末内に残しています。`, true);
  }
}

async function syncAll(): Promise<void> {
  if (busy) return;
  if (typeof navigator !== "undefined" && navigator.onLine === false) {
    setStatus("オフラインのため同期できません。端末内のメモ・ゲームはそのまま利用できます。", false);
    return;
  }
  if (!loadSettings().clientId.trim()) {
    openSettings();
    setStatus("先にウェブ用クライアント ID を保存してください。", true);
    return;
  }
  busy = true;
  syncButton.disabled = true;
  setStatus("同期しています…");
  const messages: string[] = [];
  const errors: string[] = [];
  const stamp = nowIso();
  try {
    await withDrive(async (drive) => {
      const localPlayback = youtube.getPlayback(stamp, false) ?? loadPlayback();
      try {
        const remoteState = await drive.readRootFile(FILE_YOUTUBE_STATE);
        const plan = planPlaybackSync(localPlayback, remoteState, {
          currentVideoId: youtube.videoId(),
          currentPositionSeconds: youtube.currentTime(),
          lastLocalSavedAt: meta.lastLocalSavedAt,
          lastAppliedRemoteAt: meta.lastAppliedRemoteAt,
          localDevice: DEVICE_MOBILE,
        });
        if (!plan.ok) errors.push(plan.error);
        else {
          if (plan.uploadJson && localPlayback) {
            await drive.writeRootFile(FILE_YOUTUBE_STATE, plan.uploadJson);
            meta = { ...meta, lastLocalSavedAt: localPlayback.updatedAt };
            savePlayback(localPlayback);
            messages.push("再生位置を送りました");
          }
          if (plan.offerResume && plan.remote) {
            youtube.load(plan.remote.videoId, plan.remote.positionSeconds, plan.remote.title);
            youtube.setBanner(`PCの続き（${formatPosition(plan.remote.positionSeconds)}）から再生できます`);
            meta = { ...meta, lastAppliedRemoteAt: plan.remote.updatedAt };
            messages.push("PCの続きを読み込みました");
          }
          saveMeta(meta);
        }
      } catch (error) {
        errors.push(errorText(error));
      }

      try {
        const remoteShortcuts = await drive.readRootFile(FILE_YOUTUBE_SHORTCUTS);
        const plan = planShortcutsSync(youtube.getBook(), remoteShortcuts, loadShortcutBase(), stamp);
        if (!plan.ok) errors.push(plan.error);
        else {
          if (plan.uploadJson) {
            await drive.writeRootFile(FILE_YOUTUBE_SHORTCUTS, plan.uploadJson);
            messages.push("ショートカットを送りました");
          } else if (plan.localChanged) messages.push("ショートカットを受け取りました");
          saveShortcuts(plan.book);
          saveShortcutBase(plan.newBase);
          youtube.setBook(plan.book);
        }
      } catch (error) {
        errors.push(errorText(error));
      }

      try {
        const editing = notes.editingSnapshot();
        const localNotes = notes.flush();
        const remoteNotes = await drive.readRootFile(FILE_NOTES);
        const plan = planNotesSync(localNotes, remoteNotes, stamp);
        if (!plan.ok) errors.push(plan.error);
        else {
          if (plan.uploadJson) {
            await drive.writeRootFile(FILE_NOTES, plan.uploadJson);
            messages.push("メモを送りました");
          } else if (plan.localChanged) messages.push("メモを受け取りました");
          if (plan.conflictsResolved) messages.push(`メモ ${plan.conflictsResolved} 件を更新日時でまとめました`);
          if (editing) {
            const after = plan.merged.find((note) => note.id === editing.id);
            if (after && noteContentHash(after) !== noteContentHash(editing) && compareUtc(after.updatedAt, editing.updatedAt) > 0) {
              messages.push("同じメモは PC 側の方が新しかったので、PC側を表示しています");
            }
          }
          saveNotes(plan.merged);
          notes.setNotes(plan.merged);
        }
      } catch (error) {
        errors.push(errorText(error));
      }

      try {
        const indexJson = await drive.readGuideIndex();
        if (!indexJson) guides.setEntries([]);
        else {
          const parsed = parseGuideIndex(indexJson);
          if (!parsed.ok) errors.push(parsed.error);
          else {
            guides.setEntries(parsed.guides);
            messages.push(`手順書 ${parsed.guides.length} 件`);
          }
        }
      } catch (error) {
        errors.push(errorText(error));
      }

      if (!isAndroid) {
        try {
          const favMsg = await syncWebFavoritesWithDrive(drive, stamp);
          if (favMsg) messages.push(favMsg);
        } catch (error) {
          errors.push(errorText(error));
        }
      }
    });
  } catch (error) {
    errors.push(errorText(error));
  } finally {
    busy = false;
    syncButton.disabled = false;
  }
  if (errors.length) setStatus(`${errors[0]}${messages.length ? ` / ${messages.join("、")}` : ""}`, true);
  else setStatus(messages.join("、") || "同期しました。変更はありません。");
}

async function refreshGuideIndex(): Promise<void> {
  try {
    await withDrive(async (drive) => {
      const indexJson = await drive.readGuideIndex();
      if (!indexJson) guides.setEntries([]);
      else {
        const parsed = parseGuideIndex(indexJson);
        if (!parsed.ok) setStatus(parsed.error, true);
        else guides.setEntries(parsed.guides);
      }
    });
  } catch (error) {
    setStatus(errorText(error), true);
  }
}

async function openGuide(fileName: string): Promise<void> {
  try {
    await withDrive(async (drive) => {
      const json = await drive.readGuideFile(fileName);
      if (!json) {
        guides.showDocument(null, "手順書のファイルがドライブにありません。");
        return;
      }
      const parsed = parseGuideDocument(json);
      if (!parsed.ok) guides.showDocument(null, parsed.error);
      else guides.showDocument(parsed.document);
    });
  } catch (error) {
    guides.showDocument(null, errorText(error));
  }
}

function errorText(error: unknown): string {
  if (error instanceof Error && error.message) return error.message;
  return "同期に失敗しました。";
}

if (isAndroid) {
  document.body.classList.add("android-embed");
  header.hidden = true;
  status.hidden = true;
  tabs.hidden = true;
  showTab("notes");
  installAndroidBridge({ notes, guides, games, showTab, saveNotes });
} else {
  void cleanupOpfsPackTemps();
  void refreshWebGamesState();
  void refreshOfflineStatus();
  window.addEventListener("offline", () => {
    setStatus("オフラインになりました。保存済みのメモ・ゲームはそのまま利用できます。", false);
  });
  window.addEventListener("online", () => {
    setStatus("オンラインに復帰しました。必要に応じて「同期」を押してください。", false);
    void refreshOfflineStatus();
  });
  if (navigator.onLine === false) {
    setStatus("オフラインで起動しました。保存済みのメモ・ゲームを利用できます。", false);
  } else if (readToken()) {
    void syncAll();
  }
}
