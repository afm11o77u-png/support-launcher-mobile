export const OPFS_PREP_TIMEOUT_MS = 15_000;
export const OPFS_WRITE_TIMEOUT_MS = 15_000;
export const OPFS_CLOSE_TIMEOUT_MS = 120_000;
export const WORKER_START_TIMEOUT_MS = 15_000;
export const WORKER_BATCH_ACK_TIMEOUT_MS = 30_000;
export const EXTRACT_STALL_TIMEOUT_MS = 600_000;
export const LARGE_PACK_MEMORY_LIMIT_BYTES = 64 * 1024 * 1024;

export function withTimeout<T>(promise: Promise<T>, ms: number, message: string): Promise<T> {
  return new Promise<T>((resolve, reject) => {
    const timer = setTimeout(() => {
      reject(new Error(message));
    }, ms);
    promise.then(
      (value) => {
        clearTimeout(timer);
        resolve(value);
      },
      (error: unknown) => {
        clearTimeout(timer);
        reject(error);
      },
    );
  });
}

export function allowMemoryPackFallback(expectedSize: number): boolean {
  return expectedSize > 0 && expectedSize <= LARGE_PACK_MEMORY_LIMIT_BYTES;
}

export function errorMessage(error: unknown, fallback: string): string {
  if (error instanceof Error && error.message) return error.message;
  const text = String(error ?? "").trim();
  return text || fallback;
}
