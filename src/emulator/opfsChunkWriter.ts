import {
  OPFS_CLOSE_TIMEOUT_MS,
  OPFS_PREP_TIMEOUT_MS,
  OPFS_WRITE_TIMEOUT_MS,
  errorMessage,
  withTimeout,
} from "./asyncTimeout";
import { OPFS_PACK_TMP_DIR, getOpfsDirectory } from "./opfsSupport";

export type OpfsWriterKind = "writable" | "worker";

export interface PackFileWriter {
  readonly kind: OpfsWriterKind;
  write(chunk: Uint8Array): Promise<void>;
  close(): Promise<number>;
  abort(): Promise<void>;
}

type WriterResponse =
  | { type: "ready" }
  | { type: "written"; size: number }
  | { type: "closed"; size: number }
  | { type: "aborted" }
  | { type: "error"; message: string };

export function isCreateWritableAvailable(): boolean {
  return (
    typeof FileSystemFileHandle !== "undefined" &&
    typeof FileSystemFileHandle.prototype.createWritable === "function"
  );
}

class OpfsWritableWriter implements PackFileWriter {
  readonly kind = "writable" as const;
  private closed = false;
  private bytesWritten = 0;

  private constructor(private readonly stream: FileSystemWritableFileStream) {}

  static async open(sessionId: string, fileName: string): Promise<OpfsWritableWriter> {
    const dir = await withTimeout(
      getOpfsDirectory([OPFS_PACK_TMP_DIR, sessionId], true),
      OPFS_PREP_TIMEOUT_MS,
      "OPFS の保存先準備がタイムアウトしました。",
    );
    const handle = await withTimeout(
      dir.getFileHandle(fileName, { create: true }),
      OPFS_PREP_TIMEOUT_MS,
      "OPFS ファイルの作成がタイムアウトしました。",
    );
    if (typeof handle.createWritable !== "function") {
      throw new Error("このブラウザでは OPFS の createWritable を利用できません。");
    }
    const stream = await withTimeout(
      handle.createWritable(),
      OPFS_PREP_TIMEOUT_MS,
      "OPFS への書き込み開始がタイムアウトしました。",
    );
    return new OpfsWritableWriter(stream);
  }

  async write(chunk: Uint8Array): Promise<void> {
    if (this.closed) throw new Error("OPFS 書き込みは既に終了しています。");
    const bytes = new Uint8Array(chunk.byteLength);
    bytes.set(chunk);
    await withTimeout(
      this.stream.write(bytes),
      OPFS_WRITE_TIMEOUT_MS,
      "OPFS への書き込みがタイムアウトしました。",
    );
    this.bytesWritten += chunk.byteLength;
  }

  async close(): Promise<number> {
    if (this.closed) return this.bytesWritten;
    this.closed = true;
    await withTimeout(
      this.stream.close(),
      OPFS_CLOSE_TIMEOUT_MS,
      "OPFS ファイルの確定がタイムアウトしました。",
    );
    return this.bytesWritten;
  }

  async abort(): Promise<void> {
    if (this.closed) return;
    this.closed = true;
    try {
      await withTimeout(this.stream.abort(), OPFS_PREP_TIMEOUT_MS, "OPFS 書き込みの中止がタイムアウトしました。");
    } catch {
      try {
        await this.stream.close();
      } catch {
        /* ignore */
      }
    }
  }
}

class OpfsWorkerWriter implements PackFileWriter {
  readonly kind = "worker" as const;
  private worker: Worker | null = null;
  private pending:
    | {
        resolve: (value: WriterResponse) => void;
        reject: (error: Error) => void;
      }
    | null = null;

  static async open(sessionId: string, fileName: string): Promise<OpfsWorkerWriter> {
    const writer = new OpfsWorkerWriter();
    await writer.start(sessionId, fileName);
    return writer;
  }

  private start(sessionId: string, fileName: string): Promise<void> {
    this.worker = new Worker(new URL("./opfsWriteWorker.ts", import.meta.url), { type: "module" });
    this.worker.onmessage = (event: MessageEvent<WriterResponse>) => {
      const pending = this.pending;
      this.pending = null;
      if (!pending) return;
      if (event.data.type === "error") pending.reject(new Error(event.data.message));
      else pending.resolve(event.data);
    };
    this.worker.onerror = (event) => {
      const pending = this.pending;
      this.pending = null;
      pending?.reject(new Error(event.message || "OPFS 書き込みワーカーでエラーが発生しました。"));
    };
    return withTimeout(
      this.request({
        type: "open",
        dirParts: [OPFS_PACK_TMP_DIR, sessionId],
        fileName,
      }).then((msg) => {
        if (msg.type !== "ready") throw new Error("OPFS 書き込みを開始できませんでした。");
      }),
      OPFS_PREP_TIMEOUT_MS,
      "OPFS 書き込みワーカーの起動がタイムアウトしました。",
    ).catch((error: unknown) => {
      this.terminate();
      throw error instanceof Error ? error : new Error(errorMessage(error, "OPFS 書き込みワーカーを起動できませんでした。"));
    });
  }

  async write(chunk: Uint8Array): Promise<void> {
    const copy =
      chunk.byteOffset === 0 && chunk.byteLength === chunk.buffer.byteLength ? chunk.buffer : chunk.slice().buffer;
    const msg = await withTimeout(
      this.request({ type: "chunk", buffer: copy }, [copy]),
      OPFS_WRITE_TIMEOUT_MS,
      "OPFS 書き込みワーカーの返事がタイムアウトしました。",
    ).catch((error: unknown) => {
      this.terminate();
      throw error instanceof Error ? error : new Error(errorMessage(error, "OPFS への書き込みに失敗しました。"));
    });
    if (msg.type !== "written") throw new Error("OPFS への書き込みに失敗しました。");
  }

  async close(): Promise<number> {
    try {
      const msg = await withTimeout(
        this.request({ type: "close" }),
        OPFS_CLOSE_TIMEOUT_MS,
        "OPFS ファイルを閉じる処理がタイムアウトしました。",
      );
      this.terminate();
      if (msg.type !== "closed") throw new Error("OPFS ファイルを閉じられませんでした。");
      return msg.size;
    } catch (error) {
      this.terminate();
      throw error instanceof Error ? error : new Error(errorMessage(error, "OPFS ファイルを閉じられませんでした。"));
    }
  }

  async abort(): Promise<void> {
    try {
      if (this.worker) {
        await withTimeout(this.request({ type: "abort" }), OPFS_PREP_TIMEOUT_MS, "OPFS 書き込みの中止がタイムアウトしました。");
      }
    } catch {
      /* ignore */
    }
    this.terminate();
  }

  private request(message: unknown, transfer?: Transferable[]): Promise<WriterResponse> {
    const worker = this.worker;
    if (!worker) return Promise.reject(new Error("OPFS 書き込みワーカーがありません。"));
    return new Promise((resolve, reject) => {
      this.pending = { resolve, reject };
      if (transfer && transfer.length > 0) worker.postMessage(message, transfer);
      else worker.postMessage(message);
    });
  }

  private terminate(): void {
    this.worker?.terminate();
    this.worker = null;
    this.pending = null;
  }
}

export async function openOpfsPackWriter(sessionId: string, fileName: string): Promise<PackFileWriter> {
  const errors: string[] = [];
  if (isCreateWritableAvailable()) {
    try {
      return await OpfsWritableWriter.open(sessionId, fileName);
    } catch (error) {
      errors.push(`createWritable: ${errorMessage(error, "失敗")}`);
    }
  } else {
    errors.push("createWritable: このブラウザでは利用できません");
  }

  try {
    return await OpfsWorkerWriter.open(sessionId, fileName);
  } catch (error) {
    errors.push(`Worker: ${errorMessage(error, "失敗")}`);
  }

  throw new Error(`OPFS へ書き込めませんでした（${errors.join(" / ")}）。`);
}

export async function probeOpfsPackWriter(sessionId: string, fileName: string): Promise<OpfsWriterKind> {
  const writer = await openOpfsPackWriter(sessionId, fileName);
  const kind = writer.kind;
  await writer.abort();
  return kind;
}
