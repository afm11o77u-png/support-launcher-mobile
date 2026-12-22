import { Sha256Hasher, sha256BlobHexLower } from "../domain/sha256";
import type { DriveSession } from "../drive/client";
import { OpfsChunkWriter } from "./opfsChunkWriter";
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

function hashesMatch(actual: string, expected: string): boolean {
  return actual.trim().toLowerCase() === expected.trim().toLowerCase();
}

async function downloadToOpfs(
  drive: DriveSession,
  fileId: string,
  sessionId: string,
  fileName: string,
  expectedSize: number,
  signal: AbortSignal | undefined,
  onProgress: ((progress: PackDownloadProgress) => void) | undefined,
): Promise<DownloadedPackFile> {
  const writer = await OpfsChunkWriter.open(sessionId, fileName);
  const hasher = new Sha256Hasher();
  try {
    const size = await drive.downloadFileChunksById(fileId, {
      signal,
      expectedSize,
      onChunk: async (chunk) => {
        hasher.update(chunk);
        await writer.write(chunk);
      },
      onProgress: (loaded, total) => onProgress?.({ loaded, total }),
    });
    await writer.close();
    const sha256 = hasher.digestHexLower();
    const file = await getOpfsSessionFile(sessionId, fileName);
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

export async function downloadAndVerifyPackFile(opts: {
  drive: DriveSession;
  fileId: string;
  expectedSha256: string;
  expectedSize: number;
  sessionId: string | null;
  fileName: string;
  signal?: AbortSignal;
  onProgress?: (progress: PackDownloadProgress) => void;
}): Promise<DownloadedPackFile> {
  const tryOpfs = Boolean(opts.sessionId) && isOpfsAvailable();
  let downloaded: DownloadedPackFile;
  if (tryOpfs && opts.sessionId) {
    try {
      await OpfsChunkWriter.open(opts.sessionId, `${opts.fileName}.probe`).then((writer) => writer.abort());
    } catch {
      downloaded = await downloadToMemory(
        opts.drive,
        opts.fileId,
        opts.expectedSize,
        opts.signal,
        opts.onProgress,
      );
      return finishDownload(downloaded, opts);
    }
    downloaded = await downloadToOpfs(
      opts.drive,
      opts.fileId,
      opts.sessionId,
      opts.fileName,
      opts.expectedSize,
      opts.signal,
      opts.onProgress,
    );
  } else {
    downloaded = await downloadToMemory(
      opts.drive,
      opts.fileId,
      opts.expectedSize,
      opts.signal,
      opts.onProgress,
    );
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
  await cleanupOpfsPackSession(sessionId);
}
