import { Sha256Hasher, sha256BlobHexLower } from "../domain/sha256";
import type { DriveSession } from "../drive/client";
import {
  OPFS_CLOSE_TIMEOUT_MS,
  OPFS_PREP_TIMEOUT_MS,
  allowMemoryPackFallback,
  errorMessage,
  withTimeout,
} from "./asyncTimeout";
import { openOpfsPackWriter, probeOpfsPackWriter, type PackFileWriter } from "./opfsChunkWriter";
import {
  cleanupOpfsPackSession,
  getOpfsSessionFile,
  isOpfsAvailable,
} from "./opfsSupport";

export interface PackDownloadProgress {
  loaded: number;
  total: number;
}

export interface DownloadedPackFile {
  blob: Blob;
  sha256: string;
  size: number;
  storedInOpfs: boolean;
}

export interface PackDownloadOptions {
  drive: DriveSession;
  fileId: string;
  expectedSha256: string;
  expectedSize: number;
  sessionId: string | null;
  fileName: string;
  signal?: AbortSignal;
  onProgress?: (progress: PackDownloadProgress) => void;
  onStatus?: (message: string) => void;
}

function hashesMatch(actual: string, expected: string): boolean {
  return actual.trim().toLowerCase() === expected.trim().toLowerCase();
}

function throwIfAborted(signal: AbortSignal | undefined): void {
  if (signal?.aborted) {
    throw new DOMException("キャンセルしました。", "AbortError");
  }
}

async function downloadToOpfs(
  drive: DriveSession,
  fileId: string,
  sessionId: string,
  fileName: string,
  expectedSize: number,
  signal: AbortSignal | undefined,
  onProgress: ((progress: PackDownloadProgress) => void) | undefined,
  onStatus: ((message: string) => void) | undefined,
): Promise<DownloadedPackFile> {
  onStatus?.("保存の準備中…");
  const writer: PackFileWriter = await openOpfsPackWriter(sessionId, fileName);
  const hasher = new Sha256Hasher();
  let lastLoaded = 0;
  let lastTotal = expectedSize;
  const formatMb = (bytes: number) => `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
  try {
    const size = await drive.downloadFileChunksById(fileId, {
      signal,
      expectedSize,
      onChunk: async (chunk) => {
        hasher.update(chunk);
        let settled = false;
        const slowTimer = setTimeout(() => {
          if (!settled) {
            const totalText = lastTotal > 0 ? ` / ${formatMb(lastTotal)}` : "";
            onStatus?.(`OPFS へ保存中… (${formatMb(lastLoaded)}${totalText})`);
          }
        }, 2000);
        try {
          await writer.write(chunk);
        } finally {
          settled = true;
          clearTimeout(slowTimer);
        }
      },
      onProgress: (loaded, total) => {
        lastLoaded = loaded;
        lastTotal = total;
        onProgress?.({ loaded, total });
      },
    });
    onStatus?.("ダウンロードしたファイルを確定しています…");
    await writer.close();
    const sha256 = hasher.digestHexLower();
    const file = await withTimeout(
      getOpfsSessionFile(sessionId, fileName),
      OPFS_PREP_TIMEOUT_MS,
      "保存したパックファイルの読み出しがタイムアウトしました。",
    );
    return {
      blob: file,
      sha256,
      size: file.size || size,
      storedInOpfs: true,
    };
  } catch (error) {
    await writer.abort();
    throw error;
  }
}

async function downloadToMemory(
  drive: DriveSession,
  fileId: string,
  expectedSize: number,
  signal: AbortSignal | undefined,
  onProgress: ((progress: PackDownloadProgress) => void) | undefined,
): Promise<DownloadedPackFile> {
  const bytes = await drive.downloadFileBytesById(fileId, {
    signal,
    expectedSize,
    onProgress: (loaded, total) => onProgress?.({ loaded, total }),
  });
  const blob = new Blob([bytes]);
  const sha256 = await sha256BlobHexLower(blob);
  return { blob, sha256, size: blob.size, storedInOpfs: false };
}

async function tryPrepareOpfsWriter(sessionId: string, fileName: string, onStatus?: (message: string) => void): Promise<void> {
  onStatus?.("保存の準備中…");
  await withTimeout(
    probeOpfsPackWriter(sessionId, `${fileName}.probe`),
    OPFS_PREP_TIMEOUT_MS * 3,
    "OPFS への保存準備がタイムアウトしました。",
  );
}

export async function downloadAndVerifyPackFile(opts: PackDownloadOptions): Promise<DownloadedPackFile> {
  throwIfAborted(opts.signal);
  const memoryOk = allowMemoryPackFallback(opts.expectedSize);
  const tryOpfs = Boolean(opts.sessionId) && isOpfsAvailable();
  let downloaded: DownloadedPackFile | null = null;
  let opfsError: unknown = null;

  if (tryOpfs && opts.sessionId) {
    try {
      await tryPrepareOpfsWriter(opts.sessionId, opts.fileName, opts.onStatus);
      downloaded = await downloadToOpfs(
        opts.drive,
        opts.fileId,
        opts.sessionId,
        opts.fileName,
        opts.expectedSize,
        opts.signal,
        opts.onProgress,
        opts.onStatus,
      );
    } catch (error) {
      opfsError = error;
      if (opts.signal?.aborted) throw error;
      if (!memoryOk) {
        throw new Error(
          `大容量パックを保存領域へ書き込めませんでした。${errorMessage(error, "OPFS への保存に失敗しました。")}`,
        );
      }
    }
  } else if (!memoryOk) {
    throw new Error("このブラウザでは大容量パックを保存領域（OPFS）へ書き込めないため、導入を中止しました。");
  }

  if (!downloaded) {
    opts.onStatus?.("メモリへ読み込み中…");
    downloaded = await downloadToMemory(
      opts.drive,
      opts.fileId,
      opts.expectedSize,
      opts.signal,
      opts.onProgress,
    );
    if (opfsError) {
      opts.onStatus?.(`OPFS 保存に失敗したため、小さいパックをメモリへ読み込みました（${errorMessage(opfsError, "OPFS エラー")}）。`);
    }
  }

  return finishDownload(downloaded, opts);
}

function finishDownload(
  downloaded: DownloadedPackFile,
  opts: { expectedSha256: string; expectedSize: number },
): DownloadedPackFile {
  if (opts.expectedSize > 0 && downloaded.size !== opts.expectedSize) {
    throw new Error(
      `ダウンロードサイズが一致しません（${downloaded.size} / ${opts.expectedSize} バイト）。もう一度お試しください。`,
    );
  }
  if (opts.expectedSha256 && !hashesMatch(downloaded.sha256, opts.expectedSha256)) {
    throw new Error("ダウンロードしたパックの SHA-256 が一致しません。もう一度お試しください。");
  }
  return downloaded;
}

export async function discardPackSession(sessionId: string | null): Promise<void> {
  try {
    await withTimeout(
      cleanupOpfsPackSession(sessionId),
      OPFS_CLOSE_TIMEOUT_MS,
      "作業用ファイルの削除がタイムアウトしました。",
    );
  } catch {
    await cleanupOpfsPackSession(sessionId);
  }
}
