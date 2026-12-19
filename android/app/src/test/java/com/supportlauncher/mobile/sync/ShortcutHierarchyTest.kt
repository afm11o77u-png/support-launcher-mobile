package com.supportlauncher.mobile.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ShortcutHierarchyTest {

    private fun folder(
        id: String,
        parentId: String = "",
        name: String = id,
        order: Double = 0.0,
        deleted: Boolean = false,
    ) = ShortcutFolder(
        id = id,
        parentId = parentId,
        name = name,
        order = order,
        deleted = deleted,
        updatedAt = "2026-12-19T10:00:00Z",
    )

    private fun item(
        id: String,
        folderId: String = "",
        title: String = id,
        order: Double = 0.0,
        deleted: Boolean = false,
    ) = ShortcutItem(
        id = id,
        folderId = folderId,
        url = "https://m.youtube.com/watch?v=$id",
        title = title,
        iconUrl = "",
        order = order,
        deleted = deleted,
        updatedAt = "2026-12-19T10:00:00Z",
    )

    @Test
    fun extractsRootFoldersAndRootItemsSortedByFractionalOrder() {
        val book = ShortcutBook(
            folders = listOf(
                folder("f-orphan", parentId = "missing-parent", name = "Orphan", order = 2.5),
                folder("f-stream", parentId = "", name = "配信", order = 1.25),
                folder("f-holo", parentId = "f-stream", name = "ホロライブ", order = 0.5),
                folder("f-deleted", parentId = "", name = "Deleted", order = 0.1, deleted = true),
            ),
            items = listOf(
                item("i-root-2", folderId = "", title = "Root B", order = 2.0),
                item("i-root-1", folderId = "missing-folder", title = "Root A", order = 1.1),
                item("i-child", folderId = "f-holo", title = "Stream 1", order = 0.5),
            ),
        )

        val hierarchy = ShortcutHierarchy(book)
        val rootView = hierarchy.viewFolder("")

        assertEquals("", rootView.currentFolderId)
        assertTrue(rootView.breadcrumbs.isEmpty())
        assertEquals(listOf("f-stream", "f-orphan"), rootView.folders.map { it.folder.id })
        assertEquals(listOf(1, 0), rootView.folders.map { it.totalItemCount })
        assertEquals(listOf("i-root-1", "i-root-2"), rootView.items.map { it.id })
    }

    @Test
    fun navigatesChildFoldersCountsDescendantsAndBuildsBreadcrumbs() {
        val book = ShortcutBook(
            folders = listOf(
                folder("f1", parentId = "", name = "配信", order = 1.0),
                folder("f2", parentId = "f1", name = "ホロライブ", order = 1.0),
                folder("f3", parentId = "f2", name = "3期生", order = 1.0),
            ),
            items = listOf(
                item("i1", folderId = "f1", title = "Direct in f1", order = 1.0),
                item("i2", folderId = "f2", title = "Direct in f2", order = 1.0),
                item("i3", folderId = "f3", title = "Deep in f3", order = 1.0),
                item("i4", folderId = "f3", title = "Deep 2 in f3", order = 2.0),
            ),
        )

        val hierarchy = ShortcutHierarchy(book)

        val f1View = hierarchy.viewFolder("f1")
        assertEquals(listOf("配信"), f1View.breadcrumbs.map { it.name })
        assertEquals(listOf("f2"), f1View.folders.map { it.folder.id })
        assertEquals(3, f1View.folders[0].totalItemCount)
        assertEquals(listOf("i1"), f1View.items.map { it.id })
        assertEquals(4, hierarchy.countItemsInSubtree("f1"))

        val f3View = hierarchy.viewFolder("f3")
        assertEquals(listOf("配信", "ホロライブ", "3期生"), f3View.breadcrumbs.map { it.name })
        assertTrue(f3View.folders.isEmpty())
        assertEquals(listOf("i3", "i4"), f3View.items.map { it.id })
        assertEquals("f2", hierarchy.parentFolderIdOf("f3"))
        assertEquals("f1", hierarchy.parentFolderIdOf("f2"))
        assertEquals("", hierarchy.parentFolderIdOf("f1"))
    }

    @Test
    fun guardsAgainstCircularParentIds() {
        val book = ShortcutBook(
            folders = listOf(
                folder("self", parentId = "self", name = "SelfLoop", order = 1.0),
                folder("a", parentId = "b", name = "A", order = 2.0),
                folder("b", parentId = "a", name = "B", order = 3.0),
            ),
            items = listOf(
                item("i-self", folderId = "self", title = "Self Item", order = 1.0),
                item("i-a", folderId = "a", title = "Item A", order = 2.0),
                item("i-b", folderId = "b", title = "Item B", order = 3.0),
            ),
        )

        val hierarchy = ShortcutHierarchy(book)
        val rootView = hierarchy.viewFolder("")
        assertEquals(listOf("self"), rootView.folders.map { it.folder.id })
        assertEquals(1, hierarchy.countItemsInSubtree("self"))

        // Mutual cycle A <-> B must terminate and not double count
        assertEquals(2, hierarchy.countItemsInSubtree("a"))
        assertEquals(2, hierarchy.countItemsInSubtree("b"))
        assertEquals(listOf("B", "A"), hierarchy.breadcrumbs("a").map { it.name })
    }

    @Test
    fun searchesAcrossAllFoldersByTitleOrFolderName() {
        val book = ShortcutBook(
            folders = listOf(
                folder("f1", parentId = "", name = "配信", order = 1.0),
                folder("f2", parentId = "f1", name = "ホロライブ", order = 1.0),
                folder("f3", parentId = "", name = "Music", order = 2.0),
            ),
            items = listOf(
                item("i1", folderId = "f2", title = "歌枠アーカイブ", order = 1.5),
                item("i2", folderId = "f3", title = "Lo-fi Beats", order = 1.0),
                item("i3", folderId = "", title = "News Live", order = 2.0),
            ),
        )

        val hierarchy = ShortcutHierarchy(book)

        assertTrue(hierarchy.search("   ").isEmpty())

        val byFolder = hierarchy.search("ホロ")
        assertEquals(1, byFolder.size)
        assertEquals("i1", byFolder[0].item.id)
        assertEquals("配信 > ホロライブ", byFolder[0].folderPath)

        val byAncestor = hierarchy.search("配信")
        assertEquals(1, byAncestor.size)
        assertEquals("i1", byAncestor[0].item.id)

        val byTitleCaseInsensitive = hierarchy.search("beats")
        assertEquals(1, byTitleCaseInsensitive.size)
        assertEquals("i2", byTitleCaseInsensitive[0].item.id)
        assertEquals("Music", byTitleCaseInsensitive[0].folderPath)

        val byRootTitle = hierarchy.search("news")
        assertEquals(1, byRootTitle.size)
        assertEquals("i3", byRootTitle[0].item.id)
        assertEquals("", byRootTitle[0].folderPath)
    }
}
