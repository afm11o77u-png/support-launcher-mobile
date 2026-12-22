type OpenRequest = {
  type: "open";
  dirParts: string[];
  fileName: string;
};

type ChunkRequest = {
  type: "chunk";
  buffer: ArrayBuffer;
};

type CloseRequest = { type: "close" };
type AbortRequest = { type: "abort" };

type WorkerRequest = OpenRequest | ChunkRequest | CloseRequest | AbortRequest;

type SyncHandle = FileSystemSyncAccessHandle & {
  write(buffer: AllowSharedBufferSource, options?: FileSystemReadWriteOptions): number | Promise<number>;
  truncate(newSize: number): void | Promise<void>;
  flush(): void | Promise<void>;
  close(): void | Promise<void>;
  getSize(): number | Promise<number>;
};

let access: SyncHandle | null = null;
let offset = 0;

async function resolveMaybePromise<T>(value: T | Promise<T>): Promise<T> {
  return await value;
}

function writeAll(handle: SyncHandle, bytes: Uint8Array, at: number): Promise<void> {
  return (async () => {
    let writtenTotal = 0;
    while (writtenTotal < bytes.byteLength) {
      const written = await resolveMaybePromise(
        handle.write(bytes.subarray(writtenTotal), { at: at + writtenTotal }),
      );
      if (!written) throw new Error("OPFS への書き込みに失敗しました。");
      writtenTotal += written;
    }
  })();
}

async function closeHandle(): Promise<void> {
  if (!access) return;
  try {
    await resolveMaybePromise(access.flush());
  } catch {
    /* ignore */
  }
  try {
    await resolveMaybePromise(access.close());
  } catch {
    /* ignore */
  }
  access = null;
}

self.addEventListener("message", (event: MessageEvent<WorkerRequest>) => {
  const req = event.data;
  void (async () => {
    try {
      if (req.type === "open") {
        await closeHandle();
        offset = 0;
        let dir = await navigator.storage.getDirectory();
        for (const part of req.dirParts) {
          dir = await dir.getDirectoryHandle(part, { create: true });
        }
        const fileHandle = await dir.getFileHandle(req.fileName, { create: true });
        access = (await fileHandle.createSyncAccessHandle()) as SyncHandle;
        await resolveMaybePromise(access.truncate(0));
        self.postMessage({ type: "ready" });
        return;
      }
      if (req.type === "chunk") {
        if (!access) throw new Error("OPFS 書き込みが開始されていません。");
        const bytes = new Uint8Array(req.buffer);
        await writeAll(access, bytes, offset);
        offset += bytes.byteLength;
        self.postMessage({ type: "written", size: offset });
        return;
      }
      if (req.type === "close") {
        if (!access) throw new Error("OPFS 書き込みが開始されていません。");
        const size = offset;
        await closeHandle();
        self.postMessage({ type: "closed", size });
        return;
      }
      if (req.type === "abort") {
        await closeHandle();
        self.postMessage({ type: "aborted" });
      }
    } catch (error) {
      await closeHandle();
      const message = error instanceof Error ? error.message : String(error ?? "OPFS 書き込みエラー");
      self.postMessage({ type: "error", message });
    }
  })();
});
