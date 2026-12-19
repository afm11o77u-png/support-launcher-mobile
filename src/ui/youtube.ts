import { DEVICE_MOBILE } from "../domain/constants";
import { buildResumeWatchUrl, makePlaybackState, type PlaybackState } from "../domain/playback";
import {
  addFolder,
  addShortcutItem,
  deleteShortcutFolder,
  deleteShortcutItem,
  emptyBook,
  visibleFolders,
  visibleItems,
  type ShortcutBook,
} from "../domain/shortcuts";
import { nowIso } from "../domain/time";
import { videoIdOf } from "../domain/youtubeUrl";
import { clear, field, h } from "./dom";

interface YtPlayer {
  cueVideoById(options: { videoId: string; startSeconds?: number }): void;
  seekTo(seconds: number, allowSeekAhead: boolean): void;
  getCurrentTime(): number;
  getPlayerState(): number;
  getVideoData(): { video_id?: string; title?: string };
}

interface YtApi {
  Player: new (element: HTMLElement, options: unknown) => YtPlayer;
}

declare global {
  interface Window {
    YT?: YtApi;
    onYouTubeIframeAPIReady?: () => void;
  }
}

export interface YoutubeHandle {
  setBook(book: ShortcutBook): void;
  getBook(): ShortcutBook;
  setBanner(message: string | null): void;
  load(videoId: string, seconds: number, title?: string): void;
  videoId(): string;
  currentTime(): number;
  getPlayback(updatedAt: string, force?: boolean): PlaybackState | null;
  onBook(listener: (book: ShortcutBook) => void): void;
  onPersist(listener: (force: boolean) => void): void;
}

export function mountYouTube(root: HTMLElement): YoutubeHandle {
  let book = emptyBook();
  let folderStack: string[] = [];
  let player: YtPlayer | null = null;
  let ready = false;
  let pending: { videoId: string; seconds: number; title: string } | null = null;
  let knownTitle = "";
  let armed = false;
  let bookListener: (book: ShortcutBook) => void = () => undefined;
  let persistListener: (force: boolean) => void = () => undefined;

  const banner = h("div", { class: "banner", hidden: true });
  const frame = h("div", { class: "player-frame" });
  const playerHost = h("div", { attrs: { id: "yt-player" } });
  frame.append(playerHost);
  const titleEl = h("div", { class: "muted", text: "再生すると、停止した位置を PC と共有します。" });
  const openLink = h("a", {
    class: "linkish",
    text: "YouTube公式アプリで続きから開く",
    attrs: { href: "https://www.youtube.com/", target: "_blank", rel: "noopener noreferrer" },
  });
  const urlInput = h("input", { attrs: { placeholder: "YouTube の URL または動画ID", enterkeyhint: "go" } });
  const playButton = h("button", { class: "primary", type: "button", text: "再生" });
  const pushButton = h("button", { class: "ghost", type: "button", text: "再生位置を同期" });
  const list = h("div", { class: "stack" });
  const shortcutUrl = h("input", { attrs: { placeholder: "追加する YouTube URL" } });
  const shortcutTitle = h("input", { attrs: { placeholder: "タイトル（空なら自動）" } });
  const addButton = h("button", { class: "primary", type: "button", text: "ショートカットを追加" });
  const folderButton = h("button", { class: "ghost", type: "button", text: "フォルダを追加" });
  const folderName = h("input", { attrs: { placeholder: "新しいフォルダ名" } });

  root.append(
    banner,
    frame,
    titleEl,
    openLink,
    h("div", { class: "row" }, urlInput, playButton),
    pushButton,
    h("h2", { class: "g-h2", text: "ショートカット" }),
    list,
    field("URL", shortcutUrl),
    field("タイトル", shortcutTitle),
    h("div", { class: "row" }, addButton, folderButton),
    field("フォルダ名", folderName),
  );

  function currentFolderId(): string {
    return folderStack.length ? folderStack[folderStack.length - 1] : "";
  }

  function videoId(): string {
    const fromPlayer = player?.getVideoData?.().video_id?.trim();
    return fromPlayer || pending?.videoId || "";
  }

  function currentTime(): number {
    try {
      const time = player?.getCurrentTime?.();
      return typeof time === "number" && Number.isFinite(time) ? time : pending?.seconds ?? 0;
    } catch {
      return pending?.seconds ?? 0;
    }
  }

  function refreshOpenLink(): void {
    const id = videoId();
    if (!id) {
      openLink.setAttribute("href", "https://www.youtube.com/");
      return;
    }
    openLink.setAttribute("href", buildResumeWatchUrl({ videoId: id, positionSeconds: currentTime() }));
  }

  function setBanner(message: string | null): void {
    banner.hidden = !message;
    banner.textContent = message ?? "";
  }

  function renderList(): void {
    clear(list);
    const folderId = currentFolderId();
    if (folderStack.length) {
      const back = h("button", { class: "ghost", type: "button", text: "上のフォルダへ" });
      back.addEventListener("click", () => {
        folderStack = folderStack.slice(0, -1);
        renderList();
      });
      list.append(back);
    }
    const folders = visibleFolders(book, folderId);
    const items = visibleItems(book, folderId);
    if (!folders.length && !items.length) {
      list.append(h("p", { class: "empty", text: "このフォルダにショートカットはありません。" }));
    }
    for (const folder of folders) {
      const open = h("button", { class: "shortcut", type: "button" });
      const label = h("div", { class: "grow" });
      label.append(h("strong", { text: folder.name || "無題のフォルダ" }), h("div", { class: "muted", text: "フォルダ" }));
      const remove = h("button", { class: "danger", type: "button", text: "削除" });
      remove.addEventListener("click", (event) => {
        event.stopPropagation();
        if (!confirm(`フォルダ「${folder.name}」を削除しますか？`)) return;
        book = deleteShortcutFolder(book, folder.id, nowIso());
        bookListener(book);
        renderList();
      });
      open.append(label);
      open.addEventListener("click", () => {
        folderStack = [...folderStack, folder.id];
        renderList();
      });
      const row = h("div", { class: "row" }, open, remove);
      list.append(row);
    }
    for (const item of items) {
      const open = h("button", { class: "shortcut", type: "button" });
      const icon = safeIcon(item.iconUrl);
      if (icon) {
        const image = h("img", { class: "thumb", attrs: { alt: "" } });
        image.src = icon;
        open.append(image);
      }
      const label = h("div", { class: "grow" });
      label.append(h("strong", { text: item.title || item.url }), h("div", { class: "muted", text: item.url }));
      open.append(label);
      open.addEventListener("click", () => {
        const id = videoIdOf(item.url);
        if (id) load(id, id === videoId() ? currentTime() : 0, item.title);
        else window.open(item.url, "_blank", "noopener");
      });
      const remove = h("button", { class: "danger", type: "button", text: "削除" });
      remove.addEventListener("click", () => {
        book = deleteShortcutItem(book, item.id, nowIso());
        bookListener(book);
        renderList();
      });
      list.append(h("div", { class: "row" }, open, remove));
    }
  }

  function load(videoIdToPlay: string, seconds: number, title?: string): void {
    const previous = videoId();
    if (previous && previous !== videoIdToPlay && armed) persistListener(false);
    armed = false;
    knownTitle = title || knownTitle;
    pending = { videoId: videoIdToPlay, seconds: Math.max(0, seconds), title: knownTitle };
    titleEl.textContent = knownTitle || videoIdToPlay;
    refreshOpenLink();
    if (!ready || !player) return;
    if (previous === videoIdToPlay) player.seekTo(Math.max(0, seconds), true);
    else player.cueVideoById({ videoId: videoIdToPlay, startSeconds: Math.floor(Math.max(0, seconds)) });
  }

  function getPlayback(updatedAt: string, force = false): PlaybackState | null {
    const id = videoId();
    if (!id) return null;
    if (!force && !armed) return null;
    const state = player?.getPlayerState?.() ?? -1;
    if (!force && state !== 0 && state !== 1 && state !== 2) return null;
    const liveTitle = player?.getVideoData?.().title;
    return makePlaybackState({
      videoId: id,
      title: liveTitle || knownTitle || pending?.title || "",
      positionSeconds: currentTime(),
      updatedAt,
      device: DEVICE_MOBILE,
    });
  }

  playButton.addEventListener("click", () => {
    const id = videoIdOf(urlInput.value);
    if (!id) {
      setBanner("動画の URL か 11 文字の動画 ID を入力してください。");
      return;
    }
    setBanner(null);
    load(id, 0);
  });
  pushButton.addEventListener("click", () => persistListener(true));
  addButton.addEventListener("click", () => {
    const result = addShortcutItem(book, {
      folderId: currentFolderId(),
      url: shortcutUrl.value,
      title: shortcutTitle.value,
      nowIso: nowIso(),
    });
    if (!result.ok) {
      setBanner(result.error);
      return;
    }
    book = result.book;
    shortcutUrl.value = "";
    shortcutTitle.value = "";
    setBanner(null);
    bookListener(book);
    renderList();
    const id = videoIdOf(result.item.url);
    if (id) load(id, 0, result.item.title);
  });
  folderButton.addEventListener("click", () => {
    book = addFolder(book, folderName.value, currentFolderId(), nowIso());
    folderName.value = "";
    bookListener(book);
    renderList();
  });

  document.addEventListener("visibilitychange", () => {
    if (document.visibilityState === "hidden" && armed) persistListener(false);
  });
  window.addEventListener("pagehide", () => {
    if (armed) persistListener(false);
  });
  window.setInterval(refreshOpenLink, 2000);

  void ensurePlayer(playerHost, (state) => {
    if (state === 1) armed = true;
    if ((state === 0 || state === 2) && armed) persistListener(false);
  }).then((created) => {
    player = created;
    ready = true;
    if (pending) load(pending.videoId, pending.seconds, pending.title);
  }).catch(() => setBanner("YouTube プレーヤーを読み込めませんでした。"));

  renderList();

  return {
    setBook(next) {
      book = next;
      const ids = new Set(next.folders.filter((folder) => !folder.deleted).map((folder) => folder.id.toLowerCase()));
      folderStack = folderStack.filter((id) => ids.has(id.toLowerCase()));
      renderList();
    },
    getBook: () => book,
    setBanner,
    load,
    videoId,
    currentTime,
    getPlayback,
    onBook(listener) {
      bookListener = listener;
    },
    onPersist(listener) {
      persistListener = listener;
    },
  };
}

function safeIcon(url: string | undefined): string | null {
  if (!url) return null;
  try {
    const parsed = new URL(url);
    if (parsed.protocol !== "https:") return null;
    const host = parsed.hostname.toLowerCase();
    if (host === "i.ytimg.com" || host.endsWith(".ytimg.com") || host.endsWith(".googleusercontent.com")) return url;
  } catch {
    return null;
  }
  return null;
}

let apiPromise: Promise<void> | null = null;

function loadApi(): Promise<void> {
  if (window.YT?.Player) return Promise.resolve();
  if (!apiPromise) {
    apiPromise = new Promise((resolve) => {
      const previous = window.onYouTubeIframeAPIReady;
      window.onYouTubeIframeAPIReady = () => {
        previous?.();
        resolve();
      };
      if (!document.querySelector("script[data-youtube-iframe]")) {
        const script = document.createElement("script");
        script.src = "https://www.youtube.com/iframe_api";
        script.async = true;
        script.dataset.youtubeIframe = "1";
        document.head.appendChild(script);
      }
    });
  }
  return apiPromise;
}

async function ensurePlayer(host: HTMLElement, onState: (state: number) => void): Promise<YtPlayer> {
  await loadApi();
  const YT = window.YT;
  if (!YT?.Player) throw new Error("YouTube API がありません");
  return new Promise((resolve) => {
    const created = new YT.Player(host, {
      playerVars: {
        playsinline: 1,
        rel: 0,
        modestbranding: 1,
        origin: window.location.origin,
      },
      events: {
        onReady: () => resolve(created),
        onStateChange: (event: { data: number }) => onState(event.data),
      },
    });
  });
}
