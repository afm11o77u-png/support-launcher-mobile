import { FOLDER_GUIDES } from "../domain/constants";
import {
  childFileQuery,
  childFolderQuery,
  downloadUrl,
  listUrl,
  rootFolderQuery,
  uploadUrl,
} from "../domain/driveQuery";

export class DriveApiError extends Error {
  constructor(
    message: string,
    readonly status: number,
  ) {
    super(message);
  }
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
