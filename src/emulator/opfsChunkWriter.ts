import { OPFS_PACK_TMP_DIR } from "./opfsSupport";

type WriterResponse =
  | { type: "ready" }
  | { type: "written"; size: number }
  | { type: "closed"; size: number }
  | { type: "aborted" }
  | { type: "error"; message: string };

export class OpfsChunkWriter {
  private worker: Worker | null = null;
  private pending:
    | {
        resolve: (value: WriterResponse) => void;
        reject: (error: Error) => void;
      }
    | null = null;

  static async open(sessionId: string, fileName: string): Promise<OpfsChunkWriter> {
    const writer = new OpfsChunkWriter();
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
    return this.request({
      type: "open",
      dirParts: [OPFS_PACK_TMP_DIR, sessionId],
      fileName,
    }).then((msg) => {
      if (msg.type !== "ready") throw new Error("OPFS 書き込みを開始できませんでした。");
    });
  }

  async write(chunk: Uint8Array): Promise<void> {
    const copy = chunk.byteOffset === 0 && chunk.byteLength === chunk.buffer.byteLength
      ? chunk.buffer
      : chunk.slice().buffer;
    const msg = await this.request({ type: "chunk", buffer: copy }, [copy]);
    if (msg.type !== "written") throw new Error("OPFS への書き込みに失敗しました。");
  }

  async close(): Promise<number> {
    const msg = await this.request({ type: "close" });
    this.terminate();
    if (msg.type !== "closed") throw new Error("OPFS ファイルを閉じられませんでした。");
    return msg.size;
  }

  async abort(): Promise<void> {
    try {
      if (this.worker) await this.request({ type: "abort" });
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
