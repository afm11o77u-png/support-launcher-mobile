const UTC_RE =
  /^(\d{4})-(\d{2})-(\d{2})T(\d{2}):(\d{2}):(\d{2})(?:\.(\d+))?((?:Z)|(?:[+-]\d{2}:\d{2}))?$/;

export interface UtcStamp {
  ms: number;
  sub: number;
  ok: boolean;
}

export function formatUtcIso(date: Date): string {
  const pad = (value: number, width = 2) => String(value).padStart(width, "0");
  const frac = pad(date.getUTCMilliseconds(), 3) + "0000";
  return (
    `${date.getUTCFullYear()}-${pad(date.getUTCMonth() + 1)}-${pad(date.getUTCDate())}` +
    `T${pad(date.getUTCHours())}:${pad(date.getUTCMinutes())}:${pad(date.getUTCSeconds())}.${frac}Z`
  );
}

export function nowIso(now: Date = new Date()): string {
  return formatUtcIso(now);
}

export function parseUtc(input: string | null | undefined): UtcStamp {
  if (input == null || !String(input).trim()) {
    return { ms: Number.NEGATIVE_INFINITY, sub: 0, ok: false };
  }
  const text = String(input).trim();
  const match = UTC_RE.exec(text);
  if (!match) {
    const parsed = Date.parse(text);
    if (Number.isNaN(parsed)) return { ms: Number.NEGATIVE_INFINITY, sub: 0, ok: false };
    return { ms: parsed, sub: 0, ok: true };
  }
  const frac = match[7] ?? "";
  const msPart = frac.slice(0, 3).padEnd(3, "0");
  const subPart = frac.slice(3, 7).padEnd(4, "0");
  const zone = match[8] && match[8].length > 0 ? match[8] : "Z";
  const base = `${match[1]}-${match[2]}-${match[3]}T${match[4]}:${match[5]}:${match[6]}.${msPart}${zone}`;
  const ms = Date.parse(base);
  if (Number.isNaN(ms)) return { ms: Number.NEGATIVE_INFINITY, sub: 0, ok: false };
  return { ms, sub: Number(subPart), ok: true };
}

export function compareUtc(a: string | null | undefined, b: string | null | undefined): number {
  const left = parseUtc(a);
  const right = parseUtc(b);
  if (left.ms !== right.ms) return left.ms < right.ms ? -1 : 1;
  if (left.sub !== right.sub) return left.sub < right.sub ? -1 : 1;
  return 0;
}

export function isNewer(a: string | null | undefined, b: string | null | undefined): boolean {
  return compareUtc(a, b) > 0;
}

/** PC 版 DateTimeOffset の default（0001-01-01）と、欠落・壊れた値。 */
export function isUnsetUpdatedAt(input: string | null | undefined): boolean {
  if (input == null || !String(input).trim()) return true;
  const text = String(input).trim();
  if (text.startsWith("0001-")) return true;
  return !parseUtc(text).ok;
}

export function olderThan(updatedAt: string | null | undefined, now: string, lifetimeMs: number): boolean {
  if (isUnsetUpdatedAt(updatedAt)) return parseUtc(now).ok;
  const updated = parseUtc(updatedAt);
  const current = parseUtc(now);
  if (!updated.ok || !current.ok) return false;
  return current.ms - updated.ms > lifetimeMs;
}

export function addMs(iso: string, deltaMs: number): string {
  const parsed = parseUtc(iso);
  return formatUtcIso(new Date(parsed.ms + deltaMs));
}

export const DAY_MS = 24 * 60 * 60 * 1000;
