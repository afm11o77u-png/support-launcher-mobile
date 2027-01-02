package com.supportlauncher.mobile.settings

import com.supportlauncher.mobile.emulator.EmulatorConsole

enum class SettingsCategory(
    val id: String,
    val title: String,
    val summary: String,
    val console: EmulatorConsole? = null,
) {
    COMMON(
        id = "common",
        title = "共通",
        summary = "サインイン・Drive同期・NAS・更新・YouTube",
    ),
    FC(
        id = "fc",
        title = EmulatorConsole.FC.displayName,
        summary = "エミュレーター選択・FPS表示",
        console = EmulatorConsole.FC,
    ),
    SFC(
        id = "sfc",
        title = EmulatorConsole.SFC.displayName,
        summary = "ランアヘッド（入力遅延軽減）",
        console = EmulatorConsole.SFC,
    ),
    PS(
        id = "ps",
        title = EmulatorConsole.PS.displayName,
        summary = "BIOS・CPU・操作・描画・画質・FPS表示",
        console = EmulatorConsole.PS,
    ),
    LOGS_AND_OTHER(
        id = "logs_and_other",
        title = "記録・その他",
        summary = "クラッシュ記録・バージョン情報",
    );

    companion object {
        fun fromId(id: String?): SettingsCategory? =
            entries.firstOrNull { it.id == id }
    }
}

data class SettingsItem(
    val id: String,
    val label: String,
    val category: SettingsCategory,
    val sectionTitle: String,
)

object SettingsCatalog {
    val ALL_ITEMS: List<SettingsItem> = listOf(
        // 共通: Google ドライブ同期・サインイン
        SettingsItem("etFolderName", "同期フォルダ名", SettingsCategory.COMMON, "Google ドライブ同期・サインイン"),
        SettingsItem("btnSaveSettings", "設定を保存", SettingsCategory.COMMON, "Google ドライブ同期・サインイン"),
        SettingsItem("btnSignIn", "Google サインイン", SettingsCategory.COMMON, "Google ドライブ同期・サインイン"),
        SettingsItem("btnSignOut", "サインアウト", SettingsCategory.COMMON, "Google ドライブ同期・サインイン"),
        SettingsItem("btnSyncNow", "今すぐ同期", SettingsCategory.COMMON, "Google ドライブ同期・サインイン"),
        SettingsItem("btnToggleLoopbackAuth", "ほかの方法でサインイン（ブラウザー方式）", SettingsCategory.COMMON, "Google ドライブ同期・サインイン"),
        SettingsItem("btnScanQr", "QRコードで読み込む", SettingsCategory.COMMON, "Google ドライブ同期・サインイン"),
        SettingsItem("etClientId", "OAuth クライアント ID", SettingsCategory.COMMON, "Google ドライブ同期・サインイン"),
        SettingsItem("etClientSecret", "OAuth クライアント シークレット", SettingsCategory.COMMON, "Google ドライブ同期・サインイン"),
        SettingsItem("btnLoopbackSignIn", "ほかの方法でサインイン実行", SettingsCategory.COMMON, "Google ドライブ同期・サインイン"),

        // 共通: 表示・再生（YouTube）
        SettingsItem("switchBackgroundPlayback", "画面OFF時のバックグラウンド再生", SettingsCategory.COMMON, "表示・再生（YouTube）"),
        SettingsItem("switchPip", "ホームに戻ったとき小窓（PiP）で再生", SettingsCategory.COMMON, "表示・再生（YouTube）"),

        // 共通: NAS（ROM フォルダ）
        SettingsItem("etNasHostPrimary", "1つ目のアドレス（家の中）", SettingsCategory.COMMON, "NAS（ROM フォルダ）"),
        SettingsItem("etNasHostSecondary", "2つ目のアドレス（外・Tailscale）", SettingsCategory.COMMON, "NAS（ROM フォルダ）"),
        SettingsItem("etNasShareName", "共有名", SettingsCategory.COMMON, "NAS（ROM フォルダ）"),
        SettingsItem("etNasFolderPath", "フォルダ", SettingsCategory.COMMON, "NAS（ROM フォルダ）"),
        SettingsItem("etNasUsername", "ユーザー名", SettingsCategory.COMMON, "NAS（ROM フォルダ）"),
        SettingsItem("etNasPassword", "パスワード", SettingsCategory.COMMON, "NAS（ROM フォルダ）"),
        SettingsItem("btnTestNasConnection", "接続テスト", SettingsCategory.COMMON, "NAS（ROM フォルダ）"),

        // 共通: アプリ更新
        SettingsItem("btnCheckUpdate", "更新を確認", SettingsCategory.COMMON, "アプリ更新"),
        SettingsItem("btnInstallUpdate", "アップデート", SettingsCategory.COMMON, "アプリ更新"),

        // FC (ファミコン)
        SettingsItem("rgFcEmulatorEngine", "FC エミュレーター（FCEUmm / Mesen2）", SettingsCategory.FC, "エミュレーター"),
        SettingsItem("switchMesenShowFps", "画面の隅に実際の FPS を表示（Mesen2 のみ）", SettingsCategory.FC, "表示"),

        // SFC (スーパーファミコン)
        SettingsItem("rgSfcRunAhead", "ランアヘッド（入力遅延軽減）", SettingsCategory.SFC, "入力遅延軽減"),

        // PS (プレイステーション) - BIOS・ROM
        SettingsItem("btnImportPsBios", "PS BIOS を取り込む", SettingsCategory.PS, "BIOS・ROM"),

        // PS (プレイステーション) - CPU
        SettingsItem("switchPsFastCpu", "CPU の高速化（試験）", SettingsCategory.PS, "CPU"),

        // PS (プレイステーション) - 操作
        SettingsItem("switchPsLrLatch", "L/R をタップで押しっぱなしにする", SettingsCategory.PS, "操作"),

        // PS (プレイステーション) - 描画・画質
        SettingsItem("rgPsRenderer", "描画方式（ハードウェア / ソフトウェア）", SettingsCategory.PS, "描画・画質"),
        SettingsItem("rgPsResolutionScale", "内部解像度", SettingsCategory.PS, "描画・画質"),
        SettingsItem("switchPsPgxp", "PGXP", SettingsCategory.PS, "描画・画質"),
        SettingsItem("btnPsTextureFilter", "テクスチャフィルター", SettingsCategory.PS, "描画・画質"),
        SettingsItem("switchPsTrueColor", "24 ビット色（True Color）", SettingsCategory.PS, "描画・画質"),
        SettingsItem("switchPsWidescreen", "ワイド画面化（16:9）", SettingsCategory.PS, "描画・画質"),
        SettingsItem("rgPsAspectRatio", "画面の縦横比", SettingsCategory.PS, "描画・画質"),
        SettingsItem("switchPsShowFps", "FPS・速度（%）を表示", SettingsCategory.PS, "描画・画質"),

        // 記録・その他
        SettingsItem("tvPsCrashLog", "PS のクラッシュ記録", SettingsCategory.LOGS_AND_OTHER, "PS のクラッシュ記録"),
        SettingsItem("btnCopyPsCrashLog", "クラッシュ記録をすべてコピー", SettingsCategory.LOGS_AND_OTHER, "PS のクラッシュ記録"),
        SettingsItem("btnClearPsCrashLog", "クラッシュ記録を消す", SettingsCategory.LOGS_AND_OTHER, "PS のクラッシュ記録"),
        SettingsItem("tvCurrentVersion", "現在のバージョン", SettingsCategory.LOGS_AND_OTHER, "バージョン情報"),
    )

    fun categories(): List<SettingsCategory> = SettingsCategory.entries

    fun itemsFor(category: SettingsCategory): List<SettingsItem> =
        ALL_ITEMS.filter { it.category == category }

    fun categoryOf(itemId: String): SettingsCategory? =
        ALL_ITEMS.firstOrNull { it.id == itemId }?.category
}
