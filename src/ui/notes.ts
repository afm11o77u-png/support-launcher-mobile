import { DEVICE_MOBILE } from "../domain/constants";
import {
  columnHeader,
  deleteColumn,
  deleteRow,
  getCell,
  insertColumn,
  insertRow,
  setCell,
} from "../domain/grid";
import {
  createNote,
  isCanvasNote,
  isGridNote,
  isProtectedNote,
  kindBadge,
  markNoteDeleted,
  nextBox,
  normalizeNoteScope,
  visibleNotes,
  type Note,
  type NoteBox,
  type NoteScope,
} from "../domain/notes";
import { nowIso } from "../domain/time";
import { clear, h } from "./dom";

export interface NotesHandle {
  setNotes(notes: Note[]): void;
  getNotes(): Note[];
  flush(): Note[];
  editingSnapshot(): Note | null;
  onChange(listener: (notes: Note[]) => void): void;
  onSave(listener: () => void): void;
}

type KindFilter = "all" | "text" | "canvas" | "grid";

export function mountNotes(root: HTMLElement): NotesHandle {
  let notes: Note[] = [];
  let draft: Note | null = null;
  let scope: NoteScope = "personal";
  let filter: KindFilter = "all";
  let query = "";
  let showSecrets = false;
  let listener: (notes: Note[]) => void = () => undefined;
  let saveListener: () => void = () => undefined;
  let publishTimer = 0;

  const listView = h("div", { class: "stack" });
  const editorView = h("div", { class: "stack", hidden: true });
  const scopeTabs = h("div", { class: "scope-tabs", attrs: { role: "tablist", "aria-label": "メモの枠" } });
  for (const item of [
    { id: "personal" as const, label: "私用" },
    { id: "work" as const, label: "仕事用" },
  ]) {
    const tab = h("button", { class: "scope-tab", type: "button", text: item.label, attrs: { "data-scope": item.id } });
    tab.addEventListener("click", () => {
      if (scope === item.id) return;
      scope = item.id;
      renderList();
    });
    scopeTabs.append(tab);
  }
  const search = h("input", { attrs: { placeholder: "メモを検索" } });
  const chips = h("div", { class: "chips" });
  const actions = h("div", { class: "row" });
  const listBody = h("div", { class: "stack" });
  listView.append(scopeTabs, search, chips, actions, listBody);
  root.append(listView, editorView);
  search.addEventListener("input", () => {
    query = search.value;
    renderList();
  });
  for (const item of [
    { id: "all" as const, label: "すべて" },
    { id: "text" as const, label: "メモ帳" },
    { id: "canvas" as const, label: "自由枠" },
    { id: "grid" as const, label: "セル表" },
  ]) {
    const chip = h("button", { class: "chip", type: "button", text: item.label, attrs: { "data-kind": item.id } });
    chip.addEventListener("click", () => {
      filter = item.id;
      renderList();
    });
    chips.append(chip);
  }
  for (const kind of ["text", "canvas", "grid"] as const) {
    const label = kind === "text" ? "メモ帳" : kind === "canvas" ? "自由枠" : "セル表";
    const button = h("button", { class: "primary", type: "button", text: `+ ${label}` });
    button.addEventListener("click", () => {
      const created = createNote(kind, notes, nowIso(), DEVICE_MOBILE, scope);
      notes = [...notes, created];
      publish();
      openNote(created.id);
    });
    actions.append(button);
  }

  function publish(): void {
    window.clearTimeout(publishTimer);
    publishTimer = window.setTimeout(() => listener(notes.map((note) => structuredClone(note))), 250);
  }

  function upsertDraft(): void {
    if (!draft || isProtectedNote(draft)) return;
    const index = notes.findIndex((note) => note.id === draft!.id);
    const copy = structuredClone(draft);
    if (index >= 0) notes[index] = copy;
    else notes.push(copy);
    publish();
  }

  function touch(): void {
    if (!draft || isProtectedNote(draft)) return;
    const stamp = nowIso();
    draft.updatedAt = stamp;
    draft.updatedBy = DEVICE_MOBILE;
    if (draft.grid) draft.grid.updatedAt = stamp;
    upsertDraft();
  }

  function openNote(id: string): void {
    const found = notes.find((note) => note.id === id && !note.deleted);
    if (!found) return;
    draft = structuredClone(found);
    showSecrets = false;
    renderEditor();
    listView.hidden = true;
    editorView.hidden = false;
  }

  function closeEditor(): void {
    draft = null;
    editorView.hidden = true;
    listView.hidden = false;
    renderList();
  }

  function renderList(): void {
    clear(listBody);
    for (const tab of scopeTabs.querySelectorAll<HTMLButtonElement>(".scope-tab")) {
      tab.classList.toggle("active", tab.dataset.scope === scope);
    }
    for (const chip of chips.querySelectorAll<HTMLButtonElement>(".chip")) {
      chip.classList.toggle("active", chip.dataset.kind === filter);
    }
    const shown = visibleNotes(notes).filter((note) => {
      if (normalizeNoteScope(note.scope) !== scope) return false;
      if (filter === "text" && (isGridNote(note) || isCanvasNote(note))) return false;
      if (filter === "canvas" && !isCanvasNote(note)) return false;
      if (filter === "grid" && !isGridNote(note)) return false;
      if (!query.trim()) return true;
      return note.title.toLowerCase().includes(query.trim().toLowerCase());
    });
    if (!shown.length) listBody.append(h("p", { class: "empty", text: "メモはありません。上のボタンから追加できます。" }));
    for (const note of shown) {
      const button = h("button", { class: "note-card", type: "button" });
      const body = h("div", { class: "grow" });
      body.append(h("strong", { text: note.title || "無題" }));
      const meta = h("div", { class: "muted" });
      meta.append(h("span", { class: "badge", text: isProtectedNote(note) ? "保護" : kindBadge(note) }));
      body.append(meta);
      button.append(body);
      button.addEventListener("click", () => openNote(note.id));
      listBody.append(button);
    }
  }

  function renderEditor(): void {
    clear(editorView);
    if (!draft) return;
    const back = h("button", { class: "ghost", type: "button", text: "一覧へ" });
    back.addEventListener("click", closeEditor);
    const remove = h("button", { class: "danger", type: "button", text: "削除" });
    remove.disabled = isProtectedNote(draft);
    remove.addEventListener("click", () => {
      if (!draft || isProtectedNote(draft)) return;
      if (!confirm("このメモを削除しますか？ PC と同期するとゴミ箱扱いになります。")) return;
      const deleted = markNoteDeleted(draft, nowIso());
      notes = notes.map((note) => (note.id === deleted.id ? deleted : note));
      publish();
      closeEditor();
    });
    editorView.append(h("div", { class: "editor-bar" }, back, h("span", { class: "badge", text: kindBadge(draft) }), remove));
    if (isProtectedNote(draft)) {
      editorView.append(
        h("h2", { class: "g-h2", text: draft.title || "保護されたメモ" }),
        h("p", {
          class: "banner",
          text: "このメモは PC でパスワード保護されています。スマホでは中身を変更せず、同期時もそのまま保持します。",
        }),
      );
      return;
    }
    const title = h("input", { attrs: { placeholder: "タイトル" } });
    title.value = draft.title;
    title.addEventListener("input", () => {
      if (!draft) return;
      draft.title = title.value;
      touch();
    });
    editorView.append(fieldLabel("タイトル", title));
    const scopeRow = h("div", { class: "field" });
    const editorScopeTabs = h("div", { class: "scope-tabs", attrs: { role: "group", "aria-label": "枠" } });
    const currentScope = normalizeNoteScope(draft.scope);
    const scopeButtons: HTMLButtonElement[] = [];
    for (const item of [
      { id: "personal" as const, label: "私用" },
      { id: "work" as const, label: "仕事用" },
    ]) {
      const btn = h("button", {
        class: `scope-tab${currentScope === item.id ? " active" : ""}`,
        type: "button",
        text: item.label,
        attrs: { "data-scope": item.id },
      });
      btn.addEventListener("click", () => {
        if (!draft || normalizeNoteScope(draft.scope) === item.id) return;
        draft.scope = item.id;
        for (const other of scopeButtons) {
          other.classList.toggle("active", other.dataset.scope === item.id);
        }
        touch();
      });
      scopeButtons.push(btn);
      editorScopeTabs.append(btn);
    }
    scopeRow.append(h("span", { text: "枠" }), editorScopeTabs);
    editorView.append(scopeRow);
    if (!isGridNote(draft) && !isCanvasNote(draft)) renderText();
    else if (draft.body) renderText();
    if (isCanvasNote(draft)) renderCanvas();
    if (isGridNote(draft) && draft.grid) renderGrid();
    if (draft.secrets.length) renderSecrets();
    const save = h("button", { class: "primary", type: "button", text: "保存して同期対象にする" });
    save.addEventListener("click", () => {
      upsertDraft();
      listener(notes.map((note) => structuredClone(note)));
      closeEditor();
      saveListener();
    });
    editorView.append(save, h("p", { class: "muted", text: "右上の「同期」で Google ドライブの notes.json に反映します。" }));
  }

  function renderText(): void {
    if (!draft) return;
    const body = h("textarea", { attrs: { placeholder: "本文" } });
    body.value = draft.body;
    body.addEventListener("input", () => {
      if (!draft) return;
      draft.body = body.value;
      touch();
    });
    editorView.append(fieldLabel(isCanvasNote(draft) || isGridNote(draft) ? "本文（保持）" : "本文", body));
  }

  function renderCanvas(): void {
    if (!draft) return;
    const tools = h("div", { class: "row" });
    const add = h("button", { class: "ghost", type: "button", text: "枠を追加" });
    add.addEventListener("click", () => {
      if (!draft) return;
      draft.boxes = [...draft.boxes, nextBox(draft)];
      touch();
      renderEditor();
    });
    tools.append(add);
    const sizer = h("div", { class: "canvas-sizer" });
    const stage = h("div", { class: "canvas-stage" });
    sizer.append(stage);
    editorView.append(tools, sizer);
    const paint = () => {
      const scale = Math.max(0.28, sizer.clientWidth / 900);
      const height = Math.max(640, ...draft!.boxes.map((box) => box.y + box.height + 32), 640);
      sizer.style.height = `${height * scale}px`;
      stage.style.height = `${height}px`;
      stage.style.transform = `scale(${scale})`;
      return scale;
    };
    const scale = paint();
    for (const box of draft.boxes) stage.append(renderBox(box, () => paint()));
    window.addEventListener("resize", paint, { once: true });
    void scale;
  }

  function renderBox(box: NoteBox, rescale: () => number): HTMLElement {
    const node = h("div", { class: "box" });
    node.style.left = `${box.x}px`;
    node.style.top = `${box.y}px`;
    node.style.width = `${box.width}px`;
    node.style.height = `${box.height}px`;
    const title = h("input", { attrs: { placeholder: "枠の名前" } });
    title.value = box.title;
    title.addEventListener("input", () => {
      box.title = title.value;
      touch();
    });
    const remove = h("button", { class: "danger", type: "button", text: "×" });
    remove.addEventListener("click", () => {
      if (!draft) return;
      draft.boxes = draft.boxes.filter((item) => item.id !== box.id);
      touch();
      renderEditor();
    });
    const header = h("header");
    header.append(title, remove);
    header.addEventListener("pointerdown", (event) => {
      const target = event.target;
      if (target instanceof HTMLElement && target.closest("input, button")) return;
      event.preventDefault();
      const scale = rescale();
      const startX = event.clientX;
      const startY = event.clientY;
      const originX = box.x;
      const originY = box.y;
      const move = (ev: PointerEvent) => {
        box.x = Math.max(0, originX + (ev.clientX - startX) / scale);
        box.y = Math.max(0, originY + (ev.clientY - startY) / scale);
        node.style.left = `${box.x}px`;
        node.style.top = `${box.y}px`;
      };
      const up = () => {
        header.removeEventListener("pointermove", move);
        touch();
      };
      header.addEventListener("pointermove", move);
      header.addEventListener("pointerup", up, { once: true });
      header.setPointerCapture(event.pointerId);
    });
    const text = h("textarea");
    text.value = box.text;
    text.addEventListener("input", () => {
      box.text = text.value;
      touch();
    });
    const resize = h("div", { class: "resize" });
    resize.addEventListener("pointerdown", (event) => {
      event.preventDefault();
      event.stopPropagation();
      const scale = rescale();
      const startX = event.clientX;
      const startY = event.clientY;
      const originW = box.width;
      const originH = box.height;
      const move = (ev: PointerEvent) => {
        box.width = Math.max(80, originW + (ev.clientX - startX) / scale);
        box.height = Math.max(50, originH + (ev.clientY - startY) / scale);
        node.style.width = `${box.width}px`;
        node.style.height = `${box.height}px`;
      };
      const up = () => {
        resize.removeEventListener("pointermove", move);
        touch();
      };
      resize.addEventListener("pointermove", move);
      resize.addEventListener("pointerup", up, { once: true });
      resize.setPointerCapture(event.pointerId);
    });
    node.append(header, text, resize);
    return node;
  }

  function renderGrid(): void {
    if (!draft?.grid) return;
    const grid = draft.grid;
    const tools = h("div", { class: "row" });
    const addRow = h("button", { class: "ghost", type: "button", text: "行を追加" });
    const delRow = h("button", { class: "ghost", type: "button", text: "末尾行を削除" });
    const addCol = h("button", { class: "ghost", type: "button", text: "列を追加" });
    const delCol = h("button", { class: "ghost", type: "button", text: "末尾列を削除" });
    addRow.addEventListener("click", () => mutateGrid((current) => insertRow(current, current.rowCount, nowIso())));
    delRow.addEventListener("click", () => mutateGrid((current) => deleteRow(current, current.rowCount - 1, nowIso())));
    addCol.addEventListener("click", () => mutateGrid((current) => insertColumn(current, current.columnCount, nowIso())));
    delCol.addEventListener("click", () => mutateGrid((current) => deleteColumn(current, current.columnCount - 1, nowIso())));
    tools.append(addRow, delRow, addCol, delCol);
    const wrap = h("div", { class: "grid-wrap" });
    const table = h("table", { class: "grid" });
    const head = h("tr");
    head.append(h("th", { text: "" }));
    for (let col = 0; col < grid.columnCount; col++) head.append(h("th", { text: columnHeader(col) }));
    const thead = h("thead");
    thead.append(head);
    const tbody = h("tbody");
    for (let row = 0; row < grid.rowCount; row++) {
      const tr = h("tr");
      tr.append(h("th", { text: String(row + 1) }));
      for (let col = 0; col < grid.columnCount; col++) {
        const input = h("input", { attrs: { "aria-label": `${columnHeader(col)}${row + 1}` } });
        input.value = getCell(grid, row, col);
        input.addEventListener("input", () => {
          if (!draft?.grid) return;
          draft.grid = setCell(draft.grid, row, col, input.value, nowIso());
          touch();
        });
        const td = h("td");
        td.append(input);
        tr.append(td);
      }
      tbody.append(tr);
    }
    table.append(thead, tbody);
    wrap.append(table);
    editorView.append(tools, wrap);
  }

  function mutateGrid(change: (grid: NonNullable<Note["grid"]>) => NonNullable<Note["grid"]>): void {
    if (!draft?.grid) return;
    draft.grid = change(draft.grid);
    touch();
    renderEditor();
  }

  function renderSecrets(): void {
    if (!draft) return;
    const toggle = h("button", { class: "ghost", type: "button", text: showSecrets ? "秘密の項目を隠す" : "秘密の項目を表示" });
    const box = h("div", { class: "secret" });
    toggle.addEventListener("click", () => {
      showSecrets = !showSecrets;
      renderEditor();
    });
    editorView.append(toggle);
    if (!showSecrets) return;
    for (const secret of draft.secrets) {
      const label = h("input", { attrs: { placeholder: "項目名" } });
      label.value = secret.label;
      const value = h("input", { type: "text", attrs: { placeholder: "値" } });
      value.value = secret.value;
      label.addEventListener("input", () => {
        secret.label = label.value;
        touch();
      });
      value.addEventListener("input", () => {
        secret.value = value.value;
        touch();
      });
      box.append(fieldLabel(secret.kind || "項目", label), value);
    }
    editorView.append(box);
  }

  renderList();

  return {
    setNotes(next) {
      notes = next.map((note) => structuredClone(note));
      if (draft) {
        const found = notes.find((note) => note.id === draft!.id && !note.deleted);
        if (!found) closeEditor();
        else {
          draft = structuredClone(found);
          renderEditor();
        }
      }
      renderList();
    },
    getNotes: () => notes.map((note) => structuredClone(note)),
    flush() {
      if (draft && !isProtectedNote(draft)) {
        const copy = structuredClone(draft);
        const index = notes.findIndex((note) => note.id === copy.id);
        if (index >= 0) notes[index] = copy;
        else notes.push(copy);
      }
      return notes.map((note) => structuredClone(note));
    },
    editingSnapshot: () => (draft ? structuredClone(draft) : null),
    onChange(next) {
      listener = next;
    },
    onSave(next) {
      saveListener = next;
    },
  };
}

function fieldLabel(label: string, input: HTMLElement): HTMLLabelElement {
  const wrap = h("label", { class: "field" });
  wrap.append(h("span", { text: label }), input);
  return wrap;
}
