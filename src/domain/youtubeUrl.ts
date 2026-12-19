const BARE_ID = /^[A-Za-z0-9_-]{11}$/;
const ID_IN_URL =
  /(?:youtube\.com\/(?:watch\?(?:.*&)?v=|shorts\/|live\/|embed\/)|youtu\.be\/)([A-Za-z0-9_-]{11})/;
const PLAYLIST_IN_URL = /[?&]list=([A-Za-z0-9_-]+)/;

export function videoIdOf(text: string | null | undefined): string | null {
  if (text == null) return null;
  const trimmed = text.trim();
  if (!trimmed) return null;
  if (BARE_ID.test(trimmed)) return trimmed;
  const match = ID_IN_URL.exec(trimmed);
  return match ? match[1] : null;
}

export function playlistIdOf(url: string | null | undefined): string | null {
  if (!url) return null;
  const match = PLAYLIST_IN_URL.exec(url);
  return match ? match[1] : null;
}

export function watchUrl(videoId: string, playlistId?: string | null): string {
  const base = `https://www.youtube.com/watch?v=${videoId}`;
  return playlistId ? `${base}&list=${playlistId}` : base;
}

export function isAllowedYouTubeUrl(url: string): boolean {
  try {
    const parsed = new URL(url);
    if (parsed.protocol !== "https:" && parsed.protocol !== "http:") return false;
    const host = parsed.hostname.toLowerCase();
    return (
      host === "youtu.be" ||
      host === "youtube.com" ||
      host.endsWith(".youtube.com") ||
      host === "youtube-nocookie.com" ||
      host.endsWith(".youtube-nocookie.com")
    );
  } catch {
    return false;
  }
}

export interface ParsedShortcutLink {
  url: string;
  videoId: string | null;
  fallbackTitle: string;
  iconUrl?: string;
}

export function parseShortcutLink(raw: string | null | undefined): ParsedShortcutLink | null {
  const first = (raw ?? "")
    .split(/\r?\n/)
    .map((line) => line.trim())
    .find((line) => line.length > 0);
  if (!first) return null;
  if (BARE_ID.test(first)) {
    const url = watchUrl(first);
    return { url, videoId: first, fallbackTitle: `動画 ${first}`, iconUrl: iconUrlFor(url) };
  }
  let candidate = first;
  if (!/^[a-z]+:\/\//i.test(candidate)) candidate = `https://${candidate.replace(/^\/+/, "")}`;
  if (!isAllowedYouTubeUrl(candidate)) return null;
  const videoId = videoIdOf(candidate);
  const list = playlistIdOf(candidate);
  let url: string;
  if (videoId) url = watchUrl(videoId, list);
  else if (list) url = `https://www.youtube.com/playlist?list=${list}`;
  else {
    const parsed = new URL(candidate);
    url = `${parsed.origin}${parsed.pathname}`.replace(/\/$/, "") + parsed.search;
  }
  return {
    url,
    videoId,
    fallbackTitle: fallbackTitle(url),
    iconUrl: iconUrlFor(url),
  };
}

export function fallbackTitle(url: string): string {
  const videoId = videoIdOf(url);
  if (videoId) return `動画 ${videoId}`;
  if (playlistIdOf(url)) return "再生リスト";
  try {
    const parsed = new URL(url);
    const segs = parsed.pathname.split("/").filter(Boolean);
    if (segs.length >= 2 && segs[0].toLowerCase() === "channel") return "チャンネル";
    if (segs.length >= 1 && segs[0].startsWith("@")) return segs[0];
    if (segs.length >= 2 && segs[0].toLowerCase() === "c") return segs[1];
    if (segs.length >= 2 && segs[0].toLowerCase() === "user") return segs[1];
  } catch {
    /* ignore */
  }
  return "YouTube";
}

export function iconUrlFor(url: string): string | undefined {
  const videoId = videoIdOf(url);
  return videoId ? `https://i.ytimg.com/vi/${videoId}/default.jpg` : undefined;
}

export function resolveShortcutTitle(url: string, title: string | undefined, fallback: string): string {
  const cleaned = (title ?? "").trim();
  return cleaned || fallback || fallbackTitle(url);
}
