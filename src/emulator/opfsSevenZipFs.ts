import { OPFS_PREP_TIMEOUT_MS, withTimeout } from "./asyncTimeout";
import type { SevenZipStoreLayout } from "./sevenZipList";

type SyncHandle = {
  write(buffer: AllowSharedBufferSource, options?: { at?: number }): number;
  read(buffer: AllowSharedBufferSource, options?: { at?: number }): number;
  truncate(newSize: number): void;
  flush(): void;
  close(): void;
  getSize(): number;
};

interface FsLike {
  createNode(parent: FsNode | null, name: string, mode: number, dev?: number): FsNode;
  isDir(mode: number): boolean;
  isFile(mode: number): boolean;
  hashRemoveNode?(node: FsNode): void;
  ErrnoError: new (errno: number) => Error;
}

interface FsNode {
  id: number;
  mode: number;
  name: string;
  parent?: FsNode;
  contents?: Record<string, FsNode>;
  node_ops?: unknown;
  stream_ops?: unknown;
  atime?: number;
  mtime?: number;
  ctime?: number;
  storeOffset?: number;
  storeSize?: number;
  usedBytes?: number;
}

const DIR_MODE = 16895;
const FILE_MODE = 33279;

function nodePath(node: FsNode): string {
  const parts: string[] = [];
  let current: FsNode | undefined = node;
  while (current && current.name && current.name !== "/") {
    parts.push(current.name);
    current = current.parent;
  }
  return parts.reverse().join("/");
}

function writeAll(handle: SyncHandle, bytes: Uint8Array, at: number): void {
  let writtenTotal = 0;
  while (writtenTotal < bytes.byteLength) {
    const written = handle.write(bytes.subarray(writtenTotal), { at: at + writtenTotal });
    if (!written) throw new Error("OPFS 展開ストアへの書き込みに失敗しました。");
    writtenTotal += written;
  }
}

function readAll(handle: SyncHandle, length: number, at: number): Uint8Array {
  const out = new Uint8Array(length);
  let readTotal = 0;
  while (readTotal < length) {
    const n = handle.read(out.subarray(readTotal), { at: at + readTotal });
    if (!n) break;
    readTotal += n;
  }
  return readTotal === length ? out : out.subarray(0, readTotal);
}

export function createOpfsSevenZipFs(FS: FsLike, layout: SevenZipStoreLayout, store: SyncHandle) {
  const ensureSlot = (path: string) => layout.byPath.get(path);

  const fsImpl = {
    mount() {
      const root = fsImpl.createNode(null, "/", DIR_MODE, 0);
      for (const slot of layout.slots) {
        const parts = slot.path.split("/").filter(Boolean);
        let parent = root;
        for (let i = 0; i < parts.length - 1; i += 1) {
          const name = parts[i];
          parent.contents ??= {};
          if (!parent.contents[name]) {
            parent.contents[name] = fsImpl.createNode(parent, name, DIR_MODE, 0);
          }
          parent = parent.contents[name];
        }
        const fileName = parts[parts.length - 1];
        if (!fileName) continue;
        parent.contents ??= {};
        parent.contents[fileName] = fsImpl.createNode(parent, fileName, FILE_MODE, 0);
      }
      return root;
    },
    createNode(parent: FsNode | null, name: string, mode: number, dev = 0) {
      const node = FS.createNode(parent, name, mode, dev);
      node.mode = mode;
      node.node_ops = FS.isDir(mode) ? fsImpl.dirNodeOps : fsImpl.fileNodeOps;
      node.stream_ops = FS.isDir(mode) ? fsImpl.dirStreamOps : fsImpl.fileStreamOps;
      node.atime = node.mtime = node.ctime = Date.now();
      if (FS.isDir(mode)) {
        node.contents = {};
      } else {
        const path = nodePath(node);
        const slot = ensureSlot(path);
        node.storeOffset = slot?.offset ?? 0;
        node.storeSize = slot?.size ?? 0;
        node.usedBytes = 0;
      }
      if (parent) {
        parent.contents ??= {};
        parent.contents[name] = node;
      }
      return node;
    },
    dirNodeOps: {
      getattr(node: FsNode) {
        return {
          dev: 1,
          ino: node.id,
          mode: node.mode,
          nlink: 1,
          uid: 0,
          gid: 0,
          rdev: 0,
          size: 4096,
          atime: new Date(node.atime ?? Date.now()),
          mtime: new Date(node.mtime ?? Date.now()),
          ctime: new Date(node.ctime ?? Date.now()),
          blksize: 4096,
          blocks: 1,
        };
      },
      setattr(node: FsNode, attr: { mode?: number; atime?: number; mtime?: number; ctime?: number }) {
        if (attr.mode != null) node.mode = attr.mode;
        if (attr.atime != null) node.atime = attr.atime;
        if (attr.mtime != null) node.mtime = attr.mtime;
        if (attr.ctime != null) node.ctime = attr.ctime;
      },
      lookup(parent: FsNode, name: string) {
        const node = parent.contents?.[name];
        if (!node) throw new FS.ErrnoError(44);
        return node;
      },
      mknod(parent: FsNode, name: string, mode: number, dev: number) {
        return fsImpl.createNode(parent, name, mode, dev);
      },
      rename() {
        throw new FS.ErrnoError(63);
      },
      unlink(parent: FsNode, name: string) {
        const node = parent.contents?.[name];
        if (node) FS.hashRemoveNode?.(node);
        if (parent.contents) delete parent.contents[name];
      },
      rmdir(parent: FsNode, name: string) {
        const node = parent.contents?.[name];
        if (node?.contents && Object.keys(node.contents).length > 0) {
          throw new FS.ErrnoError(55);
        }
        if (node) FS.hashRemoveNode?.(node);
        if (parent.contents) delete parent.contents[name];
      },
      readdir(node: FsNode) {
        return [".", "..", ...Object.keys(node.contents ?? {})];
      },
    },
    fileNodeOps: {
      getattr(node: FsNode) {
        const size = node.usedBytes ?? 0;
        return {
          dev: 1,
          ino: node.id,
          mode: node.mode,
          nlink: 1,
          uid: 0,
          gid: 0,
          rdev: 0,
          size,
          atime: new Date(node.atime ?? Date.now()),
          mtime: new Date(node.mtime ?? Date.now()),
          ctime: new Date(node.ctime ?? Date.now()),
          blksize: 4096,
          blocks: Math.ceil(size / 4096),
        };
      },
      setattr(
        node: FsNode,
        attr: { mode?: number; atime?: number; mtime?: number; ctime?: number; size?: number },
      ) {
        if (attr.mode != null) node.mode = attr.mode;
        if (attr.atime != null) node.atime = attr.atime;
        if (attr.mtime != null) node.mtime = attr.mtime;
        if (attr.ctime != null) node.ctime = attr.ctime;
        if (attr.size !== undefined) node.usedBytes = attr.size;
      },
    },
    dirStreamOps: {
      llseek() {
        throw new FS.ErrnoError(29);
      },
    },
    fileStreamOps: {
      llseek(stream: { node: FsNode; position: number }, offset: number, whence: number) {
        let position = offset;
        if (whence === 1) position += stream.position;
        else if (whence === 2) position += stream.node.usedBytes ?? stream.node.storeSize ?? 0;
        if (position < 0) throw new FS.ErrnoError(28);
        return position;
      },
      read(
        stream: { node: FsNode },
        buffer: Uint8Array,
        offset: number,
        length: number,
        position: number,
      ) {
        const node = stream.node;
        const size = node.usedBytes ?? 0;
        if (position >= size) return 0;
        const n = Math.min(length, size - position);
        const bytes = readAll(store, n, (node.storeOffset ?? 0) + position);
        buffer.set(bytes, offset);
        return bytes.byteLength;
      },
      write(
        stream: { node: FsNode },
        buffer: Uint8Array,
        offset: number,
        length: number,
        position: number,
      ) {
        if (!length) return 0;
        const node = stream.node;
        const path = nodePath(node);
        const slot = ensureSlot(path);
        if (!slot) throw new FS.ErrnoError(28);
        if (position + length > slot.size) {
          throw new Error(`展開サイズが想定を超えています: ${path}`);
        }
        writeAll(store, buffer.subarray(offset, offset + length), slot.offset + position);
        node.usedBytes = Math.max(node.usedBytes ?? 0, position + length);
        node.mtime = node.ctime = Date.now();
        return length;
      },
    },
  };

  return fsImpl;
}

export async function openOpfsSyncHandle(
  dirParts: string[],
  fileName: string,
  truncateSize?: number,
): Promise<SyncHandle> {
  let dir = await withTimeout(
    navigator.storage.getDirectory(),
    OPFS_PREP_TIMEOUT_MS,
    "展開用 OPFS の準備がタイムアウトしました。",
  );
  for (const part of dirParts) {
    dir = await withTimeout(
      dir.getDirectoryHandle(part, { create: true }),
      OPFS_PREP_TIMEOUT_MS,
      "展開用 OPFS フォルダの準備がタイムアウトしました。",
    );
  }
  const fileHandle = await withTimeout(
    dir.getFileHandle(fileName, { create: true }),
    OPFS_PREP_TIMEOUT_MS,
    "展開用 OPFS ファイルの作成がタイムアウトしました。",
  );
  if (typeof fileHandle.createSyncAccessHandle !== "function") {
    throw new Error("このブラウザでは OPFS の同期書き込みを利用できません。");
  }
  const handle = (await withTimeout(
    fileHandle.createSyncAccessHandle(),
    OPFS_PREP_TIMEOUT_MS,
    "展開用 OPFS の同期書き込み開始がタイムアウトしました。",
  )) as unknown as SyncHandle;
  if (typeof handle.getSize !== "function" || typeof handle.write !== "function") {
    throw new Error("このブラウザでは OPFS の同期書き込みを利用できません。");
  }
  const probe = handle.getSize();
  if (probe && typeof (probe as unknown as Promise<number>).then === "function") {
    handle.close();
    throw new Error("このブラウザでは OPFS の同期書き込みを利用できません。");
  }
  if (typeof truncateSize === "number") handle.truncate(truncateSize);
  return handle;
}
