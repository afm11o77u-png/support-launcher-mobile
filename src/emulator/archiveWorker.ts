import SevenZip from "7z-wasm";
import sevenZipWasmUrl from "7z-wasm/7zz.wasm?url";
import { unzipSync } from "fflate";
import {
  baseFileName,
  detectConsoleFromFileName,
  isBoxartFileName,
  type GameConsole,
} from "../domain/games";
import { WORKER_BATCH_ACK_TIMEOUT_MS } from "./asyncTimeout";
import { OPFS_PACK_TMP_DIR } from "./opfsSupport";
import { createOpfsSevenZipFs, openOpfsSyncHandle } from "./opfsSevenZipFs";
import { buildSevenZipStoreLayout, parseSevenZipSltList } from "./sevenZipList";

export type WorkerExtractKind = "rom-7z" | "boxart-zip" | "manual-zip";

export interface WorkerExtractRequest {
  kind: WorkerExtractKind;
  consoleId?: GameConsole;
  blob: Blob;
  opfsSessionId?: string;
  opfsStoreName?: string;
}

export interface ExtractedFileItem {
  console: GameConsole;
  fileName: string;
  buffer?: ArrayBuffer;
  blob?: Blob;
}

export type WorkerResponseMessage =
  | { type: "progress"; message: string; percent: number; indeterminate: boolean }
  | { type: "batch"; items: ExtractedFileItem[]; totalExtracted: number }
  | { type: "done"; totalExtracted: number }
  | { type: "error"; message: string };

export type WorkerInboundMessage = WorkerExtractRequest | { type: "batch-ack" };

const BATCH_SIZE = 8;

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

let ackWaiter: (() => void) | null = null;

function waitForBatchAck(): Promise<void> {
  return new Promise((resolve, reject) => {
    const timer = setTimeout(() => {
      ackWaiter = null;
      reject(new Error("展開結果の保存待ちがタイムアウトしました。"));
    }, WORKER_BATCH_ACK_TIMEOUT_MS);
    ackWaiter = () => {
      clearTimeout(timer);
      resolve();
    };
  });
}

async function emitBatch(items: ExtractedFileItem[], totalExtracted: number, transfer?: Transferable[]): Promise<void> {
  if (!items.length) return;
  post({ type: "batch", items, totalExtracted }, transfer);
  await waitForBatchAck();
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
      await emitBatch(batch, extracted, transfers);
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
    await emitBatch(batch, extracted, transfers);
  }
  post({ type: "done", totalExtracted: extracted });
}

function runSevenZip(sevenZip: { callMain(args: string[]): void }, args: string[]): void {
  try {
    sevenZip.callMain(args);
  } catch (error) {
    const status = error && typeof error === "object" && "status" in error ? Number((error as { status: number }).status) : NaN;
    if (status === 0) return;
    throw error;
  }
}

async function importRomItems(
  items: Array<{ fileName: string; blob?: Blob; bytes?: Uint8Array }>,
  consoleId: GameConsole,
): Promise<number> {
  let batch: ExtractedFileItem[] = [];
  let transfers: Transferable[] = [];
  let extracted = 0;
  for (let i = 0; i < items.length; i += 1) {
    const item = items[i];
    if (item.blob && item.blob.size > 0) {
      batch.push({ console: consoleId, fileName: item.fileName, blob: item.blob });
      extracted += 1;
    } else if (item.bytes && item.bytes.byteLength > 0) {
      const buffer = toArrayBuffer(item.bytes);
      batch.push({ console: consoleId, fileName: item.fileName, buffer });
      transfers.push(buffer);
      extracted += 1;
    }
    if (batch.length >= BATCH_SIZE) {
      await emitBatch(batch, extracted, transfers);
      batch = [];
      transfers = [];
      const pct = Math.round(((i + 1) / items.length) * 100);
      post({
        type: "progress",
        message: `ROM を取り込み中… (${extracted} 本)`,
        percent: pct,
        indeterminate: false,
      });
    }
  }
  if (batch.length > 0) await emitBatch(batch, extracted, transfers);
  return extracted;
}

async function extractSevenZFromOpfsStore(
  blob: Blob,
  consoleId: GameConsole,
  sessionId: string,
  storeName: string,
): Promise<void> {
  post({ type: "progress", message: "7z 展開エンジンを準備中…", percent: 0, indeterminate: true });
  const stderrLines: string[] = [];
  const stdoutLines: string[] = [];
  let emitExtractProgress = false;
  let extractedFiles = 0;
  const sevenZip = await SevenZip({
    locateFile: () => sevenZipWasmUrl,
    print: (line: string) => {
      stdoutLines.push(line);
      if (!emitExtractProgress) return;
      if (/^Extracting\s+/i.test(line) || /\.(sfc|smc)$/i.test(line)) {
        extractedFiles += 1;
        if (extractedFiles === 1 || extractedFiles % 20 === 0) {
          post({
            type: "progress",
            message: `7z アーカイブを展開中… (${extractedFiles} ファイル)`,
            percent: 0,
            indeterminate: true,
          });
        }
      }
    },
    printErr: (line: string) => {
      if (line && stderrLines.length < 20) stderrLines.push(line);
    },
  });

  const inDir = "/in";
  const outDir = "/out";
  sevenZip.FS.mkdir(inDir);
  sevenZip.FS.mkdir(outDir);
  const archiveName = "pack.7z";
  sevenZip.FS.mount(sevenZip.WORKERFS, { blobs: [{ name: archiveName, data: blob }] }, inDir);

  post({ type: "progress", message: "7z アーカイブを確認中…", percent: 0, indeterminate: true });
  stdoutLines.length = 0;
  runSevenZip(sevenZip, ["l", "-slt", `${inDir}/${archiveName}`]);
  post({ type: "progress", message: "展開結果の保存先を準備中…", percent: 0, indeterminate: true });
  const listed = parseSevenZipSltList(stdoutLines.join("\n"));
  if (!listed.length) {
    throw new Error(stderrLines.length ? `7z 展開に失敗しました: ${stderrLines.join(" / ")}` : "7z アーカイブの内容を読み取れませんでした。");
  }
  const layout = buildSevenZipStoreLayout(listed);
  const store = await openOpfsSyncHandle([OPFS_PACK_TMP_DIR, sessionId], storeName, layout.totalSize);
  try {
    const opfsFs = createOpfsSevenZipFs(sevenZip.FS as never, layout, store);
    sevenZip.FS.mount(opfsFs as never, {}, outDir);
    post({ type: "progress", message: "7z アーカイブを展開中…", percent: 0, indeterminate: true });
    emitExtractProgress = true;
    runSevenZip(sevenZip, ["x", `${inDir}/${archiveName}`, `-o${outDir}`, "-y"]);
  } finally {
    try {
      store.flush();
    } catch {
      /* ignore */
    }
    try {
      store.close();
    } catch {
      /* ignore */
    }
  }

  post({ type: "progress", message: "展開した ROM を読み出し中…", percent: 0, indeterminate: true });
  let dir = await navigator.storage.getDirectory();
  for (const part of [OPFS_PACK_TMP_DIR, sessionId]) {
    dir = await dir.getDirectoryHandle(part);
  }
  const storeFile = await (await dir.getFileHandle(storeName)).getFile();
  const romItems: Array<{ fileName: string; blob: Blob }> = [];
  for (const slot of layout.slots) {
    const fileName = baseFileName(slot.path);
    if (detectConsoleFromFileName(fileName) !== consoleId) continue;
    if (slot.size <= 0) continue;
    romItems.push({
      fileName,
      blob: storeFile.slice(slot.offset, slot.offset + slot.size),
    });
  }
  if (!romItems.length && stderrLines.length > 0) {
    throw new Error(`7z 展開に失敗しました: ${stderrLines.join(" / ")}`);
  }
  const extracted = await importRomItems(romItems, consoleId);
  try {
    await dir.removeEntry(storeName);
  } catch {
    /* ignore */
  }
  post({ type: "done", totalExtracted: extracted });
}

async function extractSevenZToMemory(blob: Blob, consoleId: GameConsole): Promise<void> {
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
  runSevenZip(sevenZip, ["x", `${inDir}/${archiveName}`, `-o${outDir}`, "-y"]);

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
      await emitBatch(batch, extracted, transfers);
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
  if (batch.length > 0) await emitBatch(batch, extracted, transfers);
  post({ type: "done", totalExtracted: extracted });
}

async function extractSevenZ(
  blob: Blob,
  consoleId: GameConsole,
  opfsSessionId?: string,
  opfsStoreName?: string,
): Promise<void> {
  if (opfsSessionId && opfsStoreName && typeof navigator.storage?.getDirectory === "function") {
    try {
      await extractSevenZFromOpfsStore(blob, consoleId, opfsSessionId, opfsStoreName);
      return;
    } catch (error) {
      const msg = error instanceof Error ? error.message : String(error ?? "");
      if (consoleId === "sfc") {
        throw error instanceof Error ? error : new Error(msg || "SFC パックの展開に失敗しました。");
      }
      if (/同期書き込みを利用できません|createSyncAccessHandle|OPFS|タイムアウト/i.test(msg)) {
        await extractSevenZToMemory(blob, consoleId);
        return;
      }
      throw error;
    }
  }
  if (consoleId === "sfc") {
    throw new Error("SFC パックの展開には OPFS が必要です。保存領域を使えないため中止しました。");
  }
  await extractSevenZToMemory(blob, consoleId);
}

self.addEventListener("message", (event: MessageEvent<WorkerInboundMessage>) => {
  const req = event.data;
  if (req && typeof req === "object" && "type" in req && req.type === "batch-ack") {
    const waiter = ackWaiter;
    ackWaiter = null;
    waiter?.();
    return;
  }
  void (async () => {
    try {
      const extractReq = req as WorkerExtractRequest;
      if (extractReq.kind === "rom-7z") {
        if (!extractReq.consoleId) throw new Error("対象機種が指定されていません。");
        await extractSevenZ(extractReq.blob, extractReq.consoleId, extractReq.opfsSessionId, extractReq.opfsStoreName);
      } else if (extractReq.kind === "boxart-zip") {
        await extractZip(extractReq.blob, "boxart-zip", extractReq.consoleId);
      } else if (extractReq.kind === "manual-zip") {
        await extractZip(extractReq.blob, "manual-zip");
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
