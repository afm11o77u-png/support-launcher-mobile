import {
  emptyGamesState,
  filterRoms,
  recentRoms,
  type EmulatorProgress,
  type GameConsole,
  type GamesState,
  type RomEntry,
} from "../domain/games";
import type { OfflineCacheUiState } from "../emulator/offlineCache";
import { clear, h } from "./dom";

export interface GamesHandle {
  setState(state: GamesState): void;
  setProgress(progress: EmulatorProgress): void;
  setOfflineStatus(status: OfflineCacheUiState): void;
  onInstallPack(listener: (consoleId: GameConsole) => void): void;
  onCancelInstall(listener: () => void): void;
  onDeletePack(listener: (consoleId: GameConsole) => void): void;
  onLaunchGame(listener: (rom: RomEntry) => void): void;
  onToggleFavorite(listener: (rom: RomEntry) => void): void;
  onImportFiles(listener: (files: File[]) => void): void;
  onImportPsRoms(listener: () => void): void;
  onDownloadNasGame(listener: (rom: RomEntry) => void): void;
  onDeletePsGame(listener: (rom: RomEntry) => void): void;
  onPrepareOffline(listener: () => void): void;
}

const PAGE_SIZE = 120;

export function mountGames(root: HTMLElement, isAndroid: boolean): GamesHandle {
  let state: GamesState = emptyGamesState();
  let progress: EmulatorProgress | null = null;
  let consoleFilter: "all" | GameConsole = "all";
  let favoritesOnly = false;
  let viewMode: "grid" | "list" = "grid";
  let searchQuery = "";
  let visibleLimit = PAGE_SIZE;

  let installListener: (consoleId: GameConsole) => void = () => undefined;
  let cancelListener: () => void = () => undefined;
  let deleteListener: (consoleId: GameConsole) => void = () => undefined;
  let launchListener: (rom: RomEntry) => void = () => undefined;
  let favoriteListener: (rom: RomEntry) => void = () => undefined;
  let importFilesListener: (files: File[]) => void = () => undefined;
  let importPsRomsListener: () => void = () => undefined;
  let downloadNasListener: (rom: RomEntry) => void = () => undefined;
  let deletePsGameListener: (rom: RomEntry) => void = () => undefined;
  let prepareOfflineListener: () => void = () => undefined;

  let offlineStatus: OfflineCacheUiState = {
    supported: true,
    ready: false,
    preparing: false,
    cachedCount: 0,
    totalCount: 0,
    message: "オフライン状態を確認中…",
  };

  const offlineSection = h("div", { class: "offline-ready-bar", hidden: isAndroid });
  const offlineBadge = h("span", { class: "pack-badge", text: "オフライン起動：確認中" });
  const offlineDetail = h("span", { class: "muted", text: offlineStatus.message });
  const offlineBtn = h("button", {
    class: "primary",
    type: "button",
    text: "オフライン準備",
  }) as HTMLButtonElement;
  offlineBtn.addEventListener("click", () => prepareOfflineListener());
  if (!isAndroid) {
    const offlineInfo = h("div", { class: "offline-ready-info" });
    const offlineHead = h("div", { class: "pack-head" });
    offlineHead.append(h("strong", { text: "オフライン動作（FC / SFC）" }), offlineBadge);
    offlineInfo.append(offlineHead, offlineDetail);
    offlineSection.append(offlineInfo, offlineBtn);
  }

  function renderOfflineStatus(): void {
    if (isAndroid) return;
    offlineSection.classList.toggle("error", Boolean(offlineStatus.error));
    if (offlineStatus.preparing) {
      offlineBadge.className = "pack-badge";
      offlineBadge.textContent = "オフライン準備中…";
      offlineBtn.disabled = true;
      offlineBtn.textContent = "準備中…";
    } else if (!offlineStatus.supported) {
      offlineBadge.className = "pack-badge";
      offlineBadge.textContent = "オフライン起動：非対応";
      offlineBtn.disabled = true;
      offlineBtn.textContent = "オフライン準備";
    } else if (offlineStatus.ready) {
      offlineBadge.className = "pack-badge ok";
      offlineBadge.textContent = "オフライン起動：準備完了";
      offlineBtn.disabled = false;
      offlineBtn.textContent = "オフライン準備";
    } else {
      offlineBadge.className = "pack-badge";
      offlineBadge.textContent =
        offlineStatus.totalCount > 0
          ? `オフライン起動：未準備 (${offlineStatus.cachedCount}/${offlineStatus.totalCount})`
          : "オフライン起動：未準備";
      offlineBtn.disabled = false;
      offlineBtn.textContent = "オフライン準備";
    }
    offlineDetail.textContent = offlineStatus.error || offlineStatus.message;
  }

  const manualSection = h("div", { class: "game-manual-bar", hidden: isAndroid });
  const manualFileInput = h("input", {
    hidden: true,
    attrs: {
      type: "file",
      multiple: "",
      accept: ".nes,.fds,.unf,.unif,.sfc,.smc,.fig,.swc,.bs,.zip",
    },
  }) as HTMLInputElement;
  const manualAddBtn = h("button", {
    class: "primary",
    type: "button",
    text: "ROMファイルを追加",
  }) as HTMLButtonElement;
  manualAddBtn.addEventListener("click", () => {
    manualFileInput.value = "";
    manualFileInput.click();
  });
  manualFileInput.addEventListener("change", () => {
    const selected = manualFileInput.files ? Array.from(manualFileInput.files) : [];
    if (selected.length > 0) importFilesListener(selected);
  });
  if (!isAndroid) {
    const info = h("div", { class: "game-manual-info" });
    info.append(
      h("strong", { text: "ローカルから ROM を追加" }),
      h("span", {
        class: "muted",
        text: ".nes / .sfc / .smc / .zip（複数選択可）を端末の「ファイル」から追加できます",
      }),
    );
    manualSection.append(info, manualAddBtn, manualFileInput);
  }

  const packSection = h("div", { class: "game-packs" });
  const progressBox = h("div", { class: "game-progress", hidden: true });
  const recentSection = h("div", { class: "stack", hidden: true });
  const controlsSection = h("div", { class: "stack game-controls-sticky" });
  const listSection = h("div", { class: "stack" });

  const searchWrap = h("div", { class: "search-input-wrap" });
  const searchInput = h("input", {
    attrs: {
      type: "search",
      placeholder: "タイトル検索（ひらがな・カタカナ対応）",
      "aria-label": "ゲームタイトル検索",
    },
  }) as HTMLInputElement;

  const clearSearchBtn = h("button", {
    class: "search-clear-btn",
    type: "button",
    text: "×",
    hidden: true,
    attrs: { "aria-label": "検索をクリア" },
  }) as HTMLButtonElement;

  searchWrap.append(searchInput, clearSearchBtn);

  function updateClearButton(): void {
    clearSearchBtn.hidden = searchQuery.length === 0;
  }

  function scrollListToTop(): void {
    if (typeof window === "undefined") return;
    const controlsRect = controlsSection.getBoundingClientRect();
    const listRect = listSection.getBoundingClientRect();
    const gap = 12;
    if (listRect.top < controlsRect.bottom + gap) {
      const targetY = Math.max(0, window.scrollY + (listRect.top - controlsRect.bottom - gap));
      window.scrollTo({ top: targetY, behavior: "auto" });
    }
  }

  searchInput.addEventListener("input", () => {
    searchQuery = searchInput.value;
    visibleLimit = PAGE_SIZE;
    updateClearButton();
    renderRomList();
    scrollListToTop();
    if (document.activeElement !== searchInput) {
      searchInput.focus({ preventScroll: true });
    }
  });

  clearSearchBtn.addEventListener("click", () => {
    searchInput.value = "";
    searchQuery = "";
    visibleLimit = PAGE_SIZE;
    updateClearButton();
    renderRomList();
    scrollListToTop();
    searchInput.focus({ preventScroll: true });
  });

  if (isAndroid) {
    root.append(packSection, progressBox, recentSection, controlsSection, listSection);
  } else {
    root.append(offlineSection, manualSection, packSection, progressBox, recentSection, controlsSection, listSection);
  }

  function renderPacks(): void {
    clear(packSection);
    const items: Array<{ id: GameConsole; title: string; installLabel: string }> = [
      { id: "fc", title: "FC (ファミコン)", installLabel: "FCパック導入" },
      { id: "sfc", title: "SFC (スーパーファミコン)", installLabel: "SFCパック導入" },
    ];
    const busy = Boolean(progress?.active);
    manualAddBtn.disabled = busy;

    for (const item of items) {
      const info = state.packs[item.id];
      const card = h("div", { class: "pack-card" });
      const header = h("div", { class: "pack-head" });
      header.append(
        h("strong", { text: item.title }),
        h("span", {
          class: info.installed ? "pack-badge ok" : "pack-badge",
          text: info.installed ? `導入済み (${info.romCount}本 / 画像${info.boxartCount}枚)` : "未導入",
        }),
      );

      const actions = h("div", { class: "row tight" });
      const installBtn = h("button", {
        class: "primary",
        type: "button",
        text: info.installed ? "再導入" : item.installLabel,
      }) as HTMLButtonElement;
      installBtn.disabled = busy;
      installBtn.addEventListener("click", () => installListener(item.id));
      actions.append(installBtn);

      if (info.installed) {
        const deleteBtn = h("button", {
          class: "danger",
          type: "button",
          text: "削除",
        }) as HTMLButtonElement;
        deleteBtn.disabled = busy;
        deleteBtn.addEventListener("click", () => {
          if (window.confirm(`${item.title} の ROM とパッケージ画像を削除しますか？（セーブデータは残ります）`)) {
            deleteListener(item.id);
          }
        });
        actions.append(deleteBtn);
      }

      card.append(header, actions);
      packSection.append(card);
    }

    if (isAndroid) {
      const psInfo = state.packs.ps;
      const psCard = h("div", { class: "pack-card" });
      const psHeader = h("div", { class: "pack-head" });
      psHeader.append(
        h("strong", { text: "PS (プレイステーション・試験)" }),
        h("span", {
          class: psInfo.installed ? "pack-badge ok" : "pack-badge",
          text: psInfo.installed ? `導入済み (${psInfo.romCount}本)` : "未導入",
        }),
      );
      const psActions = h("div", { class: "row tight" });
      const importPsBtn = h("button", {
        class: "primary",
        type: "button",
        text: "PS ROM を追加 (rar, zip, 7z, cue/bin, chd, iso, m3u)",
      }) as HTMLButtonElement;
      importPsBtn.disabled = busy;
      importPsBtn.addEventListener("click", () => importPsRomsListener());
      psActions.append(importPsBtn);

      if (psInfo.installed) {
        const deletePsBtn = h("button", {
          class: "danger",
          type: "button",
          text: "削除",
        }) as HTMLButtonElement;
        deletePsBtn.disabled = busy;
        deletePsBtn.addEventListener("click", () => {
          if (window.confirm("PS の ROM を削除しますか？（メモリーカードは残ります）")) {
            deleteListener("ps");
          }
        });
        psActions.append(deletePsBtn);
      }

      psCard.append(psHeader, psActions);
      packSection.append(psCard);
    } else {
      const psCard = h("div", { class: "pack-card" });
      const psHeader = h("div", { class: "pack-head" });
      psHeader.append(
        h("strong", { text: "PS (プレイステーション・試験)" }),
        h("span", { class: "pack-badge", text: "Android アプリのみ" }),
      );
      psCard.append(psHeader);
      packSection.append(psCard);
    }
  }

  function renderProgress(): void {
    clear(progressBox);
    if (!progress || (!progress.active && !progress.error && progress.phase !== "done")) {
      progressBox.hidden = true;
      return;
    }
    progressBox.hidden = false;
    progressBox.classList.toggle("error", Boolean(progress.error));

    const top = h("div", { class: "pack-head" });
    top.append(h("span", { text: progress.message }));
    if (progress.active) {
      const cancelBtn = h("button", { class: "ghost", type: "button", text: "中止" });
      cancelBtn.addEventListener("click", () => cancelListener());
      top.append(cancelBtn);
    }
    progressBox.append(top);

    if (progress.active) {
      const barWrap = h("div", { class: "progress-track" });
      const barFill = h("div", {
        class: progress.indeterminate ? "progress-fill indeterminate" : "progress-fill",
      });
      if (!progress.indeterminate) {
        barFill.style.width = `${Math.max(0, Math.min(100, progress.percent))}%`;
      }
      barWrap.append(barFill);
      progressBox.append(barWrap);
    }
  }

  function renderRecent(): void {
    clear(recentSection);
    const recents = recentRoms(state.roms, 10);
    if (!recents.length) {
      recentSection.hidden = true;
      return;
    }
    recentSection.hidden = false;
    recentSection.append(h("div", { class: "section-label", text: "最近遊んだゲーム" }));
    const strip = h("div", { class: "recent-strip" });
    for (const rom of recents) {
      const chip = h("button", { class: "recent-card", type: "button" });
      if (rom.boxartUrl) {
        chip.append(
          h("img", {
            class: "recent-thumb",
            attrs: { src: rom.boxartUrl, alt: rom.title, loading: "lazy" },
          }),
        );
      } else {
        chip.append(h("div", { class: "recent-thumb placeholder", text: rom.console.toUpperCase() }));
      }
      chip.append(h("span", { class: "recent-title", text: rom.title }));
      chip.addEventListener("click", () => launchListener(rom));
      strip.append(chip);
    }
    recentSection.append(strip);
  }

  function renderControls(): void {
    clear(controlsSection);
    const filterRow = h("div", { class: "chip-row" });

    const filters: Array<{ label: string; active: boolean; onClick: () => void }> = [
      {
        label: "すべて",
        active: consoleFilter === "all" && !favoritesOnly,
        onClick: () => {
          consoleFilter = "all";
          favoritesOnly = false;
          visibleLimit = PAGE_SIZE;
          renderControls();
          renderRomList();
          scrollListToTop();
        },
      },
      {
        label: "FC",
        active: consoleFilter === "fc",
        onClick: () => {
          consoleFilter = consoleFilter === "fc" ? "all" : "fc";
          visibleLimit = PAGE_SIZE;
          renderControls();
          renderRomList();
          scrollListToTop();
        },
      },
      {
        label: "SFC",
        active: consoleFilter === "sfc",
        onClick: () => {
          consoleFilter = consoleFilter === "sfc" ? "all" : "sfc";
          visibleLimit = PAGE_SIZE;
          renderControls();
          renderRomList();
          scrollListToTop();
        },
      },
      {
        label: isAndroid ? "PS" : "PS (Android アプリのみ)",
        active: consoleFilter === "ps",
        onClick: () => {
          consoleFilter = consoleFilter === "ps" ? "all" : "ps";
          visibleLimit = PAGE_SIZE;
          renderControls();
          renderRomList();
          scrollListToTop();
        },
      },
      {
        label: favoritesOnly ? "★ お気に入り" : "☆ お気に入り",
        active: favoritesOnly,
        onClick: () => {
          favoritesOnly = !favoritesOnly;
          visibleLimit = PAGE_SIZE;
          renderControls();
          renderRomList();
          scrollListToTop();
        },
      },
      {
        label: viewMode === "grid" ? "リスト表示" : "グリッド表示",
        active: false,
        onClick: () => {
          viewMode = viewMode === "grid" ? "list" : "grid";
          renderControls();
          renderRomList();
        },
      },
    ];

    for (const f of filters) {
      const btn = h("button", {
        class: f.active ? "chip active" : "chip",
        type: "button",
        text: f.label,
      });
      btn.addEventListener("click", f.onClick);
      filterRow.append(btn);
    }

    updateClearButton();
    controlsSection.append(searchWrap, filterRow);
  }

  function renderRomList(): void {
    clear(listSection);
    if (!state.roms.length) {
      listSection.append(
        h("p", {
          class: "empty",
          text: isAndroid
            ? "ゲームがまだありません。上の「FCパック導入」または「SFCパック導入」からダウンロードしてください。"
            : "ゲームがまだありません。上の「ROMファイルを追加」または「FCパック導入」「SFCパック導入」から追加してください。",
        }),
      );
      return;
    }

    const filtered = filterRoms(state.roms, {
      consoleFilter,
      query: searchQuery,
      favoritesOnly,
    });

    listSection.append(h("div", { class: "muted", text: `${filtered.length} 本のゲーム` }));
    if (!filtered.length) {
      listSection.append(
        h("p", {
          class: "empty",
          text:
            !isAndroid && consoleFilter === "ps"
              ? "PS (プレイステーション) は Android アプリのみ対応しています。"
              : "条件に一致するゲームがありません。",
        }),
      );
      return;
    }

    const container = h("div", { class: viewMode === "grid" ? "game-grid" : "game-list" });
    const slice = filtered.slice(0, visibleLimit);
    const frag = document.createDocumentFragment();

    for (const rom of slice) {
      const card = h("div", { class: viewMode === "grid" ? "game-card" : "game-row" });
      const playArea = h("button", { class: "game-launch", type: "button" });
      if (rom.boxartUrl) {
        playArea.append(
          h("img", {
            class: "game-thumb",
            attrs: { src: rom.boxartUrl, alt: rom.title, loading: "lazy" },
          }),
        );
      } else {
        playArea.append(h("div", { class: "game-thumb placeholder", text: rom.console.toUpperCase() }));
      }

      const meta = h("div", { class: "game-meta" });
      meta.append(h("div", { class: "game-title", text: rom.title }));
      const badges = h("div", { class: "game-badges" });
      badges.append(h("span", { class: "console-tag", text: rom.console.toUpperCase() }));
      if (rom.console === "ps") {
        if (rom.onDevice !== false) {
          badges.append(h("span", { class: "device-tag", text: "端末にあり" }));
        } else {
          const sizeMb = rom.sizeBytes && rom.sizeBytes > 0 ? `・${Math.max(1, Math.round(rom.sizeBytes / (1024 * 1024)))}MB` : "";
          badges.append(h("span", { class: "nas-tag", text: `NAS${sizeMb}` }));
        }
      }
      if (rom.hasSave) badges.append(h("span", { class: "save-tag", text: "セーブあり" }));
      meta.append(badges);
      playArea.append(meta);

      let longPressFired = false;
      let holdTimer: ReturnType<typeof setTimeout> | null = null;
      let startX = 0;
      let startY = 0;

      const confirmDeletePsGame = (): void => {
        if (rom.console !== "ps" || rom.onDevice === false) return;
        if (window.confirm(`「${rom.title}」を端末から削除しますか？\n（NAS の元ファイルとメモリーカードは消えません）`)) {
          deletePsGameListener(rom);
        }
      };

      if (rom.console === "ps" && rom.onDevice !== false) {
        playArea.addEventListener("pointerdown", (ev) => {
          if (ev.pointerType === "mouse" && ev.button !== 0) return;
          longPressFired = false;
          startX = ev.clientX;
          startY = ev.clientY;
          if (holdTimer) clearTimeout(holdTimer);
          holdTimer = setTimeout(() => {
            longPressFired = true;
            confirmDeletePsGame();
          }, 550);
        });
        playArea.addEventListener("pointermove", (ev) => {
          if (!holdTimer) return;
          if (Math.abs(ev.clientX - startX) > 10 || Math.abs(ev.clientY - startY) > 10) {
            clearTimeout(holdTimer);
            holdTimer = null;
          }
        });
        const cancelHold = (): void => {
          if (holdTimer) {
            clearTimeout(holdTimer);
            holdTimer = null;
          }
        };
        playArea.addEventListener("pointerup", cancelHold);
        playArea.addEventListener("pointercancel", cancelHold);
        playArea.addEventListener("contextmenu", (ev) => {
          ev.preventDefault();
          cancelHold();
          if (!longPressFired) {
            longPressFired = true;
            confirmDeletePsGame();
          }
        });
      }

      playArea.addEventListener("click", () => {
        if (longPressFired) {
          longPressFired = false;
          return;
        }
        if (rom.console === "ps" && rom.onDevice === false) {
          downloadNasListener(rom);
        } else {
          launchListener(rom);
        }
      });

      const favBtn = h("button", {
        class: rom.isFavorite ? "fav-btn active" : "fav-btn",
        type: "button",
        text: rom.isFavorite ? "★" : "☆",
        attrs: { "aria-label": `${rom.title}をお気に入り切替` },
      });
      favBtn.addEventListener("click", () => favoriteListener(rom));

      card.append(playArea, favBtn);
      frag.append(card);
    }

    container.append(frag);
    listSection.append(container);

    if (filtered.length > visibleLimit) {
      const moreBtn = h("button", {
        class: "ghost",
        type: "button",
        text: `さらに表示 (残り ${filtered.length - visibleLimit} 本)`,
      });
      moreBtn.addEventListener("click", () => {
        visibleLimit += PAGE_SIZE;
        renderRomList();
      });
      listSection.append(moreBtn);
    }
  }

  function renderAll(): void {
    renderOfflineStatus();
    renderPacks();
    renderProgress();
    renderRecent();
    renderControls();
    renderRomList();
  }

  renderAll();

  return {
    setState(next) {
      state = next;
      renderAll();
    },
    setProgress(next) {
      progress = next;
      renderPacks();
      renderProgress();
    },
    setOfflineStatus(next) {
      offlineStatus = next;
      renderOfflineStatus();
    },
    onInstallPack(listener) {
      installListener = listener;
    },
    onCancelInstall(listener) {
      cancelListener = listener;
    },
    onDeletePack(listener) {
      deleteListener = listener;
    },
    onLaunchGame(listener) {
      launchListener = listener;
    },
    onToggleFavorite(listener) {
      favoriteListener = listener;
    },
    onImportFiles(listener) {
      importFilesListener = listener;
    },
    onImportPsRoms(listener) {
      importPsRomsListener = listener;
    },
    onDownloadNasGame(listener) {
      downloadNasListener = listener;
    },
    onDeletePsGame(listener) {
      deletePsGameListener = listener;
    },
    onPrepareOffline(listener) {
      prepareOfflineListener = listener;
    },
  };
}
