import { OPFS_PREP_TIMEOUT_MS, withTimeout } from "./asyncTimeout";

export const OPFS_PACK_TMP_DIR = "slm-pack-tmp";

export function isOpfsAvailable(): boolean {
  return typeof navigator !== "undefined" && typeof navigator.storage?.getDirectory === "function";
}

export async function getOpfsRoot(): Promise<FileSystemDirectoryHandle> {
  if (!isOpfsAvailable()) {
    throw new Error("このブラウザでは OPFS を利用できません。");
  }
  return withTimeout(
    navigator.storage.getDirectory(),
    OPFS_PREP_TIMEOUT_MS,
    "OPFS の準備がタイムアウトしました。",
  );
}

export async function getOpfsDirectory(
  parts: string[],
  create: boolean,
): Promise<FileSystemDirectoryHandle> {
  let dir = await getOpfsRoot();
  for (const part of parts) {
    dir = await withTimeout(
      dir.getDirectoryHandle(part, { create }),
      OPFS_PREP_TIMEOUT_MS,
      "OPFS フォルダの準備がタイムアウトしました。",
    );
  }
  return dir;
}

export async function removeOpfsEntry(parent: FileSystemDirectoryHandle, name: string): Promise<void> {
  try {
    await parent.removeEntry(name, { recursive: true });
  } catch (error) {
    if (error instanceof DOMException && error.name === "NotFoundError") return;
    throw error;
  }
}

export async function cleanupOpfsPackTemps(): Promise<void> {
  if (!isOpfsAvailable()) return;
  try {
    const root = await getOpfsRoot();
    await removeOpfsEntry(root, OPFS_PACK_TMP_DIR);
  } catch {
    /* ignore cleanup errors */
  }
}

export async function createOpfsPackSession(): Promise<string> {
  const sessionId = crypto.randomUUID();
  await getOpfsDirectory([OPFS_PACK_TMP_DIR, sessionId], true);
  return sessionId;
}

export async function cleanupOpfsPackSession(sessionId: string | null): Promise<void> {
  if (!sessionId || !isOpfsAvailable()) return;
  try {
    const root = await getOpfsRoot();
    const tmp = await root.getDirectoryHandle(OPFS_PACK_TMP_DIR);
    await removeOpfsEntry(tmp, sessionId);
  } catch (error) {
    if (error instanceof DOMException && error.name === "NotFoundError") return;
  }
}

export async function getOpfsSessionFile(sessionId: string, fileName: string): Promise<File> {
  const dir = await getOpfsDirectory([OPFS_PACK_TMP_DIR, sessionId], false);
  const handle = await withTimeout(
    dir.getFileHandle(fileName),
    OPFS_PREP_TIMEOUT_MS,
    "OPFS ファイルの取得がタイムアウトしました。",
  );
  return withTimeout(handle.getFile(), OPFS_PREP_TIMEOUT_MS, "OPFS ファイルの読み出しがタイムアウトしました。");
}
