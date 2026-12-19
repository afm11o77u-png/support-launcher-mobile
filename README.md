# サポートランチャー（スマホ版）

PC 版サポートランチャーと同じ Google ドライブ上の同期フォルダを、スマホのブラウザから読み書きする Web アプリです。ホーム画面に追加すると PWA として使えます。サーバーは不要で、メモ・再生位置・クライアント ID はリポジトリに含めません。

公開 URL: https://afm11o77u-png.github.io/support-launcher-mobile/

## できること

- **YouTube**: PC で止めた動画を、その秒数からアプリ内で再生できます。一時停止・動画の切り替え・ページを離れたときに、動画 ID・タイトル・秒数・更新日時・端末名 `mobile` を `youtube-state.json` へ書き戻します。YouTube 公式アプリへ秒数付き URL で開くこともできます。ショートカットの追加・削除も双方向です。
- **メモ**: `notes.json` を PC と同じ形式で読み書きします。メモ帳（text）、自由枠（canvas）、セル表（grid）を閲覧・編集・新規作成できます。保存時は更新日時の新しい方を採用し、パスワード保護されたメモは変更しません。
- **手順書**: `guides/index.json` と `guides/<id>.json` を読み、本文と埋め込み画像を閲覧します。スマホからは書き込みません。

同期フォルダの既定名は `SupportLauncherSync` です。構成と JSON の項目は PC 版の仕様に合わせています。

- メモの競合は、同じ ID なら更新日時が新しい方を残します。削除は `deleted: true` のまま 90 日保持します。
- YouTube ショートカットは ID 単位で、最後に同期した内容と比べて片方だけが変わっていればその側を残します。両方変わっていた場合は、削除より編集を優先し、それ以外は更新日時が新しい方です。
- 再生位置は、自分以外の端末が書いた新しい状態だけを「続きから」として読み込みます。ドライブ上の更新日時が自分の状態より新しいときは、古い位置で上書きしません。

## Google Cloud の準備

PC 版で使っている Google Cloud プロジェクトをそのまま使ってください。別プロジェクトにすると、`drive.file` スコープでは PC が作った `SupportLauncherSync` を読めないことがあります。

1. [Google Cloud Console](https://console.cloud.google.com/) を開き、PC 版と同じプロジェクトを選びます。
2. **API とサービス → ライブラリ** で **Google Drive API** を有効にします。
3. **OAuth 同意画面** を開き、ユーザーの種類は外部、スコープに `https://www.googleapis.com/auth/drive.file` を追加します。公開ステータスがテストのあいだは、自分の Gmail を **テストユーザー** に必ず入れます。
4. **認証情報 → 認証情報を作成 → OAuth クライアント ID** で、アプリケーションの種類を **ウェブ アプリケーション** にします。PC 版の「デスクトップ アプリ」用 ID とは別に作ってください。
5. **承認済みの JavaScript 生成元** に次を追加します。パスは付けません。
   - `https://afm11o77u-png.github.io`
   - 手元で試す場合は `http://localhost:5173`
6. **承認済みのリダイレクト URI** も登録する場合は、次を追加します。
   - `https://afm11o77u-png.github.io/support-launcher-mobile/`
   - `http://localhost:5173/`
7. 表示された **クライアント ID**（`xxxx.apps.googleusercontent.com`）を控えます。クライアント シークレットはスマホ版では使いません。どこにも貼らないでください。

## スマホでの使い方

1. スマホのブラウザで https://afm11o77u-png.github.io/support-launcher-mobile/ を開きます。
2. 右上の **設定** を開き、ウェブ用クライアント ID と同期フォルダ名（既定 `SupportLauncherSync`）を入れて **保存** します。この値はその端末のブラウザにだけ残ります。
3. **Google にサインイン** を押し、PC と同じ Google アカウントで許可します。
4. 右上の **同期** を押します。PC で一度スマホ連携同期を済ませておくと、同じフォルダの JSON を読めます。
5. YouTube タブで、PC の続きから再生します。一時停止すると位置をドライブへ戻します。ショートカットをタップすると再生し、追加と削除も同期できます。
6. メモタブでメモ帳・自由枠・セル表を編集し、もう一度 **同期** します。
7. 手順書タブは閲覧だけです。

ホーム画面への追加:

- iPhone: Safari で開き、共有ボタンから **ホーム画面に追加**
- Android: Chrome のメニューから **アプリをインストール** または **ホーム画面に追加**

サインインの有効期限が切れたら、設定からもう一度サインインしてください。

## 開発

```bash
npm install
npm test
npm run build
npm run dev
```

開発サーバーは `http://localhost:5173/support-launcher-mobile/` です。

競合解決、再生位置の採用、JSON の読み書きは `src/domain` の純粋関数に分け、`npm test` で確認します。

## Android アプリにするとき

このプロジェクトは Vite の静的出力（`dist`）だけなので、Capacitor の WebView に載せやすい構成です。GitHub Pages 用の `base` は `/support-launcher-mobile/` です。Capacitor に載せるときは `vite.config.ts` の `base` を `./` に変えてビルドし、`dist` を `webDir` に指定してください。Google サインインは、Android ではネイティブの認証プラグインに差し替える想定で、Drive の読み書きと競合解決は `src/domain` と `src/drive` をそのまま使えます。

## 公開

`main` への push で GitHub Actions がテストとビルドを行い、GitHub Pages へデプロイします。
