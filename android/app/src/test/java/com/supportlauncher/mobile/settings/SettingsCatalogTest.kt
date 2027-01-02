package com.supportlauncher.mobile.settings

import com.supportlauncher.mobile.emulator.EmulatorConsole
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SettingsCatalogTest {

    private val expectedExistingSettingIds = setOf(
        // 共通: Google ドライブ同期・サインイン
        "etFolderName",
        "btnSaveSettings",
        "btnSignIn",
        "btnSignOut",
        "btnSyncNow",
        "btnToggleLoopbackAuth",
        "btnScanQr",
        "etClientId",
        "etClientSecret",
        "btnLoopbackSignIn",
        // 共通: 表示・再生（YouTube）
        "switchBackgroundPlayback",
        "switchPip",
        // 共通: NAS（ROM フォルダ）
        "etNasHostPrimary",
        "etNasHostSecondary",
        "etNasShareName",
        "etNasFolderPath",
        "etNasUsername",
        "etNasPassword",
        "btnTestNasConnection",
        // 共通: アプリ更新
        "btnCheckUpdate",
        "btnInstallUpdate",
        // FC
        "rgFcEmulatorEngine",
        "switchMesenShowFps",
        // SFC
        "rgSfcRunAhead",
        // PS
        "btnImportPsBios",
        "switchPsFastCpu",
        "switchPsLrLatch",
        "rgPsRenderer",
        "rgPsResolutionScale",
        "switchPsPgxp",
        "btnPsTextureFilter",
        "switchPsTrueColor",
        "switchPsWidescreen",
        "rgPsAspectRatio",
        "switchPsShowFps",
        // 記録・その他
        "tvPsCrashLog",
        "btnCopyPsCrashLog",
        "btnClearPsCrashLog",
        "tvCurrentVersion",
    )

    @Test
    fun everySettingBelongsToExactlyOneCategory() {
        val allItems = SettingsCatalog.ALL_ITEMS
        val itemIds = allItems.map { it.id }

        // No duplicate item IDs
        assertEquals(
            "Duplicate setting item IDs found",
            itemIds.size,
            itemIds.toSet().size,
        )

        // All expected existing settings are present
        assertEquals(
            "Catalog items must match all expected existing settings",
            expectedExistingSettingIds,
            itemIds.toSet(),
        )

        // Partition across all categories has no overlap and no missing items
        val seenAcrossCategories = mutableListOf<String>()
        for (category in SettingsCategory.entries) {
            val itemsInCategory = SettingsCatalog.itemsFor(category)
            assertTrue("Category ${category.title} should not be empty", itemsInCategory.isNotEmpty())
            for (item in itemsInCategory) {
                assertEquals(category, SettingsCatalog.categoryOf(item.id))
                seenAcrossCategories.add(item.id)
            }
        }
        assertEquals(itemIds.size, seenAcrossCategories.size)
        assertEquals(itemIds.toSet(), seenAcrossCategories.toSet())
    }

    @Test
    fun everySupportedConsoleHasACategory() {
        val categoryConsoles = SettingsCategory.entries.mapNotNull { it.console }.toSet()
        assertEquals(EmulatorConsole.entries.toSet(), categoryConsoles)
    }

    @Test
    fun everyCategoryHasTitleAndSingleLineSummary() {
        for (category in SettingsCategory.entries) {
            assertTrue(category.title.isNotBlank())
            assertTrue(category.summary.isNotBlank())
            assertFalse("Summary for ${category.id} must be single-line", category.summary.contains('\n'))
            assertNotNull(SettingsCategory.fromId(category.id))
        }
    }

    @Test
    fun psCategoryHasExpectedSubSections() {
        val psSections = SettingsCatalog.itemsFor(SettingsCategory.PS)
            .map { it.sectionTitle }
            .toSet()
        assertEquals(setOf("BIOS・ROM", "CPU", "操作", "描画・画質"), psSections)
    }

    @Test
    fun layoutXmlPlacesEachSettingInsideItsCategoryContainer() {
        val layoutFile = listOf(
            File("src/main/res/layout/activity_main.xml"),
            File("app/src/main/res/layout/activity_main.xml"),
        ).firstOrNull { it.exists() } ?: return

        val xml = layoutFile.readText()
        val containerIds = mapOf(
            SettingsCategory.COMMON to "settingsCategoryCommon",
            SettingsCategory.FC to "settingsCategoryFc",
            SettingsCategory.SFC to "settingsCategorySfc",
            SettingsCategory.PS to "settingsCategoryPs",
            SettingsCategory.LOGS_AND_OTHER to "settingsCategoryLogs",
        )

        val containerPositions = containerIds.mapValues { (_, id) ->
            val idx = xml.indexOf("android:id=\"@+id/$id\"")
            assertTrue("Missing container $id in activity_main.xml", idx >= 0)
            idx
        }
        val sortedContainers = containerPositions.entries.sortedBy { it.value }

        for (item in SettingsCatalog.ALL_ITEMS) {
            val token = "android:id=\"@+id/${item.id}\""
            val firstIdx = xml.indexOf(token)
            assertTrue("Missing ${item.id} in activity_main.xml", firstIdx >= 0)
            assertEquals(
                "Duplicate ${item.id} in activity_main.xml",
                firstIdx,
                xml.lastIndexOf(token),
            )

            val owner = sortedContainers.lastOrNull { it.value < firstIdx }?.key
            assertEquals(
                "Item ${item.id} should be inside ${item.category.id} container",
                item.category,
                owner,
            )
        }
    }
}
