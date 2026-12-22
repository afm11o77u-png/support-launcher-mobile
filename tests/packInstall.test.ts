import { describe, expect, it } from "vitest";
import { Sha256Hasher, sha256Bytes, sha256Hex } from "../src/domain/sha256";
import { allowMemoryPackFallback, withTimeout } from "../src/emulator/asyncTimeout";
import { buildSevenZipStoreLayout, parseSevenZipSltList } from "../src/emulator/sevenZipList";

describe("streaming sha256", () => {
  it("matches one-shot hashing across chunk boundaries", () => {
    const bytes = new TextEncoder().encode("abcdefghijklmnopqrstuvwxyz0123456789");
    const streamed = new Sha256Hasher();
    streamed.update(bytes.subarray(0, 10));
    streamed.update(bytes.subarray(10, 33));
    streamed.update(bytes.subarray(33));
    expect(Array.from(streamed.digest())).toEqual(Array.from(sha256Bytes(bytes)));
  });

  it("keeps the existing text hash helper unchanged", () => {
    expect(sha256Hex("abc")).toBe("BA7816BF8F01CFEA414140DE5DAE2223B00361A396177A9CB410FF61F20015AD");
    expect(sha256Hex("")).toBe("E3B0C44298FC1C149AFBF4C8996FB92427AE41E4649B934CA495991B7852B855");
  });
});

describe("7z listing parser", () => {
  it("reads file paths and sizes from 7z -slt output", () => {
    const text = `
Listing archive: pack.7z
--
Path = pack.7z
Type = 7z
Solid = +

----------
Path = hello.sfc
Size = 11
Attributes = A -rw-rw-rw-

Path = sub/nested.sfc
Size = 6
Attributes = A -rw-rw-rw-

Path = docs
Size = 0
Folder = +
Attributes = D drwxrwxrwx
`;
    const entries = parseSevenZipSltList(text);
    expect(entries).toEqual([
      { path: "hello.sfc", size: 11 },
      { path: "sub/nested.sfc", size: 6 },
    ]);
    const layout = buildSevenZipStoreLayout(entries);
    expect(layout.totalSize).toBe(17);
    expect(layout.byPath.get("sub/nested.sfc")).toEqual({
      path: "sub/nested.sfc",
      offset: 11,
      size: 6,
    });
  });
});

describe("pack download safeguards", () => {
  it("allows memory fallback only for small packs", () => {
    expect(allowMemoryPackFallback(8 * 1024 * 1024)).toBe(true);
    expect(allowMemoryPackFallback(64 * 1024 * 1024)).toBe(true);
    expect(allowMemoryPackFallback(64 * 1024 * 1024 + 1)).toBe(false);
    expect(allowMemoryPackFallback(1153433600)).toBe(false);
    expect(allowMemoryPackFallback(0)).toBe(false);
  });

  it("rejects hung operations after the timeout", async () => {
    await expect(withTimeout(new Promise(() => undefined), 20, "準備がタイムアウトしました。")).rejects.toThrow(
      "準備がタイムアウトしました。",
    );
  });
});
