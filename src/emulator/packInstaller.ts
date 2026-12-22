import { LATEST_JSON_FILE_ID } from "../domain/constants";
import {
  baseFileName,
  detectConsoleFromFileName,
  fileExtension,
  parseLatestRomPackJson,
  type EmulatorProgress,
  type GameConsole,
  type RomPackCatalog,
} from "../domain/games";
import { DriveApiError, type DriveSession } from "../drive/client";
import type {
  ExtractedFileItem,
  WorkerExtractKind,
  WorkerExtractRequest,
  WorkerResponseMessage,
} from "./archiveWorker";
import {
  EXTRACT_STALL_TIMEOUT_MS,
  OPFS_PREP_TIMEOUT_MS,
  WORKER_START_TIMEOUT_MS,
  allowMemoryPackFallback,
  errorMessage,
  withTimeout,
} from "./asyncTimeout";
import { discardPackSession, downloadAndVerifyPackFile } from "./packDownload";
import { createOpfsPackSession, isOpfsAvailable } from "./opfsSupport";
import type { WebGamesLibraryDb } from "./webLibraryDb";

function consoleLabel(consoleId: GameConsole): string {
  return consoleId === "fc" ? "FC (ファミコン)" : "SFC (スーパーファミコン)";
}

function formatMb(bytes: number): string {
  return `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
}

function isMemoryError(error: unknown): boolean {
  if (error instanceof RangeError) return true;
  const msg = error instanceof Error ? error.message : String(error ?? "");
  return /out of memory|memory|allocation|oom|array buffer|quota/i.test(msg);
}

function friendlyInstallError(consoleId: GameConsole, error: unknown): string {
  if (error instanceof DriveApiError) return error.message;
  if (isMemoryError(error)) {
    return consoleId === "sfc"
      ? "SFC パック（約 1.15GB）の処理中にブラウザのメモリまたは容量制限に達しました。空き容量を確認してもう一度お試しください。"
      : "ブラウザのメモリまたは保存容量が不足しているため導入できませんでした。空き容量を確認してもう一度お試しください。";
  }
  if (error instanceof Error && error.message) return error.message;
  return "パックの導入に失敗しました。";
}

class CancelledError extends Error {
  constructor() {
    super("キャンセルしました。");
  }
}

async function itemBlob(item: ExtractedFileItem, mime?: string): Promise<Blob> {
  if (item.blob) {
    const bytes = await item.blob.arrayBuffer();
    return new Blob([bytes], mime ? { type: mime } : undefined);
  }
  if (item.buffer) return new Blob([item.buffer], mime ? { type: mime } : undefined);
  return new Blob([]);
}

export class WebRomPackInstaller {
  private abortController: AbortController | null = null;
  private activeWorker: Worker | null = null;
  private activeExtractFail: ((error: Error) => void) | null = null;
  private cancelled = false;
  private opfsSessionId: string | null = null;

  constructor(private readonly db: WebGamesLibraryDb) {}

  cancel(): void {
    this.cancelled = true;
    this.abortController?.abort();
    this.abortController = null;
    this.activeExtractFail?.(new CancelledError());
    this.activeExtractFail = null;
    if (this.activeWorker) {
      this.activeWorker.terminate();
      this.activeWorker = null;
    }
  }

  private ensureNotCancelled(): void {
    if (this.cancelled) throw new CancelledError();
  }

  private runExtractWorker(
    req: WorkerExtractRequest,
    onBatch: (items: ExtractedFileItem[]) => Promise<void>,
    onProgress: (message: string, percent: number, indeterminate: boolean) => void,
  ): Promise<number> {
    this.ensureNotCancelled();
    return new Promise((resolve, reject) => {
      const worker = new Worker(new URL("./archiveWorker.ts", import.meta.url), {
        type: "module",
      });
      this.activeWorker = worker;

      let writeChain: Promise<void> = Promise.resolve();
      let settled = false;
      let stallTimer: ReturnType<typeof setTimeout> | null = null;
      let startTimer: ReturnType<typeof setTimeout> | null = setTimeout(() => {
        fail(new Error("アーカイブ展開ワーカーの起動がタイムアウトしました。"));
      }, WORKER_START_TIMEOUT_MS);

      const clearTimers = () => {
        if (startTimer) {
          clearTimeout(startTimer);
          startTimer = null;
        }
        if (stallTimer) {
          clearTimeout(stallTimer);
          stallTimer = null;
        }
      };

      const bumpStallTimer = () => {
        if (stallTimer) clearTimeout(stallTimer);
        stallTimer = setTimeout(() => {
          fail(new Error("展開処理が止まったため中止しました。保存や展開の返事がありません。"));
        }, EXTRACT_STALL_TIMEOUT_MS);
      };

      const cleanup = () => {
        clearTimers();
        if (this.activeWorker === worker) this.activeWorker = null;
        worker.terminate();
      };

      const fail = (err: Error) => {
        if (settled) return;
        settled = true;
        if (this.activeExtractFail === fail) this.activeExtractFail = null;
        cleanup();
        reject(err);
      };
      this.activeExtractFail = fail;

      worker.onerror = (event) => {
        fail(new Error(event.message || "アーカイブ展開ワーカーでエラーが発生しました。"));
      };

      worker.onmessage = (event: MessageEvent<WorkerResponseMessage>) => {
        if (startTimer) {
          clearTimeout(startTimer);
          startTimer = null;
        }
        bumpStallTimer();
        if (this.cancelled) {
          fail(new CancelledError());
          return;
        }
        const msg = event.data;
        if (msg.type === "progress") {
          onProgress(msg.message, msg.percent, msg.indeterminate);
        } else if (msg.type === "batch") {
          writeChain = writeChain.then(async () => {
            if (this.cancelled) throw new CancelledError();
            await onBatch(msg.items);
            worker.postMessage({ type: "batch-ack" });
          });
          writeChain.catch((err: unknown) => {
            fail(err instanceof Error ? err : new Error(String(err)));
          });
        } else if (msg.type === "done") {
          void writeChain
            .then(() => {
              if (settled) return;
              settled = true;
              if (this.activeExtractFail === fail) this.activeExtractFail = null;
              cleanup();
              resolve(msg.totalExtracted);
            })
            .catch((err: unknown) => {
              fail(err instanceof Error ? err : new Error(String(err)));
            });
        } else if (msg.type === "error") {
          fail(new Error(msg.message));
        }
      };

      worker.postMessage(req);
    });
  }

  async fetchCatalog(drive: DriveSession, signal: AbortSignal): Promise<RomPackCatalog> {
    const jsonText = await drive.readFileTextById(LATEST_JSON_FILE_ID, signal);
    return parseLatestRomPackJson(jsonText);
  }

  async installConsolePack(
    consoleId: GameConsole,
    drive: DriveSession,
    onProgress: (progress: EmulatorProgress) => void,
  ): Promise<void> {
    this.cancelled = false;
    this.abortController = new AbortController();
    const signal = this.abortController.signal;
    const label = consoleLabel(consoleId);
    let packTouched = false;

    const emit = (patch: Partial<EmulatorProgress> & { phase: string; message: string }) => {
      onProgress({
        console: consoleId,
        percent: 0,
        indeterminate: false,
        active: true,
        ...patch,
      });
    };

    try {
      emit({
        phase: "manifest",
        message: `${label} の最新パック情報を確認中…`,
        indeterminate: true,
      });
      const catalog = await this.fetchCatalog(drive, signal);
      this.ensureNotCancelled();

      emit({
        phase: "prepare-storage",
        message: "保存の準備中…",
        percent: 0,
        indeterminate: true,
      });

      if (isOpfsAvailable()) {
        try {
          this.opfsSessionId = await withTimeout(
            createOpfsPackSession(),
            OPFS_PREP_TIMEOUT_MS,
            "保存領域（OPFS）の準備がタイムアウトしました。",
          );
        } catch (error) {
          this.opfsSessionId = null;
          if (consoleId === "sfc") {
            throw new Error(
              `SFC パック用の保存領域を準備できませんでした。${errorMessage(error, "OPFS を利用できません。")}`,
            );
          }
        }
      } else if (consoleId === "sfc") {
        throw new Error("このブラウザでは保存領域（OPFS）を利用できないため、SFC パックを導入できません。");
      }

      const romEntry = consoleId === "fc" ? catalog.fcRom : catalog.sfcRom;
      const boxartEntry = consoleId === "fc" ? catalog.fcBoxart : catalog.sfcBoxart;

      if (consoleId === "sfc" && !this.opfsSessionId) {
        throw new Error("SFC パック用の保存領域を準備できませんでした。");
      }
      if (!allowMemoryPackFallback(romEntry.size) && !this.opfsSessionId) {
        throw new Error("大容量パック用の保存領域を準備できませんでした。");
      }

      emit({
        phase: "download-rom",
        message: "保存の準備中…",
        percent: 0,
        indeterminate: true,
      });
      const romPack = await downloadAndVerifyPackFile({
        drive,
        fileId: romEntry.fileId,
        expectedSha256: romEntry.sha256,
        expectedSize: romEntry.size,
        sessionId: this.opfsSessionId,
        fileName: romEntry.fileName || `${consoleId}-roms-pack.7z`,
        signal,
        onStatus: (message) => {
          emit({
            phase: "download-rom",
            message: `${consoleId.toUpperCase()} ROM: ${message}`,
            percent: 0,
            indeterminate: true,
          });
        },
        onProgress: ({ loaded, total }) => {
          const pct = total > 0 ? Math.min(100, Math.round((loaded / total) * 100)) : 0;
          emit({
            phase: "download-rom",
            message:
              total > 0
                ? `${consoleId.toUpperCase()} ROM パックをダウンロード中… (${formatMb(loaded)} / ${formatMb(total)})`
                : `${consoleId.toUpperCase()} ROM パックをダウンロード中… (${formatMb(loaded)})`,
            percent: pct,
            indeterminate: total <= 0,
          });
        },
      });
      this.ensureNotCancelled();

      emit({
        phase: "download-boxart",
        message: "保存の準備中…",
        percent: 0,
        indeterminate: true,
      });
      const artPack = await downloadAndVerifyPackFile({
        drive,
        fileId: boxartEntry.fileId,
        expectedSha256: boxartEntry.sha256,
        expectedSize: boxartEntry.size,
        sessionId: this.opfsSessionId,
        fileName: boxartEntry.fileName || `${consoleId}-boxarts-pack.zip`,
        signal,
        onStatus: (message) => {
          emit({
            phase: "download-boxart",
            message: `${consoleId.toUpperCase()} 画像: ${message}`,
            percent: 0,
            indeterminate: true,
          });
        },
        onProgress: ({ loaded, total }) => {
          const pct = total > 0 ? Math.min(100, Math.round((loaded / total) * 100)) : 0;
          emit({
            phase: "download-boxart",
            message:
              total > 0
                ? `${consoleId.toUpperCase()} パッケージ画像をダウンロード中… (${formatMb(loaded)} / ${formatMb(total)})`
                : `${consoleId.toUpperCase()} パッケージ画像をダウンロード中… (${formatMb(loaded)})`,
            percent: pct,
            indeterminate: total <= 0,
          });
        },
      });
      this.ensureNotCancelled();

      packTouched = true;
      await this.db.deletePackSourcedAssets(consoleId);
      this.ensureNotCancelled();

      emit({
        phase: "extract-rom",
        message: `${consoleId.toUpperCase()} ROM パックを展開する準備中…`,
        percent: 0,
        indeterminate: true,
      });
      await this.runExtractWorker(
        {
          kind: "rom-7z",
          consoleId,
          blob: romPack.blob,
          opfsSessionId: romPack.storedInOpfs ? this.opfsSessionId ?? undefined : undefined,
          opfsStoreName: romPack.storedInOpfs ? `${consoleId}-extract-store.bin` : undefined,
        },
        async (items) => {
          const entries = [];
          for (const item of items) {
            entries.push({
              console: item.console,
              fileName: item.fileName,
              data: await itemBlob(item),
              source: "pack" as const,
            });
          }
          await this.db.putRomsBatch(entries);
        },
        (message, percent, indeterminate) => {
          emit({
            phase: "extract-rom",
            message: `${consoleId.toUpperCase()} ROM: ${message}`,
            percent,
            indeterminate,
          });
        },
      );
      this.ensureNotCancelled();

      emit({
        phase: "extract-boxart",
        message: `${consoleId.toUpperCase()} パッケージ画像を展開する準備中…`,
        percent: 0,
        indeterminate: true,
      });
      await this.runExtractWorker(
        { kind: "boxart-zip", consoleId, blob: artPack.blob },
        async (items) => {
          const entries = [];
          for (const item of items) {
            entries.push({
              console: item.console,
              fileName: item.fileName,
              data: await itemBlob(item, imageMime(item.fileName)),
            });
          }
          await this.db.putBoxartsBatch(entries);
        },
        (message, percent, indeterminate) => {
          emit({
            phase: "extract-boxart",
            message: `${consoleId.toUpperCase()} 画像: ${message}`,
            percent,
            indeterminate,
          });
        },
      );

      await this.db.updatePackMeta(consoleId, {
        romSha256: romEntry.sha256,
        boxartSha256: boxartEntry.sha256,
      });

      emit({
        phase: "done",
        message: `${label} の導入が完了しました。`,
        percent: 100,
        indeterminate: false,
        active: false,
      });
    } catch (error) {
      if (packTouched) {
        try {
          await this.db.deletePackSourcedAssets(consoleId);
        } catch {
          /* ignore rollback errors */
        }
      }
      const isAbort =
        this.cancelled ||
        error instanceof CancelledError ||
        (error instanceof DOMException && error.name === "AbortError");
      if (isAbort) {
        emit({
          phase: "cancelled",
          message: `${label} の導入をキャンセルしました。`,
          percent: 0,
          indeterminate: false,
          active: false,
        });
        return;
      }
      const errMsg = friendlyInstallError(consoleId, error);
      emit({
        phase: "error",
        message: `${label} の導入に失敗しました: ${errMsg}`,
        percent: 0,
        indeterminate: false,
        active: false,
        error: errMsg,
      });
      throw error;
    } finally {
      this.abortController = null;
      if (this.activeWorker) {
        this.activeWorker.terminate();
        this.activeWorker = null;
      }
      const sessionId = this.opfsSessionId;
      this.opfsSessionId = null;
      await discardPackSession(sessionId);
    }
  }

  async importManualFiles(
    files: File[],
    onProgress: (progress: EmulatorProgress) => void,
  ): Promise<{ addedCount: number; skippedCount: number }> {
    this.cancelled = false;
    let addedCount = 0;
    let skippedCount = 0;

    const emit = (patch: Partial<EmulatorProgress> & { phase: string; message: string }) => {
      onProgress({
        console: "fc",
        percent: 0,
        indeterminate: false,
        active: true,
        ...patch,
      });
    };

    try {
      const directBatch: Array<{ console: GameConsole; fileName: string; data: Blob; source: "manual" }> = [];

      for (let i = 0; i < files.length; i += 1) {
        this.ensureNotCancelled();
        const file = files[i];
        const fileName = baseFileName(file.name);
        const ext = fileExtension(fileName);
        const pct = Math.round(((i + 1) / Math.max(1, files.length)) * 100);

        if (ext === "zip") {
          emit({
            phase: "manual-zip",
            message: `${fileName} を展開しています…`,
            percent: pct,
            indeterminate: true,
          });
          const count = await this.runExtractWorker(
            { kind: "manual-zip" as WorkerExtractKind, blob: file },
            async (items) => {
              const entries = [];
              for (const item of items) {
                entries.push({
                  console: item.console,
                  fileName: item.fileName,
                  data: await itemBlob(item),
                  source: "manual" as const,
                });
              }
              await this.db.putRomsBatch(entries);
            },
            (message, subPct, indeterminate) => {
              emit({
                phase: "manual-zip",
                message: `${fileName}: ${message}`,
                percent: subPct,
                indeterminate,
              });
            },
          );
          if (count > 0) addedCount += count;
          else skippedCount += 1;
        } else {
          const consoleId = detectConsoleFromFileName(fileName);
          if (!consoleId) {
            skippedCount += 1;
            continue;
          }
          directBatch.push({
            console: consoleId,
            fileName,
            data: file,
            source: "manual",
          });
          addedCount += 1;
          emit({
            phase: "manual-add",
            message: `ROM を追加中… (${i + 1} / ${files.length})`,
            percent: pct,
            indeterminate: false,
          });
        }
      }

      if (directBatch.length > 0) {
        await this.db.putRomsBatch(directBatch);
      }

      const summary =
        addedCount > 0
          ? `ROM を ${addedCount} 本追加しました。${skippedCount > 0 ? `（対象外 ${skippedCount} 件をスキップ）` : ""}`
          : "追加できる FC / SFC の ROM ファイルが見つかりませんでした（対応拡張子: .nes / .sfc / .smc / .zip）。";

      emit({
        phase: addedCount > 0 ? "done" : "error",
        message: summary,
        percent: 100,
        indeterminate: false,
        active: false,
        error: addedCount > 0 ? undefined : summary,
      });

      return { addedCount, skippedCount };
    } catch (error) {
      if (this.cancelled || error instanceof CancelledError) {
        emit({
          phase: "cancelled",
          message: "ROM 追加をキャンセルしました。",
          percent: 0,
          indeterminate: false,
          active: false,
        });
        return { addedCount, skippedCount };
      }
      const errMsg = error instanceof Error ? error.message : "ROM の追加に失敗しました。";
      emit({
        phase: "error",
        message: `ROM の追加に失敗しました: ${errMsg}`,
        percent: 0,
        indeterminate: false,
        active: false,
        error: errMsg,
      });
      throw error;
    } finally {
      if (this.activeWorker) {
        this.activeWorker.terminate();
        this.activeWorker = null;
      }
    }
  }
}

function imageMime(fileName: string): string {
  const ext = fileExtension(fileName);
  if (ext === "png") return "image/png";
  if (ext === "webp") return "image/webp";
  return "image/jpeg";
}
