import { FOLDER_GUIDES } from "../domain/constants";
import {
  childFileQuery,
  childFolderQuery,
  downloadUrl,
  listUrl,
  rootFolderQuery,
  uploadUrl,
} from "../domain/driveQuery";
import { withTimeout } from "../emulator/asyncTimeout";

const DOWNLOAD_CONNECT_TIMEOUT_MS = 30_000;
const DOWNLOAD_READ_STALL_TIMEOUT_MS = 60_000;

export class DriveApiError extends Error {
  constructor(
    message: string,
    readonly status: number,
  ) {
    super(message);
  }
}

export interface BinaryDownloadOptions {
  signal?: AbortSignal;
  expectedSize?: number;
  onProgress?: (loaded: number, total: number) => void;
}

export interface BinaryChunkDownloadOptions extends BinaryDownloadOptions {
  onChunk: (chunk: Uint8Array) => void | Promise<void>;
}

function readonlyScopeErrorMessage(status: number): string {
  return `Google ドライブの読み取り権限が不足しているか、対象ファイルにアクセスできません（HTTP ${status}）。「設定」から「再サインイン」を実行して Google ドライブの読み取り権限を許可してからもう一度お試しください。`;
}

async function authorized(token: string, url: string, init: RequestInit = {}): Promise<string> {
  const headers = new Headers(init.headers);
  headers.set("Authorization", `Bearer ${token}`);
  const response = await fetch(url, { ...init, headers });
  const text = await response.text();
  if (response.status === 401) {
    throw new DriveApiError("Google のサインインが切れました。設定からもう一度サインインしてください。", 401);
  }
  if (!response.ok) {
    throw new DriveApiError(`Google Drive API ${response.status}: ${text.slice(0, 240)}`, response.status);
  }
  return text;
}

function firstFileId(json: string): string | null {
  const data = JSON.parse(json) as { files?: { id?: string }[] };
  const id = data.files?.[0]?.id;
  return id && id.trim() ? id : null;
}

export class DriveSession {
  private rootCache: string | null = null;
  private guidesCache: string | null = null;

  constructor(
    private readonly token: string,
    private readonly folderName: string,
  ) {}

  async rootFolderId(): Promise<string> {
    if (this.rootCache) return this.rootCache;
    const json = await authorized(this.token, listUrl(rootFolderQuery(this.folderName)));
    const id = firstFileId(json);
    if (!id) {
      throw new DriveApiError(
        `マイドライブに「${this.folderName}」フォルダが見つかりません。PC版で同じ Google アカウント・同じ Cloud プロジェクトのクライアント ID を使って一度同期してください。`,
        404,
      );
    }
    this.rootCache = id;
    return id;
  }

  private async guidesFolderId(): Promise<string | null> {
    if (this.guidesCache) return this.guidesCache;
    const root = await this.rootFolderId();
    const json = await authorized(this.token, listUrl(childFolderQuery(root, FOLDER_GUIDES)));
    const id = firstFileId(json);
    this.guidesCache = id;
    return id;
  }

  async readRootFile(name: string): Promise<string | null> {
    const root = await this.rootFolderId();
    const listed = await authorized(this.token, listUrl(childFileQuery(root, name)));
    const id = firstFileId(listed);
    if (!id) return null;
    return authorized(this.token, downloadUrl(id));
  }

  async writeRootFile(name: string, json: string): Promise<void> {
    const root = await this.rootFolderId();
    const listed = await authorized(this.token, listUrl(childFileQuery(root, name)));
    const existing = firstFileId(listed);
    await uploadJson(this.token, root, name, json, existing);
  }

  async readGuideIndex(): Promise<string | null> {
    const folder = await this.guidesFolderId();
    if (!folder) return null;
    const listed = await authorized(this.token, listUrl(childFileQuery(folder, "index.json")));
    const id = firstFileId(listed);
    if (!id) return null;
    return authorized(this.token, downloadUrl(id));
  }

  async readGuideFile(fileName: string): Promise<string | null> {
    const folder = await this.guidesFolderId();
    if (!folder) return null;
    const safeName = fileName.split("/").pop() || fileName;
    const listed = await authorized(this.token, listUrl(childFileQuery(folder, safeName)));
    const id = firstFileId(listed);
    if (!id) return null;
    return authorized(this.token, downloadUrl(id));
  }

  async readFileTextById(fileId: string, signal?: AbortSignal): Promise<string> {
    const headers = new Headers({ Authorization: `Bearer ${this.token}` });
    const response = await fetch(downloadUrl(fileId), { headers, signal });
    const text = await response.text();
    if (response.status === 401) {
      throw new DriveApiError("Google のサインインが切れました。設定からもう一度サインインしてください。", 401);
    }
    if (response.status === 403 || response.status === 404) {
      throw new DriveApiError(readonlyScopeErrorMessage(response.status), response.status);
    }
    if (!response.ok) {
      throw new DriveApiError(`Google Drive API ${response.status}: ${text.slice(0, 240)}`, response.status);
    }
    return text;
  }

  async downloadFileBytesById(fileId: string, opts: BinaryDownloadOptions = {}): Promise<Uint8Array<ArrayBuffer>> {
    const headers = new Headers({ Authorization: `Bearer ${this.token}` });
    const response = await withTimeout(
      fetch(downloadUrl(fileId), { headers, signal: opts.signal }),
      DOWNLOAD_CONNECT_TIMEOUT_MS,
      "Google ドライブへの接続がタイムアウトしました。通信状態を確認してもう一度お試しください。",
    );
    if (response.status === 401) {
      throw new DriveApiError("Google のサインインが切れました。設定からもう一度サインインしてください。", 401);
    }
    if (response.status === 403 || response.status === 404) {
      throw new DriveApiError(readonlyScopeErrorMessage(response.status), response.status);
    }
    if (!response.ok) {
      const text = await response.text().catch(() => "");
      throw new DriveApiError(`Google Drive API ${response.status}: ${text.slice(0, 240)}`, response.status);
    }

    const headerLen = Number(response.headers.get("content-length") || 0);
    const total = headerLen > 0 ? headerLen : Math.max(0, opts.expectedSize ?? 0);

    if (!response.body) {
      const buf = new Uint8Array(await response.arrayBuffer());
      opts.onProgress?.(buf.byteLength, total || buf.byteLength);
      return buf;
    }

    const reader = response.body.getReader();
    const chunks: Uint8Array[] = [];
    let loaded = 0;
    while (true) {
      const { done, value } = await readDownloadChunk(reader);
      if (done) break;
      if (value && value.byteLength > 0) {
        chunks.push(value);
        loaded += value.byteLength;
        opts.onProgress?.(loaded, total);
      }
    }

    const combined = new Uint8Array(loaded);
    let offset = 0;
    for (const chunk of chunks) {
      combined.set(chunk, offset);
      offset += chunk.byteLength;
    }
    opts.onProgress?.(loaded, total || loaded);
    return combined;
  }

  async downloadFileChunksById(fileId: string, opts: BinaryChunkDownloadOptions): Promise<number> {
    const headers = new Headers({ Authorization: `Bearer ${this.token}` });
    const response = await withTimeout(
      fetch(downloadUrl(fileId), { headers, signal: opts.signal }),
      DOWNLOAD_CONNECT_TIMEOUT_MS,
      "Google ドライブへの接続がタイムアウトしました。通信状態を確認してもう一度お試しください。",
    );
    if (response.status === 401) {
      throw new DriveApiError("Google のサインインが切れました。設定からもう一度サインインしてください。", 401);
    }
    if (response.status === 403 || response.status === 404) {
      throw new DriveApiError(readonlyScopeErrorMessage(response.status), response.status);
    }
    if (!response.ok) {
      const text = await response.text().catch(() => "");
      throw new DriveApiError(`Google Drive API ${response.status}: ${text.slice(0, 240)}`, response.status);
    }

    const headerLen = Number(response.headers.get("content-length") || 0);
    const total = headerLen > 0 ? headerLen : Math.max(0, opts.expectedSize ?? 0);

    if (!response.body) {
      const buf = new Uint8Array(await response.arrayBuffer());
      opts.onProgress?.(buf.byteLength, total || buf.byteLength);
      await opts.onChunk(buf);
      return buf.byteLength;
    }

    const reader = response.body.getReader();
    let loaded = 0;
    while (true) {
      const { done, value } = await readDownloadChunk(reader);
      if (done) break;
      if (value && value.byteLength > 0) {
        loaded += value.byteLength;
        opts.onProgress?.(loaded, total);
        await opts.onChunk(value);
      }
    }
    opts.onProgress?.(loaded, total || loaded);
    return loaded;
  }
}

async function readDownloadChunk(
  reader: ReadableStreamDefaultReader<Uint8Array>,
): Promise<ReadableStreamReadResult<Uint8Array>> {
  try {
    return await withTimeout(
      reader.read(),
      DOWNLOAD_READ_STALL_TIMEOUT_MS,
      "ダウンロードが止まったため中止しました。通信状態を確認してもう一度お試しください。",
    );
  } catch (error) {
    try {
      await reader.cancel();
    } catch {
      /* ignore */
    }
    throw error;
  }
}

async function uploadJson(token: string, folderId: string, fileName: string, json: string, existingFileId: string | null): Promise<void> {
  const boundary = `slm_${crypto.randomUUID().replace(/-/g, "")}`;
  const meta = existingFileId
    ? JSON.stringify({ name: fileName, mimeType: "application/json" })
    : JSON.stringify({ name: fileName, parents: [folderId], mimeType: "application/json" });
  const body =
    `--${boundary}\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n${meta}\r\n` +
    `--${boundary}\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n${json}\r\n` +
    `--${boundary}--`;
  await authorized(token, uploadUrl(existingFileId), {
    method: existingFileId ? "PATCH" : "POST",
    headers: { "Content-Type": `multipart/related; boundary=${boundary}` },
    body,
  });
}
