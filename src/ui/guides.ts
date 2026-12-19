import {
  BLOCK_BODY,
  BLOCK_CALLOUT,
  BLOCK_HEADING1,
  BLOCK_HEADING2,
  BLOCK_IMAGE,
  BLOCK_LABEL,
  CALLOUT_TIP,
  CALLOUT_WARN,
  blockPlainText,
  lookupGuideImage,
  type GuideDocumentFile,
  type GuideIndexEntry,
  type GuideMark,
} from "../domain/guides";
import { clear, h } from "./dom";

export interface GuidesHandle {
  setEntries(entries: GuideIndexEntry[]): void;
  showDocument(document: GuideDocumentFile | null, error?: string): void;
  onOpen(listener: (entry: GuideIndexEntry) => void): void;
}

export function mountGuides(root: HTMLElement): GuidesHandle {
  let entries: GuideIndexEntry[] = [];
  let listener: (entry: GuideIndexEntry) => void = () => undefined;
  const listView = h("div", { class: "stack" });
  const article = h("article", { class: "stack", hidden: true });
  root.append(listView, article);

  function renderList(): void {
    clear(listView);
    listView.append(h("p", { class: "muted", text: "手順書は PC からの閲覧専用です。この端末では保存しません。" }));
    if (!entries.length) {
      listView.append(h("p", { class: "empty", text: "手順書はまだありません。PC版で同期するとここに表示されます。" }));
      return;
    }
    for (const entry of entries) {
      const button = h("button", { class: "guide-card", type: "button" });
      const body = h("div", { class: "grow" });
      body.append(h("strong", { text: entry.title || "無題の手順書" }));
      if (entry.updatedAt) body.append(h("div", { class: "muted", text: entry.updatedAt }));
      button.append(body);
      button.addEventListener("click", () => listener(entry));
      listView.append(button);
    }
  }

  function showDocument(document: GuideDocumentFile | null, error?: string): void {
    clear(article);
    const back = h("button", { class: "ghost", type: "button", text: "一覧へ" });
    back.addEventListener("click", () => {
      article.hidden = true;
      listView.hidden = false;
    });
    article.append(back);
    if (!document) {
      article.append(h("p", { class: "banner", text: error || "手順書を表示できません。" }));
    } else {
      article.append(h("h2", { class: "g-h1", text: document.document.title || "無題の手順書" }));
      const page = document.document.page;
      const contentWidth = Math.max(10, page.widthMm - page.marginLeftMm - page.marginRightMm);
      for (const block of document.document.blocks) {
        if (block.pageBreakBefore) article.append(h("hr", { class: "page-break" }));
        article.append(renderBlock(block, document.images, contentWidth));
      }
    }
    listView.hidden = true;
    article.hidden = false;
    article.scrollIntoView({ block: "start" });
  }

  renderList();
  return {
    setEntries(next) {
      entries = [...next];
      renderList();
    },
    showDocument,
    onOpen(next) {
      listener = next;
    },
  };
}

function renderBlock(block: GuideDocumentFile["document"]["blocks"][number], images: Record<string, string>, contentWidth: number): HTMLElement {
  if (block.type === BLOCK_HEADING1) return h("h2", { class: "g-h1", text: block.text });
  if (block.type === BLOCK_HEADING2) return h("h3", { class: "g-h2", text: block.text });
  if (block.type === BLOCK_LABEL) {
    const label = h("div", { class: "g-label", text: block.text });
    if (block.color) label.style.color = block.color;
    if (block.fillColor) label.style.background = block.fillColor;
    return label;
  }
  if (block.type === BLOCK_IMAGE) return renderImages(block, images, contentWidth);
  if (block.type === BLOCK_CALLOUT) {
    const kind = block.callout === CALLOUT_TIP ? "tip" : block.callout === CALLOUT_WARN ? "warn" : "note";
    const node = h("div", { class: `g-callout ${kind}` });
    appendRichText(node, block);
    return node;
  }
  const body = h("div", { class: "g-body" });
  if (block.bold) body.style.fontWeight = "700";
  appendRichText(body, block);
  return body;
}

function appendRichText(node: HTMLElement, block: GuideDocumentFile["document"]["blocks"][number]): void {
  if (block.type === BLOCK_BODY && block.spans.length > 0) {
    for (const span of block.spans) {
      const part = h("span", { text: span.text });
      if (span.bold) part.style.fontWeight = "700";
      if (span.color) part.style.color = span.color;
      node.append(part);
    }
    return;
  }
  node.textContent = blockPlainText(block);
}

function renderImages(block: GuideDocumentFile["document"]["blocks"][number], images: Record<string, string>, contentWidth: number): HTMLElement {
  const row = h("div", { class: "g-images" });
  if (block.text) row.append(h("div", { class: "g-body", text: block.text }));
  for (const image of block.images) {
    const figure = h("figure", { class: "g-figure" });
    if (image.widthMm > 0) figure.style.flexBasis = `${Math.max(30, Math.min(100, (image.widthMm / contentWidth) * 100))}%`;
    const img = h("img", { attrs: { alt: "" } });
    const src = lookupGuideImage(images, image.src);
    applyImageSrc(img, src);
    figure.append(img);
    if (image.marks.length) figure.append(renderMarks(image.marks));
    row.append(figure);
  }
  return row;
}

function applyImageSrc(img: HTMLImageElement, src: string | null): void {
  if (!src) return;
  if (src.startsWith("data:image/") || src.startsWith("https://")) img.src = src;
}

function renderMarks(marks: GuideMark[]): SVGSVGElement {
  const svg = document.createElementNS("http://www.w3.org/2000/svg", "svg");
  svg.setAttribute("viewBox", "0 0 1 1");
  svg.setAttribute("preserveAspectRatio", "none");
  svg.classList.add("marks");
  for (const mark of marks) {
    const color = mark.color || "#e7b008";
    const x = Math.min(mark.x, mark.x2);
    const y = Math.min(mark.y, mark.y2);
    const w = Math.abs(mark.x2 - mark.x);
    const h = Math.abs(mark.y2 - mark.y);
    if (mark.kind === 1 || mark.kind === 4 || mark.kind === 5) {
      const rect = document.createElementNS("http://www.w3.org/2000/svg", "rect");
      rect.setAttribute("x", String(x));
      rect.setAttribute("y", String(y));
      rect.setAttribute("width", String(w));
      rect.setAttribute("height", String(h));
      rect.setAttribute("fill", mark.kind === 1 ? "none" : "rgba(0,0,0,0.25)");
      rect.setAttribute("stroke", color);
      rect.setAttribute("stroke-width", "0.012");
      svg.append(rect);
    } else if (mark.kind === 2) {
      const ellipse = document.createElementNS("http://www.w3.org/2000/svg", "ellipse");
      ellipse.setAttribute("cx", String(x + w / 2));
      ellipse.setAttribute("cy", String(y + h / 2));
      ellipse.setAttribute("rx", String(w / 2));
      ellipse.setAttribute("ry", String(h / 2));
      ellipse.setAttribute("fill", "none");
      ellipse.setAttribute("stroke", color);
      ellipse.setAttribute("stroke-width", "0.012");
      svg.append(ellipse);
    } else if (mark.kind === 0) {
      const line = document.createElementNS("http://www.w3.org/2000/svg", "line");
      line.setAttribute("x1", String(mark.x));
      line.setAttribute("y1", String(mark.y));
      line.setAttribute("x2", String(mark.x2));
      line.setAttribute("y2", String(mark.y2));
      line.setAttribute("stroke", color);
      line.setAttribute("stroke-width", "0.012");
      svg.append(line);
    } else if ((mark.kind === 6 || mark.kind === 7) && mark.points && mark.points.length > 1) {
      const poly = document.createElementNS("http://www.w3.org/2000/svg", "polyline");
      poly.setAttribute("points", mark.points.map((point) => `${point.x},${point.y}`).join(" "));
      poly.setAttribute("fill", "none");
      poly.setAttribute("stroke", color);
      poly.setAttribute("stroke-width", mark.kind === 7 ? "0.03" : "0.012");
      poly.setAttribute("stroke-linecap", "round");
      svg.append(poly);
    }
    if (mark.text) {
      const text = document.createElementNS("http://www.w3.org/2000/svg", "text");
      text.setAttribute("x", String(mark.x));
      text.setAttribute("y", String(mark.y));
      text.setAttribute("fill", color);
      text.setAttribute("font-size", "0.06");
      text.textContent = mark.text;
      svg.append(text);
    }
    if (mark.imageBase64) {
      const overlay = document.createElementNS("http://www.w3.org/2000/svg", "image");
      const href = mark.imageBase64.startsWith("data:image/") ? mark.imageBase64 : `data:image/png;base64,${mark.imageBase64}`;
      overlay.setAttribute("href", href);
      overlay.setAttribute("x", String(mark.x));
      overlay.setAttribute("y", String(mark.y));
      overlay.setAttribute("width", String(w || 0.2));
      overlay.setAttribute("height", String(h || 0.2));
      svg.append(overlay);
    }
  }
  return svg;
}
