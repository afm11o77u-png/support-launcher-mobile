import { isRecord, num, parseJson, str } from "./records";

export interface GuideIndexEntry {
  id: string;
  title: string;
  order: number;
  updatedAt: string;
  fileName: string;
}

export interface GuideSpan {
  text: string;
  bold: boolean;
  color?: string;
}

export interface GuideMark {
  kind: number;
  x: number;
  y: number;
  x2: number;
  y2: number;
  text?: string;
  color?: string;
  thickness: number;
  points?: { x: number; y: number }[];
  imageBase64?: string;
}

export interface GuideImage {
  id: string;
  src: string;
  widthMm: number;
  pixelWidth: number;
  pixelHeight: number;
  marks: GuideMark[];
}

export interface GuideBlock {
  id: string;
  type: number;
  text: string;
  bold: boolean;
  pageBreakBefore: boolean;
  callout: number;
  color?: string;
  fillColor?: string;
  spans: GuideSpan[];
  images: GuideImage[];
}

export interface GuideDocumentFile {
  schemaVersion: number;
  id: string;
  updatedAt: string;
  document: {
    format: string;
    version: number;
    title: string;
    page: {
      widthMm: number;
      heightMm: number;
      marginTopMm: number;
      marginRightMm: number;
      marginBottomMm: number;
      marginLeftMm: number;
    };
    blocks: GuideBlock[];
  };
  images: Record<string, string>;
}

export const BLOCK_HEADING1 = 0;
export const BLOCK_HEADING2 = 1;
export const BLOCK_LABEL = 2;
export const BLOCK_BODY = 3;
export const BLOCK_IMAGE = 4;
export const BLOCK_CALLOUT = 5;

export const CALLOUT_NOTE = 0;
export const CALLOUT_TIP = 1;
export const CALLOUT_WARN = 2;

const BLOCK_NAMES: Record<string, number> = {
  heading1: BLOCK_HEADING1,
  heading2: BLOCK_HEADING2,
  label: BLOCK_LABEL,
  body: BLOCK_BODY,
  imagerow: BLOCK_IMAGE,
  callout: BLOCK_CALLOUT,
};

const CALLOUT_NAMES: Record<string, number> = {
  note: CALLOUT_NOTE,
  tip: CALLOUT_TIP,
  warn: CALLOUT_WARN,
};

export function coerceBlockType(value: unknown): number {
  if (typeof value === "number" && Number.isFinite(value)) return value;
  if (typeof value === "string") {
    const named = BLOCK_NAMES[value.trim().toLowerCase()];
    if (named != null) return named;
    const parsed = Number(value);
    if (Number.isFinite(parsed)) return parsed;
  }
  return BLOCK_BODY;
}

export function coerceCallout(value: unknown): number {
  if (typeof value === "number" && Number.isFinite(value)) return value;
  if (typeof value === "string") {
    const named = CALLOUT_NAMES[value.trim().toLowerCase()];
    if (named != null) return named;
    const parsed = Number(value);
    if (Number.isFinite(parsed)) return parsed;
  }
  return CALLOUT_NOTE;
}

export function safeColor(value: unknown): string | undefined {
  if (typeof value !== "string") return undefined;
  return /^#[0-9a-fA-F]{3,8}$/.test(value.trim()) ? value.trim() : undefined;
}

export function parseGuideIndex(json: string): { ok: true; guides: GuideIndexEntry[] } | { ok: false; error: string } {
  try {
    const data = parseJson(json);
    if (!isRecord(data) || !Array.isArray(data.guides)) return { ok: false, error: "guides/index.json の形式が違います" };
    const guides: GuideIndexEntry[] = [];
    for (const raw of data.guides) {
      if (!isRecord(raw)) continue;
      const id = str(raw.id).trim();
      if (!id) continue;
      guides.push({
        id,
        title: str(raw.title) || "無題の手順書",
        order: num(raw.order),
        updatedAt: str(raw.updatedAt),
        fileName: str(raw.fileName) || `${id}.json`,
      });
    }
    guides.sort((a, b) => a.order - b.order || a.title.localeCompare(b.title, "ja"));
    return { ok: true, guides };
  } catch {
    return { ok: false, error: "guides/index.json を読めません" };
  }
}

function asMark(raw: unknown): GuideMark | null {
  if (!isRecord(raw)) return null;
  const points = Array.isArray(raw.points)
    ? raw.points
        .filter(isRecord)
        .map((point) => ({ x: num(point.x), y: num(point.y) }))
    : undefined;
  return {
    kind: num(raw.kind),
    x: num(raw.x),
    y: num(raw.y),
    x2: num(raw.x2),
    y2: num(raw.y2),
    text: raw.text == null ? undefined : str(raw.text),
    color: safeColor(raw.color),
    thickness: num(raw.thickness, 2),
    points,
    imageBase64: safeImageBase64(raw.imageBase64),
  };
}

function safeImageBase64(value: unknown): string | undefined {
  if (typeof value !== "string" || value.length === 0 || value.length > 2_000_000) return undefined;
  if (value.startsWith("data:image/")) return value;
  if (/^[A-Za-z0-9+/=\s]+$/.test(value)) return value.replace(/\s/g, "");
  return undefined;
}

function asImage(raw: unknown): GuideImage | null {
  if (!isRecord(raw)) return null;
  return {
    id: str(raw.id),
    src: str(raw.src),
    widthMm: num(raw.widthMm),
    pixelWidth: num(raw.pixelWidth),
    pixelHeight: num(raw.pixelHeight),
    marks: Array.isArray(raw.marks) ? raw.marks.map(asMark).filter((mark): mark is GuideMark => !!mark) : [],
  };
}

function asBlock(raw: unknown): GuideBlock | null {
  if (!isRecord(raw)) return null;
  const spans = Array.isArray(raw.spans)
    ? raw.spans.filter(isRecord).map((span) => ({
        text: str(span.text),
        bold: span.bold === true,
        color: safeColor(span.color),
      }))
    : [];
  return {
    id: str(raw.id),
    type: coerceBlockType(raw.type),
    text: str(raw.text),
    bold: raw.bold === true,
    pageBreakBefore: raw.pageBreakBefore === true,
    callout: coerceCallout(raw.callout),
    color: safeColor(raw.color),
    fillColor: safeColor(raw.fillColor),
    spans,
    images: Array.isArray(raw.images) ? raw.images.map(asImage).filter((image): image is GuideImage => !!image) : [],
  };
}

export function parseGuideDocument(json: string): { ok: true; document: GuideDocumentFile } | { ok: false; error: string } {
  try {
    const data = parseJson(json);
    if (!isRecord(data) || !isRecord(data.document)) return { ok: false, error: "手順書の形式が違います" };
    const doc = data.document;
    const page = isRecord(doc.page) ? doc.page : {};
    const images: Record<string, string> = {};
    if (isRecord(data.images)) {
      for (const [key, value] of Object.entries(data.images)) {
        if (typeof value === "string") images[key] = value;
      }
    }
    const blocks = Array.isArray(doc.blocks) ? doc.blocks.map(asBlock).filter((block): block is GuideBlock => !!block) : [];
    return {
      ok: true,
      document: {
        schemaVersion: num(data.schemaVersion, 1),
        id: str(data.id),
        updatedAt: str(data.updatedAt),
        document: {
          format: str(doc.format) || "support-launcher-guide",
          version: num(doc.version, 1),
          title: str(doc.title) || "無題の手順書",
          page: {
            widthMm: num(page.widthMm, 210),
            heightMm: num(page.heightMm, 297),
            marginTopMm: num(page.marginTopMm, 12),
            marginRightMm: num(page.marginRightMm, 12),
            marginBottomMm: num(page.marginBottomMm, 14),
            marginLeftMm: num(page.marginLeftMm, 12),
          },
          blocks,
        },
        images,
      },
    };
  } catch {
    return { ok: false, error: "手順書を読めません" };
  }
}

export function lookupGuideImage(images: Record<string, string>, src: string): string | null {
  if (!src) return null;
  if (src.startsWith("data:image/")) return src;
  if (images[src]) return images[src];
  const lower = src.toLowerCase();
  for (const [key, value] of Object.entries(images)) {
    if (key.toLowerCase() === lower) return value;
  }
  const file = src.split("/").pop()?.toLowerCase();
  if (file) {
    for (const [key, value] of Object.entries(images)) {
      if (key.toLowerCase().endsWith("/" + file) || key.toLowerCase() === file) return value;
    }
  }
  return null;
}

export function blockPlainText(block: GuideBlock): string {
  if (block.type === BLOCK_BODY && block.spans.length > 0) return block.spans.map((span) => span.text).join("");
  return block.text;
}
