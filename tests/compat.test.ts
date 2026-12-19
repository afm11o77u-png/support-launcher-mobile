import { describe, expect, it } from "vitest";
import { normalizeFolderName } from "../src/domain/constants";
import { childFileQuery, escapeDriveQuery, rootFolderQuery } from "../src/domain/driveQuery";
import { coerceBlockType, coerceCallout, lookupGuideImage, parseGuideDocument, parseGuideIndex } from "../src/domain/guides";
import { columnHeader, emptyGrid, getCell, insertColumn, setCell } from "../src/domain/grid";
import {
  createNote,
  mergeNotes,
  normalizeNoteScope,
  noteContentHash,
  parseNotesJson,
  serializeNotesDocument,
  type Note,
} from "../src/domain/notes";
import {
  buildResumeWatchUrl,
  formatPosition,
  shouldOfferResume,
  shouldUploadPlaybackState,
  type PlaybackState,
} from "../src/domain/playback";
import { sha256Hex } from "../src/domain/sha256";
import {
  deleteShortcutFolder,
  mergeShortcuts,
  type ShortcutBook,
  type ShortcutFolder,
  type ShortcutItem,
} from "../src/domain/shortcuts";
import { planNotesSync, planPlaybackSync, planShortcutsSync, serializePlayback } from "../src/domain/syncPlan";
import { addMs, compareUtc, DAY_MS, formatUtcIso, parseUtc } from "../src/domain/time";
import { parseShortcutLink, videoIdOf } from "../src/domain/youtubeUrl";

const t0 = "2026-12-18T00:00:00.0000000Z";
const t1 = "2026-12-18T00:05:00.0000000Z";
const t2 = "2026-12-18T00:10:00.0000000Z";

function note(partial: Partial<Note> & { id: string }): Note {
  return {
    title: "",
    body: "",
    kind: "text",
    scope: "personal",
    boxes: [],
    category: "",
    tags: [],
    secrets: [],
    order: 0,
    deleted: false,
    updatedAt: t0,
    ...partial,
  };
}

function folder(partial: Partial<ShortcutFolder> & { id: string }): ShortcutFolder {
  return { parentId: "", name: "", order: 0, deleted: false, updatedAt: t0, ...partial };
}

function item(partial: Partial<ShortcutItem> & { id: string }): ShortcutItem {
  return {
    folderId: "",
    url: "https://www.youtube.com/watch?v=11111111111",
    title: "",
    order: 0,
    deleted: false,
    updatedAt: t0,
    ...partial,
  };
}

describe("sha256 and time", () => {
  it("matches the published SHA-256 vectors", () => {
    expect(sha256Hex("abc")).toBe("BA7816BF8F01CFEA414140DE5DAE2223B00361A396177A9CB410FF61F20015AD");
    expect(sha256Hex("")).toBe("E3B0C44298FC1C149AFBF4C8996FB92427AE41E4649B934CA495991B7852B855");
  });

  it("writes UTC ISO and compares Z with +00:00", () => {
    expect(formatUtcIso(new Date(Date.UTC(2026, 11, 18, 3, 45, 0, 0)))).toBe("2026-12-18T03:45:00.0000000Z");
    expect(compareUtc("2026-12-18T03:45:00.0000000Z", "2026-12-18T03:45:00+00:00")).toBe(0);
    expect(compareUtc("2026-12-18T03:45:00.1234567Z", "2026-12-18T03:45:00.1230000Z")).toBeGreaterThan(0);
    expect(parseUtc("2026-12-18T03:45:00.0000000Z").ok).toBe(true);
  });
});

describe("playback adoption", () => {
  const mobile: PlaybackState = {
    schemaVersion: 1,
    videoId: "dQw4w9WgXcQ",
    title: "Test Video",
    positionSeconds: 125.4,
    updatedAt: t1,
    device: "mobile",
  };

  it("offers another device only when newer and not already watching", () => {
    expect(shouldOfferResume(mobile, { lastLocalSavedAt: t0 })).toBe(true);
    expect(shouldOfferResume({ ...mobile, device: "pc" }, { lastLocalSavedAt: t0 })).toBe(false);
    expect(shouldOfferResume(mobile, { lastLocalSavedAt: t0, lastAppliedRemoteAt: t1 })).toBe(false);
    expect(shouldOfferResume(mobile, { lastLocalSavedAt: t2 })).toBe(false);
    expect(shouldOfferResume(mobile, { currentVideoId: "dQw4w9WgXcQ", currentPositionSeconds: 120, lastLocalSavedAt: t0 })).toBe(false);
    expect(shouldOfferResume(mobile, { currentVideoId: "dQw4w9WgXcQ", currentPositionSeconds: 30, lastLocalSavedAt: t0 })).toBe(true);
    expect(shouldOfferResume(null, {})).toBe(false);
    expect(shouldOfferResume({ ...mobile, videoId: "" }, {})).toBe(false);
    expect(shouldOfferResume({ ...mobile, positionSeconds: Number.NaN }, {})).toBe(false);
  });

  it("from the phone, offers PC state and ignores the phone's own write", () => {
    expect(shouldOfferResume({ ...mobile, device: "pc" }, { localDevice: "mobile", lastLocalSavedAt: t0 })).toBe(true);
    expect(shouldOfferResume(mobile, { localDevice: "mobile", lastLocalSavedAt: t0 })).toBe(false);
  });

  it("does not upload over a newer remote state", () => {
    const local: PlaybackState = { schemaVersion: 1, videoId: "vid1", title: "", positionSeconds: 42, updatedAt: t0, device: "pc" };
    const newer: PlaybackState = { schemaVersion: 1, videoId: "vid2", title: "", positionSeconds: 99, updatedAt: t1, device: "mobile" };
    const older: PlaybackState = { ...newer, updatedAt: addMs(t0, -60_000) };
    expect(shouldUploadPlaybackState(local, null)).toBe(true);
    expect(shouldUploadPlaybackState(local, newer)).toBe(false);
    expect(shouldUploadPlaybackState(local, older)).toBe(true);
    expect(shouldUploadPlaybackState(local, local)).toBe(false);
    expect(shouldUploadPlaybackState(null, newer)).toBe(false);
  });

  it("builds the official resume URL and formats the position", () => {
    expect(buildResumeWatchUrl({ videoId: "abc12345678", positionSeconds: 3665.9 })).toBe(
      "https://www.youtube.com/watch?v=abc12345678&t=3665s",
    );
    expect(formatPosition(3665.9)).toBe("1:01:05");
    expect(formatPosition(125)).toBe("2:05");
    expect(formatPosition(-3)).toBe("0:00");
  });

  it("does not upload a corrupt remote playback file", () => {
    const local: PlaybackState = { schemaVersion: 1, videoId: "vid1", title: "日本語", positionSeconds: 12, updatedAt: t1, device: "mobile" };
    const plan = planPlaybackSync(local, "{", { localDevice: "mobile" });
    expect(plan.ok).toBe(false);
    const json = serializePlayback(local);
    expect(json).toContain("日本語");
    expect(json).not.toContain("\\u65e5");
  });
});

describe("notes merge", () => {
  it("keeps all three kinds and prefers the newer updatedAt", () => {
    const tNew = "2026-12-18T01:00:00.0000000Z";
    const textLocal = note({ id: "n-text", title: "Old", body: "old body", updatedAt: t0 });
    const textRemote = note({ id: "n-text", title: "New", body: "new body", updatedAt: tNew });
    const canvasLocal = note({
      id: "n-canvas",
      title: "Canvas",
      kind: "canvas",
      updatedAt: tNew,
      boxes: [{ id: "b1", title: "Box1", x: 10, y: 20, width: 200, height: 100, text: "hello" }],
    });
    const canvasRemote = note({ id: "n-canvas", title: "Canvas Old", kind: "canvas", updatedAt: t0 });
    const grid = setCell(emptyGrid(2, 2, t0), 0, 1, "cell01", t0);
    const gridRemote = note({ id: "n-grid", title: "Grid", kind: "grid", updatedAt: t0, grid });
    const expired = note({ id: "n-del", title: "Gone", deleted: true, updatedAt: addMs(t0, -100 * DAY_MS) });

    const res = mergeNotes([textLocal, canvasLocal, expired], [textRemote, canvasRemote, gridRemote], t0);
    expect(res.localChanged).toBe(true);
    expect(res.remoteChanged).toBe(true);
    expect(res.conflictsResolved).toBe(2);
    expect(res.merged).toHaveLength(3);
    expect(res.merged.find((entry) => entry.id === "n-text")?.body).toBe("new body");
    expect(res.merged.find((entry) => entry.id === "n-canvas")?.boxes[0]?.text).toBe("hello");
    expect(getCell(res.merged.find((entry) => entry.id === "n-grid")!.grid!, 0, 1)).toBe("cell01");
  });

  it("treats identical content as unchanged even if updatedAt differs", () => {
    const local = note({ id: "same", body: "本文", updatedAt: t0, updatedBy: "pc" });
    const remote = note({ id: "same", body: "本文", updatedAt: t1, updatedBy: "mobile" });
    const res = mergeNotes([local], [remote], t1);
    expect(res.conflictsResolved).toBe(0);
    expect(res.localChanged).toBe(false);
    expect(res.remoteChanged).toBe(false);
    expect(res.merged[0].updatedBy).toBe("mobile");
    expect(noteContentHash(local)).toBe(noteContentHash({ ...local, updatedAt: t2 }));
  });

  it("does not let an empty side wipe the other side", () => {
    const kept = note({ id: "keep", body: "残す", updatedAt: t0 });
    const res = mergeNotes([kept], [], t0);
    expect(res.merged.map((entry) => entry.id)).toEqual(["keep"]);
    expect(res.remoteChanged).toBe(true);
  });

  it("keeps a 90-day tombstone and drops a 100-day tombstone", () => {
    const keep = note({ id: "keep-del", deleted: true, updatedAt: addMs(t0, -90 * DAY_MS) });
    const drop = note({ id: "drop-del", deleted: true, updatedAt: addMs(t0, -100 * DAY_MS) });
    const res = mergeNotes([keep, drop], [], t0);
    expect(res.merged.map((entry) => entry.id)).toEqual(["keep-del"]);
  });

  it("preserves protected data, secrets, and unknown fields through parse and serialize", () => {
    const json = JSON.stringify({
      schemaVersion: 1,
      notes: [
        {
          id: "p1",
          title: "秘密",
          body: "",
          kind: "text",
          boxes: [],
          category: "",
          tags: [],
          secrets: [{ id: "s1", label: "ID", value: "abc", kind: "text" }],
          protectedData: "cipher",
          customFlag: 7,
          order: 0,
          deleted: false,
          updatedAt: t0,
        },
      ],
    });
    const parsed = parseNotesJson(json);
    expect(parsed.ok).toBe(true);
    if (!parsed.ok) return;
    expect(parsed.notes[0].protectedData).toBe("cipher");
    expect(parsed.notes[0].secrets[0].value).toBe("abc");
    expect(parsed.notes[0].extras?.customFlag).toBe(7);
    const again = serializeNotesDocument(parsed.notes, t0);
    expect(again).toContain("cipher");
    expect(again).toContain("customFlag");
    expect(again).toContain("abc");
  });

  it("does not upload when the remote note is newer, and does upload a newer local note", () => {
    const localOld = note({ id: "n1", body: "local-old", updatedAt: t0 });
    const remoteNew = note({ id: "n1", body: "remote-new", updatedAt: t1 });
    const other = note({ id: "n2", kind: "grid", grid: emptyGrid(2, 2, t0), updatedAt: t0 });
    const remoteJson = serializeNotesDocument([remoteNew, other], t0, "pc");
    const lost = planNotesSync([localOld], remoteJson, t1);
    expect(lost.ok).toBe(true);
    if (!lost.ok) return;
    expect(lost.uploadJson).toBeNull();
    expect(lost.merged.find((entry) => entry.id === "n1")?.body).toBe("remote-new");

    const localNew = note({ id: "n1", body: "local-new", updatedAt: t2 });
    const won = planNotesSync([localNew, other], remoteJson, t2);
    expect(won.ok).toBe(true);
    if (!won.ok) return;
    expect(won.uploadJson).toContain("local-new");
    expect(won.uploadJson).toContain("n2");
    expect(won.uploadJson).not.toContain("remote-new");
  });

  it("refuses to overwrite a corrupt notes.json", () => {
    const plan = planNotesSync([note({ id: "n1", body: "local" })], "{", t0);
    expect(plan.ok).toBe(false);
  });

  it("normalizes scope, hashes it, creates scoped notes, and syncs scope changes", () => {
    expect(normalizeNoteScope(undefined)).toBe("personal");
    expect(normalizeNoteScope("")).toBe("personal");
    expect(normalizeNoteScope("other")).toBe("personal");
    expect(normalizeNoteScope("work")).toBe("work");

    const parsed = parseNotesJson(
      JSON.stringify({
        schemaVersion: 1,
        notes: [
          { id: "n-legacy", title: "Legacy", body: "", kind: "text", updatedAt: t0 },
          { id: "n-empty", title: "Empty", body: "", kind: "text", scope: "", updatedAt: t0 },
          { id: "n-unknown", title: "Unknown", body: "", kind: "text", scope: "team", updatedAt: t0 },
          { id: "n-work", title: "Work", body: "", kind: "text", scope: "work", updatedAt: t0 },
        ],
      }),
    );
    expect(parsed.ok).toBe(true);
    if (!parsed.ok) return;
    expect(parsed.notes.map((entry) => entry.scope)).toEqual(["personal", "personal", "personal", "work"]);
    expect(parsed.notes[3].extras?.scope).toBeUndefined();

    const personal = note({ id: "s1", title: "Same", scope: "personal", updatedAt: t0 });
    const work = note({ id: "s1", title: "Same", scope: "work", updatedAt: t1 });
    expect(noteContentHash(personal)).not.toBe(noteContentHash(work));
    expect(noteContentHash({ ...personal, scope: "" as Note["scope"] })).toBe(noteContentHash(personal));

    const createdDefault = createNote("text", [], t0);
    const createdWork = createNote("grid", [createdDefault], t0, "mobile", "work");
    expect(createdDefault.scope).toBe("personal");
    expect(createdWork.scope).toBe("work");

    const remoteJson = serializeNotesDocument([personal], t0, "pc");
    const plan = planNotesSync([work], remoteJson, t1);
    expect(plan.ok).toBe(true);
    if (!plan.ok) return;
    expect(plan.conflictsResolved).toBe(1);
    expect(plan.merged[0].scope).toBe("work");
    expect(plan.uploadJson).toContain('"scope": "work"');
  });
});

describe("youtube shortcuts", () => {
  it("three-way merge adds the remote-only item", () => {
    const local: ShortcutBook = {
      folders: [folder({ id: "f1", name: "Music" })],
      items: [item({ id: "i1", folderId: "f1", title: "Song 1" })],
    };
    const remote: ShortcutBook = {
      folders: [folder({ id: "f1", name: "Music" })],
      items: [
        item({ id: "i1", folderId: "f1", title: "Song 1" }),
        item({ id: "i2", folderId: "f1", url: "https://www.youtube.com/watch?v=22222222222", title: "Song 2", updatedAt: t1 }),
      ],
    };
    const res = mergeShortcuts(local, remote, {}, t2);
    expect(res.book.items).toHaveLength(2);
    expect(res.book.items.some((entry) => entry.id === "i2")).toBe(true);
    const plan = planShortcutsSync(local, JSON.stringify({ folders: remote.folders, items: remote.items }), {}, t2);
    expect(plan.ok).toBe(true);
    if (!plan.ok) return;
    expect(plan.uploadJson).toBeNull();
    expect(plan.localChanged).toBe(true);
  });

  it("prefers an edit over a newer delete when both sides changed", () => {
    const baseItem = item({ id: "i1", title: "Song" });
    const local: ShortcutBook = { folders: [], items: [{ ...baseItem, deleted: true, updatedAt: t2 }] };
    const remote: ShortcutBook = { folders: [], items: [{ ...baseItem, title: "Edited", updatedAt: t1 }] };
    const res = mergeShortcuts(local, remote, {}, t2);
    expect(res.book.items[0].deleted).toBe(false);
    expect(res.book.items[0].title).toBe("Edited");
  });

  it("keeps a local delete when the remote copy did not change since the last sync", () => {
    const baseItem = item({ id: "i1", title: "Song" });
    const first = mergeShortcuts({ folders: [], items: [baseItem] }, { folders: [], items: [baseItem] }, {}, t0);
    const local: ShortcutBook = { folders: [], items: [{ ...baseItem, deleted: true, updatedAt: t1 }] };
    const remote: ShortcutBook = { folders: [], items: [baseItem] };
    const res = mergeShortcuts(local, remote, first.newBase, t1);
    expect(res.book.items[0].deleted).toBe(true);
  });

  it("drops shortcut tombstones only after 180 days", () => {
    const recent = item({ id: "recent", deleted: true, updatedAt: addMs(t0, -100 * DAY_MS) });
    const old = item({ id: "old", deleted: true, updatedAt: addMs(t0, -181 * DAY_MS) });
    const res = mergeShortcuts({ folders: [], items: [recent, old] }, { folders: [], items: [] }, {}, t0);
    expect(res.book.items.map((entry) => entry.id)).toEqual(["recent"]);
  });

  it("tombstones a folder and its items instead of deleting the rows", () => {
    const book: ShortcutBook = {
      folders: [folder({ id: "f1", name: "Music" }), folder({ id: "f2", parentId: "f1", name: "Live" })],
      items: [item({ id: "i1", folderId: "f2", title: "Song" })],
    };
    const next = deleteShortcutFolder(book, "f1", t1);
    expect(next.folders.every((entry) => entry.deleted)).toBe(true);
    expect(next.items[0].deleted).toBe(true);
    expect(next.items[0].updatedBy).toBe("mobile");
  });
});

describe("guides, urls, grid, drive query", () => {
  it("reads numeric and named block types and finds images case-insensitively", () => {
    expect(coerceBlockType("Heading1")).toBe(0);
    expect(coerceBlockType("ImageRow")).toBe(4);
    expect(coerceCallout("Warn")).toBe(2);
    expect(lookupGuideImage({ "images/img-1.png": "data:image/png;base64,AAA" }, "images/IMG-1.PNG")).toBe(
      "data:image/png;base64,AAA",
    );
    const index = parseGuideIndex(JSON.stringify({ guides: [{ id: "g1", title: "手順", order: 1, fileName: "g1.json" }] }));
    expect(index.ok).toBe(true);
    const doc = parseGuideDocument(
      JSON.stringify({
        id: "g1",
        document: { title: "手順", blocks: [{ type: 0, text: "見出し" }] },
        images: { "images/a.png": "data:image/png;base64,AAA" },
      }),
    );
    expect(doc.ok).toBe(true);
    if (doc.ok) expect(doc.document.document.blocks[0].type).toBe(0);
  });

  it("extracts YouTube ids and canonical shortcut URLs", () => {
    expect(videoIdOf("dQw4w9WgXcQ")).toBe("dQw4w9WgXcQ");
    expect(videoIdOf("https://youtu.be/dQw4w9WgXcQ")).toBe("dQw4w9WgXcQ");
    expect(videoIdOf("https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=12")).toBe("dQw4w9WgXcQ");
    expect(videoIdOf("https://www.youtube.com/shorts/dQw4w9WgXcQ")).toBe("dQw4w9WgXcQ");
    expect(parseShortcutLink("https://example.com/watch?v=dQw4w9WgXcQ")).toBeNull();
    expect(parseShortcutLink("https://youtu.be/dQw4w9WgXcQ")?.url).toBe("https://www.youtube.com/watch?v=dQw4w9WgXcQ");
  });

  it("inserts a grid column without shifting the wrong cells", () => {
    let grid = emptyGrid(2, 2, t0);
    grid = setCell(grid, 0, 0, "a", t0);
    grid = setCell(grid, 0, 1, "b", t0);
    grid = setCell(grid, 1, 0, "c", t0);
    grid = setCell(grid, 1, 1, "d", t0);
    const next = insertColumn(grid, 1, t1);
    expect(next.columnCount).toBe(3);
    expect(next.cells).toEqual(["a", "", "b", "c", "", "d"]);
    expect(columnHeader(0)).toBe("A");
    expect(columnHeader(25)).toBe("Z");
    expect(columnHeader(26)).toBe("AA");
  });

  it("escapes Drive queries the same way as the PC client", () => {
    expect(escapeDriveQuery("O'Reilly")).toBe("O\\'Reilly");
    expect(rootFolderQuery("SupportLauncherSync")).toContain("name = 'SupportLauncherSync'");
    expect(rootFolderQuery("SupportLauncherSync")).toContain("'root' in parents");
    expect(childFileQuery("folder", "youtube-state.json")).toContain("youtube-state.json");
    expect(normalizeFolderName("  ")).toBe("SupportLauncherSync");
    expect(normalizeFolderName(" MySync ")).toBe("MySync");
  });
});
