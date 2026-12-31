import type { RomEntry } from "../domain/games";
import { h } from "../ui/dom";
import { resolveEmulatorDataPath } from "./offlineCache";
import type { WebGamesLibraryDb } from "./webLibraryDb";

interface EmulatorGameManager {
  getSaveFile?: () => Uint8Array | ArrayBuffer | null | undefined;
  getSaveFilePath?: () => string;
  loadSaveFiles?: () => void;
  getState?: () => Uint8Array | ArrayBuffer | null | undefined;
  loadState?: (state: Uint8Array) => void;
  setFastForwardRatio?: (ratio: number) => void;
  toggleFastForward?: (on: boolean) => void;
  FS?: {
    mkdirTree?: (path: string) => void;
    writeFile: (path: string, data: Uint8Array) => void;
  };
}

interface EmulatorInstance {
  gameManager?: EmulatorGameManager;
  audioContext?: AudioContext;
  Module?: {
    AL?: {
      currentCtx?: {
        audioCtx?: AudioContext;
      };
    };
  };
  toggleFastForward?: (on?: boolean) => void;
  setFastForward?: (on: boolean) => void;
  elements?: {
    buttons?: Record<string, HTMLElement>;
  };
}

interface EmulatorIframeWindow extends Window {
  EJS_emulator?: EmulatorInstance;
}

function unlockWebAudioOnGesture(): void {
  try {
    const AudioCtx =
      window.AudioContext ||
      (window as unknown as { webkitAudioContext?: typeof AudioContext }).webkitAudioContext;
    if (!AudioCtx) return;
    const ctx = new AudioCtx();
    if (ctx.state === "suspended") {
      void ctx.resume().finally(() => {
        void ctx.close().catch(() => undefined);
      });
    } else {
      void ctx.close().catch(() => undefined);
    }
  } catch {
    /* ignore audio unlock errors */
  }
}

function toUint8Array(data: Uint8Array | ArrayBuffer | null | undefined): Uint8Array | null {
  if (!data) return null;
  if (data instanceof Uint8Array) return data.byteLength > 0 ? new Uint8Array(data) : null;
  if (data instanceof ArrayBuffer) return data.byteLength > 0 ? new Uint8Array(data.slice(0)) : null;
  return null;
}

function buildEmulatorSrcDoc(opts: {
  core: "nes" | "snes";
  gameUrl: string;
  gameName: string;
  dataPath: string;
}): string {
  const safeCore = JSON.stringify(opts.core);
  const safeGameUrl = JSON.stringify(opts.gameUrl);
  const safeGameName = JSON.stringify(opts.gameName);
  const safeDataPath = JSON.stringify(opts.dataPath);
  const loaderUrl = `${opts.dataPath}loader.js`;

  return `<!doctype html>
<html lang="ja">
<head>
<meta charset="UTF-8" />
<meta name="viewport" content="width=device-width, initial-scale=1, maximum-scale=1, user-scalable=no, viewport-fit=cover" />
<style>
  html, body, #game {
    margin: 0;
    padding: 0;
    width: 100%;
    height: 100%;
    background: #000;
    overflow: hidden;
    touch-action: none;
    user-select: none;
    -webkit-user-select: none;
    -webkit-touch-callout: none;
    overscroll-behavior: none;
  }
</style>
</head>
<body>
<div id="game"></div>
<script>
  window.EJS_player = "#game";
  window.EJS_core = ${safeCore};
  window.EJS_pathtodata = ${safeDataPath};
  window.EJS_gameUrl = ${safeGameUrl};
  window.EJS_gameName = ${safeGameName};
  window.EJS_language = "ja-JA";
  window.EJS_color = "#2fbf9b";
  window.EJS_startOnLoaded = true;
  window.EJS_AdUrl = "";
  window.EJS_defaultOptions = {
    "save-state-location": "browser"
  };

  function resumeAudio() {
    try {
      var emu = window.EJS_emulator;
      if (emu && emu.audioContext && emu.audioContext.state === "suspended") {
        emu.audioContext.resume();
      }
      var alCtx = emu && emu.Module && emu.Module.AL && emu.Module.AL.currentCtx && emu.Module.AL.currentCtx.audioCtx;
      if (alCtx && alCtx.state === "suspended") {
        alCtx.resume();
      }
    } catch (e) {}
  }

  window.addEventListener("touchstart", resumeAudio, { capture: true, passive: true });
  window.addEventListener("pointerdown", resumeAudio, { capture: true, passive: true });
  window.addEventListener("click", resumeAudio, { capture: true, passive: true });
  window.addEventListener("contextmenu", function (e) { e.preventDefault(); });
  window.addEventListener("gesturestart", function (e) { e.preventDefault(); });

  window.EJS_onGameStart = function () {
    resumeAudio();
    try {
      window.parent.postMessage({ type: "slm-emu-ready" }, "*");
    } catch (e) {}
  };
</script>
<script src="${loaderUrl}" onerror="try{window.parent.postMessage({type:'slm-emu-error',message:'エミュレーターを読み込めませんでした。オンライン時にゲームタブの「オフライン準備」を実行してください。'},'*');}catch(e){}"></script>
</body>
</html>`;
}

export class WebEmulatorOverlay {
  private activeCleanup: (() => Promise<void>) | null = null;

  constructor(private readonly db: WebGamesLibraryDb) {}

  isOpen(): boolean {
    return this.activeCleanup !== null;
  }

  async launch(rom: RomEntry, onClosed: () => void): Promise<void> {
    if (rom.console === "ps") {
      throw new Error("PS (プレイステーション) は Android アプリのみ対応しています。");
    }
    // iOS Safari audio unlock inside direct user gesture call stack.
    unlockWebAudioOnGesture();

    if (this.activeCleanup) {
      await this.activeCleanup();
    }

    const romBlob = await this.db.getRomBlob(rom.console, rom.fileName);
    if (!romBlob) {
      throw new Error("ROM データが見つかりませんでした。もう一度追加してください。");
    }

    const initialSram = await this.db.getSram(rom.console, rom.fileName);
    await this.db.markPlayed(rom.console, rom.fileName, Date.now());

    const romBlobUrl = URL.createObjectURL(romBlob);
    const core: "nes" | "snes" = rom.console === "fc" ? "nes" : "snes";

    const overlay = h("div", {
      class: "emu-overlay",
      attrs: { role: "dialog", "aria-label": `${rom.title} プレイ画面` },
    });

    const bar = h("div", { class: "emu-bar" });
    const titleWrap = h("div", { class: "emu-title-wrap" });
    titleWrap.append(
      h("span", { class: "console-tag", text: rom.console.toUpperCase() }),
      h("span", { class: "emu-title", text: rom.title }),
    );

    const quickSaveBtn = h("button", {
      class: "emu-btn",
      type: "button",
      text: "クイックセーブ",
    }) as HTMLButtonElement;
    const quickLoadBtn = h("button", {
      class: "emu-btn",
      type: "button",
      text: "クイックロード",
    }) as HTMLButtonElement;
    const fastForwardBtn = h("button", {
      class: "emu-btn",
      type: "button",
      text: "早送り",
    }) as HTMLButtonElement;
    const exitBtn = h("button", {
      class: "emu-btn exit",
      type: "button",
      text: "ゲームを終了",
    }) as HTMLButtonElement;

    quickSaveBtn.disabled = true;
    quickLoadBtn.disabled = true;
    fastForwardBtn.disabled = true;

    const actions = h("div", { class: "emu-actions" }, quickSaveBtn, quickLoadBtn, fastForwardBtn, exitBtn);
    bar.append(titleWrap, actions);

    const toast = h("div", { class: "emu-toast", hidden: true });
    let toastTimer: number | null = null;
    const showToast = (msg: string) => {
      toast.textContent = msg;
      toast.hidden = false;
      if (toastTimer !== null) window.clearTimeout(toastTimer);
      toastTimer = window.setTimeout(() => {
        toast.hidden = true;
        toastTimer = null;
      }, 1800);
    };

    const stage = h("div", { class: "emu-stage" });
    const iframe = h("iframe", {
      class: "emu-frame",
      attrs: {
        title: rom.title,
        allow: "autoplay; fullscreen; gamepad",
      },
    }) as HTMLIFrameElement;

    stage.append(iframe);
    overlay.append(bar, toast, stage);
    document.body.classList.add("emu-active");
    document.body.append(overlay);

    let fastForwardOn = false;
    let closed = false;

    const getEmulator = (): EmulatorInstance | null => {
      try {
        const win = iframe.contentWindow as EmulatorIframeWindow | null;
        return win?.EJS_emulator ?? null;
      } catch {
        return null;
      }
    };

    const persistSram = async (): Promise<boolean> => {
      try {
        const emu = getEmulator();
        const bytes = toUint8Array(emu?.gameManager?.getSaveFile?.());
        if (!bytes) return false;
        await this.db.saveSram(rom.console, rom.fileName, bytes);
        return true;
      } catch {
        return false;
      }
    };

    const onMessage = (event: MessageEvent) => {
      if (event.source !== iframe.contentWindow) return;
      const data = event.data as { type?: string; message?: string } | null;
      if (data?.type === "slm-emu-error") {
        showToast(data.message || "エミュレーターを読み込めませんでした");
        return;
      }
      if (data?.type === "slm-emu-ready") {
        quickSaveBtn.disabled = false;
        quickLoadBtn.disabled = false;
        fastForwardBtn.disabled = false;
        if (initialSram && initialSram.byteLength > 0) {
          try {
            const gm = getEmulator()?.gameManager;
            if (gm?.FS && typeof gm.getSaveFilePath === "function") {
              const savePath = gm.getSaveFilePath();
              if (savePath) {
                const slash = savePath.lastIndexOf("/");
                if (slash > 0 && typeof gm.FS.mkdirTree === "function") {
                  try {
                    gm.FS.mkdirTree(savePath.slice(0, slash));
                  } catch {
                    /* ignore */
                  }
                }
                gm.FS.writeFile(savePath, initialSram);
                if (typeof gm.loadSaveFiles === "function") {
                  gm.loadSaveFiles();
                }
                showToast("セーブデータを読み込みました");
              }
            }
          } catch {
            /* ignore SRAM load failure */
          }
        }
      }
    };
    window.addEventListener("message", onMessage);

    const onVisibilityOrHide = () => {
      if (document.visibilityState === "hidden") {
        void persistSram();
      }
    };
    const onPageHide = () => {
      void persistSram();
    };
    document.addEventListener("visibilitychange", onVisibilityOrHide);
    window.addEventListener("pagehide", onPageHide);

    const autoSaveTimer = window.setInterval(() => {
      void persistSram();
    }, 15_000);

    quickSaveBtn.addEventListener("click", () => {
      void (async () => {
        try {
          const emu = getEmulator();
          const stateBytes = toUint8Array(emu?.gameManager?.getState?.());
          if (!stateBytes) {
            showToast("ステートを取得できませんでした");
            return;
          }
          await this.db.saveSaveState(rom.console, rom.fileName, stateBytes, 0);
          showToast("クイックセーブしました");
        } catch {
          showToast("クイックセーブに失敗しました");
        }
      })();
    });

    quickLoadBtn.addEventListener("click", () => {
      void (async () => {
        try {
          const stateBytes = await this.db.getSaveState(rom.console, rom.fileName, 0);
          if (!stateBytes) {
            showToast("クイックセーブがありません");
            return;
          }
          const emu = getEmulator();
          if (typeof emu?.gameManager?.loadState !== "function") {
            showToast("ステートを読み込めませんでした");
            return;
          }
          emu.gameManager.loadState(stateBytes);
          showToast("クイックロードしました");
        } catch {
          showToast("クイックロードに失敗しました");
        }
      })();
    });

    fastForwardBtn.addEventListener("click", () => {
      const emu = getEmulator();
      if (!emu) return;
      fastForwardOn = !fastForwardOn;
      fastForwardBtn.classList.toggle("active", fastForwardOn);
      fastForwardBtn.textContent = fastForwardOn ? "早送り中" : "早送り";
      try {
        if (typeof emu.gameManager?.setFastForwardRatio === "function") {
          emu.gameManager.setFastForwardRatio(fastForwardOn ? 3 : 1);
        }
        if (typeof emu.gameManager?.toggleFastForward === "function") {
          emu.gameManager.toggleFastForward(fastForwardOn);
        } else if (typeof emu.setFastForward === "function") {
          emu.setFastForward(fastForwardOn);
        } else if (typeof emu.toggleFastForward === "function") {
          emu.toggleFastForward(fastForwardOn);
        }
      } catch {
        /* ignore fast-forward fallback */
      }
    });

    const closeOverlay = async (): Promise<void> => {
      if (closed) return;
      closed = true;
      exitBtn.disabled = true;
      window.clearInterval(autoSaveTimer);
      if (toastTimer !== null) window.clearTimeout(toastTimer);
      window.removeEventListener("message", onMessage);
      document.removeEventListener("visibilitychange", onVisibilityOrHide);
      window.removeEventListener("pagehide", onPageHide);

      await persistSram();

      try {
        iframe.srcdoc = "";
        iframe.src = "about:blank";
      } catch {
        /* ignore */
      }
      iframe.remove();
      overlay.remove();
      document.body.classList.remove("emu-active");
      URL.revokeObjectURL(romBlobUrl);
      this.activeCleanup = null;
      onClosed();
    };

    this.activeCleanup = closeOverlay;
    exitBtn.addEventListener("click", () => {
      void closeOverlay();
    });

    iframe.srcdoc = buildEmulatorSrcDoc({
      core,
      gameUrl: romBlobUrl,
      gameName: rom.title,
      dataPath: resolveEmulatorDataPath(),
    });
  }
}
