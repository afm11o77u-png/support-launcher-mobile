import { DEVICE_PC } from "./constants";
import { compareUtc, isUnsetUpdatedAt } from "./time";

export interface PlaybackState {
  schemaVersion: number;
  videoId: string;
  title: string;
  positionSeconds: number;
  updatedAt: string;
  device: string;
  url?: string;
}

export interface ResumeContext {
  currentVideoId?: string | null;
  currentPositionSeconds?: number;
  lastLocalSavedAt?: string | null;
  lastAppliedRemoteAt?: string | null;
  localDevice?: string;
}

function badPosition(value: number | undefined): boolean {
  return value == null || Number.isNaN(value) || !Number.isFinite(value) || value < 0;
}

function sameDevice(a: string | null | undefined, b: string | null | undefined): boolean {
  return (a ?? "").trim().toLowerCase() === (b ?? "").trim().toLowerCase();
}

export function shouldOfferResume(remote: PlaybackState | null | undefined, ctx: ResumeContext = {}): boolean {
  if (!remote) return false;
  if (!remote.videoId || !remote.videoId.trim()) return false;
  if (badPosition(remote.positionSeconds)) return false;
  const localDevice = ctx.localDevice ?? DEVICE_PC;
  if (sameDevice(remote.device, localDevice)) return false;
  if (isUnsetUpdatedAt(remote.updatedAt)) return false;
  if (ctx.lastAppliedRemoteAt && compareUtc(remote.updatedAt, ctx.lastAppliedRemoteAt) <= 0) return false;
  if (ctx.lastLocalSavedAt && compareUtc(remote.updatedAt, ctx.lastLocalSavedAt) <= 0) return false;
  const currentId = ctx.currentVideoId?.trim() ?? "";
  if (
    currentId &&
    currentId === remote.videoId.trim() &&
    Math.abs((ctx.currentPositionSeconds ?? 0) - remote.positionSeconds) < 15
  ) {
    return false;
  }
  return true;
}

export function shouldUploadPlaybackState(
  local: PlaybackState | null | undefined,
  remote: PlaybackState | null | undefined,
  localDevice = DEVICE_PC,
): boolean {
  if (!local || !local.videoId || !local.videoId.trim()) return false;
  if (badPosition(local.positionSeconds)) return false;
  if (!remote) return true;
  if (compareUtc(remote.updatedAt, local.updatedAt) > 0) return false;
  if (
    sameDevice(remote.device, localDevice) &&
    remote.videoId === local.videoId &&
    Math.abs(remote.positionSeconds - local.positionSeconds) < 1 &&
    compareUtc(remote.updatedAt, local.updatedAt) === 0
  ) {
    return false;
  }
  return true;
}

export function buildResumeWatchUrl(state: Pick<PlaybackState, "videoId" | "positionSeconds">): string {
  const sec = Math.max(0, Math.floor(state.positionSeconds));
  const base = `https://www.youtube.com/watch?v=${state.videoId}`;
  return sec >= 1 ? `${base}&t=${sec}s` : base;
}

export function formatPosition(seconds: number): string {
  let value = seconds;
  if (badPosition(value)) value = 0;
  const whole = Math.floor(value);
  const hours = Math.floor(whole / 3600);
  const minutes = Math.floor((whole % 3600) / 60);
  const secs = whole % 60;
  const pad = (n: number) => String(n).padStart(2, "0");
  if (hours >= 1) return `${hours}:${pad(minutes)}:${pad(secs)}`;
  return `${minutes}:${pad(secs)}`;
}

export function roundTenths(seconds: number): number {
  if (badPosition(seconds)) return 0;
  return Math.round(seconds * 10) / 10;
}

export function makePlaybackState(input: {
  videoId: string;
  title?: string;
  positionSeconds: number;
  updatedAt: string;
  device: string;
}): PlaybackState {
  const videoId = input.videoId.trim();
  return {
    schemaVersion: 1,
    videoId,
    title: input.title ?? "",
    positionSeconds: roundTenths(input.positionSeconds),
    updatedAt: input.updatedAt,
    device: input.device,
    url: `https://www.youtube.com/watch?v=${videoId}`,
  };
}
