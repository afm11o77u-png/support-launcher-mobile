import type { Settings } from "../storage";
import { clear, field, h } from "./dom";

export interface SettingsActions {
  signedIn: boolean;
  onSave: (settings: Settings) => void;
  onSignIn: (settings: Settings) => void;
  onSignOut: () => void;
  onClose: () => void;
}

export function renderSettings(layer: HTMLElement, settings: Settings, actions: SettingsActions): void {
  clear(layer);
  const clientId = h("input", {
    attrs: { placeholder: "xxxx.apps.googleusercontent.com", autocomplete: "off", spellcheck: "false", autocapitalize: "off" },
  });
  clientId.value = settings.clientId;
  const folder = h("input", { attrs: { placeholder: "SupportLauncherSync" } });
  folder.value = settings.folderName;
  const save = h("button", { class: "primary", type: "button", text: "保存" });
  const sign = h("button", { class: "ghost", type: "button", text: actions.signedIn ? "再サインイン" : "Google にサインイン" });
  const out = h("button", { class: "danger", type: "button", text: "サインアウト" });
  out.disabled = !actions.signedIn;
  const close = h("button", { class: "ghost", type: "button", text: "閉じる" });
  const read = (): Settings => ({ clientId: clientId.value.trim(), folderName: folder.value.trim() });
  save.addEventListener("click", () => actions.onSave(read()));
  sign.addEventListener("click", () => actions.onSignIn(read()));
  out.addEventListener("click", () => actions.onSignOut());
  close.addEventListener("click", () => actions.onClose());

  const help = h("div", { class: "help" });
  help.append(h("p", { text: "クライアント ID はブラウザだけに保存します。リポジトリや Google ドライブの同期ファイルには書きません。クライアント シークレットは使いません。" }));
  const steps = h("ol");
  for (const step of [
    "PC版と同じ Google Cloud プロジェクトで、ウェブ アプリケーション用の OAuth クライアント ID を作ります。",
    "承認済み JavaScript 生成元に https://afm11o77u-png.github.io を登録します。",
    "スコープは drive.file と drive.readonly（ROMパック取得用）を使います。権限が不足する場合は「再サインイン」を押して許可してください。テスト中なら自分の Gmail をテストユーザーに入れます。",
    "クライアント ID をここに貼り付け、同期フォルダ名は PC と同じ（既定 SupportLauncherSync）にします。",
  ]) steps.append(h("li", { text: step }));
  help.append(steps);

  const sheet = h("div", { class: "sheet" });
  sheet.append(
    h("h2", { class: "g-h2", text: "設定" }),
    h("p", { class: "muted", text: actions.signedIn ? "サインイン済みです。" : "未サインインです。" }),
    field("ウェブ用 OAuth クライアント ID", clientId),
    field("同期フォルダ名", folder),
    h("div", { class: "row" }, save, sign),
    out,
    help,
    close,
  );
  layer.append(sheet);
}
