import SevenZip from "7z-wasm";
import sevenZipWasmUrl from "7z-wasm/7zz.wasm?url";
import { unzipSync } from "fflate";
import {
  baseFileName,
  detectConsoleFromFileName,
  isBoxartFileName,
  type GameConsole,
} from "../domain/games";

export type WorkerExtractKind = "rom-7z" | "boxart-zip" | "manual-zip";

export interface WorkerExtractRequest {
  kind: WorkerExtractKind;
  consoleId?: GameConsole;
  blob: Blob;
}

export interface ExtractedFileItem {
  console: GameConsole;
  fileName: string;
  buffer: ArrayBuffer;
}

export type WorkerResponseMessage =
  | { type: "progress"; message: string; percent: number; indeterminate: boolean }
  | { type: "batch"; items: ExtractedFileItem[]; totalExtracted: number }
  | { type: "done"; totalExtracted: number }
  | { type: "error"; message: string };

const BATCH_SIZE = 40;

function post(msg: WorkerResponseMessage, transfer?: Transferable[]): void {
  if (transfer && transfer.length > 0) {
    self.postMessage(msg, { transfer });
  } else {
    self.postMessage(msg);
  }
}

function toArrayBuffer(bytes: Uint8Array): ArrayBuffer {
  const copy = new Uint8Array(bytes.byteLength);
  copy.set(bytes);
  return copy.buffer;
}

async function extractZip(
  blob: Blob,
  kind: "boxart-zip" | "manual-zip",
  consoleId?: GameConsole,
): Promise<void> {
  post({ type: "progress", message: "ZIP を読み込み中…", percent: 0, indeterminate: true });
  const raw = new Uint8Array(await blob.arrayBuffer());
  post({ type: "progress", message: "ZIP を展開中…", percent: 0, indeterminate: true });
  const entries = unzipSync(raw);
  const keys = Object.keys(entries);
  const total = keys.length;

  let batch: ExtractedFileItem[] = [];
  let transfers: Transferable[] = [];
  let extracted = 0;

  for (let i = 0; i < keys.length; i += 1) {
    const entryPath = keys[i];
    if (entryPath.endsWith("/")) continue;
    const fileName = baseFileName(entryPath);
    if (!fileName || fileName.startsWith(".") || entryPath.includes("__MACOSX/")) continue;

    let targetConsole: GameConsole | null = null;
    if (kind === "boxart-zip") {
      if (!consoleId || !isBoxartFileName(fileName)) continue;
      targetConsole = consoleId;
    } else {
      targetConsole = detectConsoleFromFileName(fileName);
      if (!targetConsole) continue;
    }

    const bytes = entries[entryPath];
    if (!bytes || bytes.byteLength === 0) continue;
    const buffer = toArrayBuffer(bytes);
    batch.push({ console: targetConsole, fileName, buffer });
    transfers.push(buffer);
    extracted += 1;

    if (batch.length >= BATCH_SIZE) {
      post({ type: "batch", items: batch, totalExtracted: extracted }, transfers);
      batch = [];
      transfers = [];
      const pct = total > 0 ? Math.round(((i + 1) / total) * 100) : 0;
      post({
        type: "progress",
        message: `展開中… (${extracted} ファイル)`,
        percent: pct,
        indeterminate: false,
      });
    }
  }

  if (batch.length > 0) {
    post({ type: "batch", items: batch, totalExtracted: extracted }, transfers);
  }
  post({ type: "done", totalExtracted: extracted });
}

async function extractSevenZ(blob: Blob, consoleId: GameConsole): Promise<void> {
  post({ type: "progress", message: "7z 展開エンジンを準備中…", percent: 0, indeterminate: true });

  const stderrLines: string[] = [];
  const sevenZip = await SevenZip({
    locateFile: () => sevenZipWasmUrl,
    print: () => undefined,
    printErr: (line: string) => {
      if (line && stderrLines.length < 20) stderrLines.push(line);
    },
  });

  const inDir = "/in";
  const outDir = "/out";
  sevenZip.FS.mkdir(inDir);
  sevenZip.FS.mkdir(outDir);

  const archiveName = "pack.7z";
  sevenZip.FS.mount(
    sevenZip.WORKERFS,
    { blobs: [{ name: archiveName, data: blob }] },
    inDir,
  );

  post({ type: "progress", message: "7z アーカイブを展開中…", percent: 0, indeterminate: true });
  sevenZip.callMain(["x", `${inDir}/${archiveName}`, `-o${outDir}`, "-y"]);

  const filePaths: string[] = [];
  const walk = (dir: string): void => {
    const names = sevenZip.FS.readdir(dir);
    for (const name of names) {
      if (name === "." || name === "..") continue;
      const full = `${dir}/${name}`;
      const stat = sevenZip.FS.stat(full);
      if (sevenZip.FS.isDir(stat.mode)) {
        walk(full);
      } else if (sevenZip.FS.isFile(stat.mode)) {
        filePaths.push(full);
      }
    }
  };
  walk(outDir);

  if (filePaths.length === 0 && stderrLines.length > 0) {
    throw new Error(`7z 展開に失敗しました: ${stderrLines.join(" / ")}`);
  }

  let batch: ExtractedFileItem[] = [];
  let transfers: Transferable[] = [];
  let extracted = 0;

  for (let i = 0; i < filePaths.length; i += 1) {
    const full = filePaths[i];
    const fileName = baseFileName(full);
    const detected = detectConsoleFromFileName(fileName);
    if (detected === consoleId) {
      const bytes = sevenZip.FS.readFile(full) as Uint8Array;
      if (bytes.byteLength > 0) {
        const buffer = toArrayBuffer(bytes);
        batch.push({ console: consoleId, fileName, buffer });
        transfers.push(buffer);
        extracted += 1;
      }
    }
    try {
      sevenZip.FS.unlink(full);
    } catch {
      /* ignore cleanup error */
    }

    if (batch.length >= BATCH_SIZE) {
      post({ type: "batch", items: batch, totalExtracted: extracted }, transfers);
      batch = [];
      transfers = [];
      const pct = Math.round(((i + 1) / filePaths.length) * 100);
      post({
        type: "progress",
        message: `ROM を取り込み中… (${extracted} 本)`,
        percent: pct,
        indeterminate: false,
      });
    }
  }

  if (batch.length > 0) {
    post({ type: "batch", items: batch, totalExtracted: extracted }, transfers);
  }
  post({ type: "done", totalExtracted: extracted });
}

self.addEventListener("message", (event: MessageEvent<WorkerExtractRequest>) => {
  const req = event.data;
  void (async () => {
    try {
      if (req.kind === "rom-7z") {
        if (!req.consoleId) throw new Error("対象機種が指定されていません。");
        await extractSevenZ(req.blob, req.consoleId);
      } else if (req.kind === "boxart-zip") {
        await extractZip(req.blob, "boxart-zip", req.consoleId);
      } else if (req.kind === "manual-zip") {
        await extractZip(req.blob, "manual-zip");
      } else {
        throw new Error("未対応の展開形式です。");
      }
    } catch (error) {
      const rawMsg = error instanceof Error ? error.message : String(error ?? "不明なエラー");
      const isOom =
        /out of memory|memory|allocation|oom|rangeerror|array buffer/i.test(rawMsg) ||
        error instanceof RangeError;
      const friendly = isOom
        ? "ブラウザのメモリ上限に達したため展開できませんでした。大容量の SFC パックは iPhone / iPad の Safari ではメモリ制限にかかる場合があります。「ROMファイルを追加」から個別の ROM ファイルを追加してご利用ください。"
        : rawMsg;
      post({ type: "error", message: friendly });
    }
  })();
});
