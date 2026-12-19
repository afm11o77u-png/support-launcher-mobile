package com.supportlauncher.mobile.sync

data class ShortcutFolderEntry(
    val folder: ShortcutFolder,
    val totalItemCount: Int,
)

data class ShortcutFolderView(
    val currentFolderId: String,
    val breadcrumbs: List<ShortcutFolder>,
    val folders: List<ShortcutFolderEntry>,
    val items: List<ShortcutItem>,
)

data class ShortcutSearchHit(
    val item: ShortcutItem,
    val folderPath: String,
)

class ShortcutHierarchy(book: ShortcutBook) {
    private val activeFolders: List<ShortcutFolder> = book.folders
        .asSequence()
        .filter { !it.deleted && it.id.isNotBlank() }
        .sortedBy { it.order }
        .toList()

    private val activeItems: List<ShortcutItem> = book.items
        .asSequence()
        .filter { !it.deleted && it.id.isNotBlank() }
        .sortedBy { it.order }
        .toList()

    private val folderById: Map<String, ShortcutFolder> = activeFolders.associateBy { it.id }
    private val childFoldersByParent: Map<String, List<ShortcutFolder>>
    private val directItemsByFolder: Map<String, List<ShortcutItem>>

    init {
        val foldersGrouped = linkedMapOf<String, MutableList<ShortcutFolder>>()
        for (folder in activeFolders) {
            val effectiveParent = effectiveParentId(folder)
            foldersGrouped.getOrPut(effectiveParent) { mutableListOf() }.add(folder)
        }
        childFoldersByParent = foldersGrouped

        val itemsGrouped = linkedMapOf<String, MutableList<ShortcutItem>>()
        for (item in activeItems) {
            val effectiveFolder = if (item.folderId.isNotBlank() && item.folderId in folderById) {
                item.folderId
            } else {
                ""
            }
            itemsGrouped.getOrPut(effectiveFolder) { mutableListOf() }.add(item)
        }
        directItemsByFolder = itemsGrouped
    }

    private fun effectiveParentId(folder: ShortcutFolder): String {
        val pid = folder.parentId
        if (pid.isBlank() || pid == folder.id || pid !in folderById) return ""
        return pid
    }

    fun parentFolderIdOf(folderId: String): String {
        val folder = folderById[folderId] ?: return ""
        return effectiveParentId(folder)
    }

    fun breadcrumbs(folderId: String): List<ShortcutFolder> {
        if (folderId.isBlank() || folderId !in folderById) return emptyList()
        val chain = mutableListOf<ShortcutFolder>()
        val visited = HashSet<String>()
        var cursor: String? = folderId
        while (!cursor.isNullOrBlank() && visited.add(cursor)) {
            val folder = folderById[cursor] ?: break
            chain.add(folder)
            cursor = effectiveParentId(folder)
        }
        return chain.reversed()
    }

    fun countItemsInSubtree(folderId: String): Int {
        if (folderId.isBlank() || folderId !in folderById) return 0
        val visited = HashSet<String>()
        val queue = ArrayDeque<String>()
        queue.addLast(folderId)
        var count = 0
        while (queue.isNotEmpty()) {
            val id = queue.removeFirst()
            if (!visited.add(id)) continue
            count += directItemsByFolder[id]?.size ?: 0
            val children = childFoldersByParent[id].orEmpty()
            for (child in children) {
                if (child.id !in visited) {
                    queue.addLast(child.id)
                }
            }
        }
        return count
    }

    fun viewFolder(folderId: String = ""): ShortcutFolderView {
        val resolvedId = if (folderId.isNotBlank() && folderId in folderById) folderId else ""
        val folders = childFoldersByParent[resolvedId].orEmpty().map { folder ->
            ShortcutFolderEntry(
                folder = folder,
                totalItemCount = countItemsInSubtree(folder.id),
            )
        }
        val items = directItemsByFolder[resolvedId].orEmpty()
        return ShortcutFolderView(
            currentFolderId = resolvedId,
            breadcrumbs = breadcrumbs(resolvedId),
            folders = folders,
            items = items,
        )
    }

    fun search(query: String): List<ShortcutSearchHit> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        return activeItems.mapNotNull { item ->
            val folderPath = if (item.folderId.isNotBlank() && item.folderId in folderById) {
                breadcrumbs(item.folderId).joinToString(" > ") { it.name.ifBlank { "無題のフォルダ" } }
            } else {
                ""
            }
            val directFolderName = folderById[item.folderId]?.name.orEmpty()
            val displayTitle = item.title.ifBlank { item.url }
            val matchesTitle = displayTitle.contains(q, ignoreCase = true) ||
                item.title.contains(q, ignoreCase = true)
            val matchesFolder = directFolderName.contains(q, ignoreCase = true) ||
                folderPath.contains(q, ignoreCase = true)
            if (matchesTitle || matchesFolder) {
                ShortcutSearchHit(item = item, folderPath = folderPath)
            } else {
                null
            }
        }
    }
}
