package com.supportlauncher.mobile.sync

import org.json.JSONArray
import org.json.JSONObject

data class ShortcutFolder(
    val id: String,
    val parentId: String,
    val name: String,
    val order: Double,
    val deleted: Boolean,
    val updatedAt: String,
)

data class ShortcutItem(
    val id: String,
    val folderId: String,
    val url: String,
    val title: String,
    val iconUrl: String,
    val order: Double,
    val deleted: Boolean,
    val updatedAt: String,
)

data class ShortcutBook(
    val folders: List<ShortcutFolder>,
    val items: List<ShortcutItem>,
)

data class NotesMergeResult(
    val mergedArrayJson: String,
    val filePayloadJson: String,
    val shouldUpload: Boolean,
    val localChanged: Boolean,
)

data class ShortcutsMergeResult(
    val filePayloadJson: String,
    val shouldUpload: Boolean,
    val localChanged: Boolean,
)

data class FavoriteEntry(
    val favorite: Boolean,
    val updatedAt: String,
)

data class FavoritesMergeResult(
    val mergedEntries: Map<String, FavoriteEntry>,
    val filePayloadJson: String,
    val shouldUpload: Boolean,
    val localChanged: Boolean,
)

object SyncMerger {
    fun parseShortcutBook(json: String?): ShortcutBook {
        if (json.isNullOrBlank()) return ShortcutBook(emptyList(), emptyList())
        return runCatching {
            val root = JSONObject(json)
            val foldersArr = root.optJSONArray("folders") ?: JSONArray()
            val itemsArr = root.optJSONArray("items") ?: JSONArray()
            val folders = buildList {
                for (i in 0 until foldersArr.length()) {
                    val o = foldersArr.optJSONObject(i) ?: continue
                    val id = o.optString("id", "").trim()
                    if (id.isEmpty()) continue
                    val rawOrder = o.optDouble("order", i.toDouble())
                    add(
                        ShortcutFolder(
                            id = id,
                            parentId = if (o.isNull("parentId")) "" else o.optString("parentId", ""),
                            name = o.optString("name", ""),
                            order = if (rawOrder.isFinite()) rawOrder else i.toDouble(),
                            deleted = o.optBoolean("deleted", false),
                            updatedAt = o.optString("updatedAt", ""),
                        ),
                    )
                }
            }.filter { !it.deleted }.sortedBy { it.order }

            val items = buildList {
                for (i in 0 until itemsArr.length()) {
                    val o = itemsArr.optJSONObject(i) ?: continue
                    val id = o.optString("id", "").trim()
                    if (id.isEmpty()) continue
                    val rawOrder = o.optDouble("order", i.toDouble())
                    add(
                        ShortcutItem(
                            id = id,
                            folderId = if (o.isNull("folderId")) "" else o.optString("folderId", ""),
                            url = o.optString("url", ""),
                            title = o.optString("title", ""),
                            iconUrl = o.optString("iconUrl", ""),
                            order = if (rawOrder.isFinite()) rawOrder else i.toDouble(),
                            deleted = o.optBoolean("deleted", false),
                            updatedAt = o.optString("updatedAt", ""),
                        ),
                    )
                }
            }.filter { !it.deleted }.sortedBy { it.order }

            ShortcutBook(folders, items)
        }.getOrElse { ShortcutBook(emptyList(), emptyList()) }
    }

    fun mergeShortcuts(
        localFileJson: String?,
        remoteFileJson: String?,
        nowIso: String,
        device: String = PlaybackResumeEvaluator.LOCAL_DEVICE,
    ): ShortcutsMergeResult {
        val localObj = runCatching { JSONObject(localFileJson ?: "{}") }.getOrElse { JSONObject() }
        val remoteObj = runCatching { JSONObject(remoteFileJson ?: "{}") }.getOrElse { JSONObject() }

        val localFolders = toIdMap(localObj.optJSONArray("folders"))
        val remoteFolders = toIdMap(remoteObj.optJSONArray("folders"))
        val mergedFolders = mergeEntityMaps(localFolders, remoteFolders)

        val localItems = toIdMap(localObj.optJSONArray("items"))
        val remoteItems = toIdMap(remoteObj.optJSONArray("items"))
        val mergedItems = mergeEntityMaps(localItems, remoteItems)

        val out = JSONObject()
        out.put("schemaVersion", 1)
        out.put("updatedAt", nowIso)
        out.put("device", device)
        out.put("folders", JSONArray(mergedFolders.values.toList()))
        out.put("items", JSONArray(mergedItems.values.toList()))

        val shouldUpload = remoteFileJson.isNullOrBlank() ||
            hasLocalNewer(localFolders, remoteFolders) ||
            hasLocalNewer(localItems, remoteItems)
        val localChanged = localFileJson.isNullOrBlank() ||
            hasRemoteNewer(localFolders, remoteFolders) ||
            hasRemoteNewer(localItems, remoteItems)

        return ShortcutsMergeResult(
            filePayloadJson = out.toString(2),
            shouldUpload = shouldUpload,
            localChanged = localChanged,
        )
    }

    fun mergeNotes(
        localNotesArrayJson: String?,
        remoteNotesFileJson: String?,
        nowIso: String,
        device: String = PlaybackResumeEvaluator.LOCAL_DEVICE,
    ): NotesMergeResult {
        val localArr = runCatching { JSONArray(localNotesArrayJson ?: "[]") }.getOrElse { JSONArray() }
        val remoteObj = runCatching { JSONObject(remoteNotesFileJson ?: "{}") }.getOrElse { JSONObject() }
        val remoteArr = remoteObj.optJSONArray("notes") ?: JSONArray()

        val localMap = toIdMap(localArr)
        val remoteMap = toIdMap(remoteArr)
        val mergedMap = mergeEntityMaps(localMap, remoteMap)
        val mergedArr = JSONArray(mergedMap.values.toList())

        val fileObj = JSONObject()
        fileObj.put("schemaVersion", 1)
        fileObj.put("updatedAt", nowIso)
        fileObj.put("device", device)
        fileObj.put("notes", mergedArr)

        val shouldUpload = remoteNotesFileJson.isNullOrBlank() || hasLocalNewer(localMap, remoteMap)
        val localChanged = localNotesArrayJson.isNullOrBlank() || hasRemoteNewer(localMap, remoteMap)

        return NotesMergeResult(
            mergedArrayJson = mergedArr.toString(),
            filePayloadJson = fileObj.toString(2),
            shouldUpload = shouldUpload,
            localChanged = localChanged,
        )
    }

    fun parseEmulatorFavorites(json: String?): Map<String, FavoriteEntry> {
        if (json.isNullOrBlank()) return emptyMap()
        return runCatching {
            val root = JSONObject(json)
            val entriesObj = root.optJSONObject("entries") ?: return@runCatching emptyMap()
            val out = linkedMapOf<String, FavoriteEntry>()
            val keys = entriesObj.keys()
            while (keys.hasNext()) {
                val key = keys.next().trim()
                if (key.isEmpty()) continue
                val entryObj = entriesObj.optJSONObject(key) ?: continue
                out[key] = FavoriteEntry(
                    favorite = entryObj.optBoolean("favorite", false),
                    updatedAt = entryObj.optString("updatedAt", ""),
                )
            }
            out
        }.getOrElse { emptyMap() }
    }

    fun mergeEmulatorFavorites(
        localEntries: Map<String, FavoriteEntry>,
        remoteFileJson: String?,
        nowIso: String,
    ): FavoritesMergeResult {
        val remoteEntries = parseEmulatorFavorites(remoteFileJson)
        val allKeys = linkedSetOf<String>().apply {
            addAll(remoteEntries.keys)
            addAll(localEntries.keys)
        }.sorted()

        val merged = linkedMapOf<String, FavoriteEntry>()
        var shouldUpload = false
        var localChanged = false

        for (key in allKeys) {
            val local = localEntries[key]
            val remote = remoteEntries[key]
            when {
                local != null && remote == null -> {
                    merged[key] = local
                    shouldUpload = true
                }
                local == null && remote != null -> {
                    merged[key] = remote
                    localChanged = true
                }
                local != null && remote != null -> {
                    val cmp = PlaybackResumeEvaluator.compareUtc(local.updatedAt, remote.updatedAt)
                    when {
                        cmp > 0 -> {
                            merged[key] = local
                            shouldUpload = true
                        }
                        cmp < 0 -> {
                            merged[key] = remote
                            localChanged = true
                        }
                        local.favorite == remote.favorite -> {
                            merged[key] = local
                        }
                        local.favorite && !remote.favorite -> {
                            merged[key] = local
                            shouldUpload = true
                        }
                        else -> {
                            merged[key] = remote
                            localChanged = true
                        }
                    }
                }
            }
        }

        val entriesObj = JSONObject()
        for ((key, entry) in merged) {
            entriesObj.put(
                key,
                JSONObject().apply {
                    put("favorite", entry.favorite)
                    put("updatedAt", entry.updatedAt)
                },
            )
        }
        val out = JSONObject().apply {
            put("version", 1)
            put("updatedAt", nowIso)
            put("entries", entriesObj)
        }

        return FavoritesMergeResult(
            mergedEntries = merged,
            filePayloadJson = out.toString(2),
            shouldUpload = shouldUpload,
            localChanged = localChanged,
        )
    }

    private fun toIdMap(array: JSONArray?): LinkedHashMap<String, JSONObject> {
        val map = linkedMapOf<String, JSONObject>()
        if (array == null) return map
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val id = obj.optString("id", "").trim()
            if (id.isNotEmpty()) map[id] = obj
        }
        return map
    }

    private fun mergeEntityMaps(
        local: Map<String, JSONObject>,
        remote: Map<String, JSONObject>,
    ): LinkedHashMap<String, JSONObject> {
        val merged = linkedMapOf<String, JSONObject>()
        val allIds = linkedSetOf<String>()
        allIds.addAll(remote.keys)
        allIds.addAll(local.keys)
        for (id in allIds) {
            val l = local[id]
            val r = remote[id]
            merged[id] = when {
                l == null -> r!!
                r == null -> l
                else -> pickPreferredEntity(l, r)
            }
        }
        return merged
    }

    private fun pickPreferredEntity(local: JSONObject, remote: JSONObject): JSONObject {
        val cmp = PlaybackResumeEvaluator.compareUtc(
            local.optString("updatedAt", ""),
            remote.optString("updatedAt", ""),
        )
        if (cmp > 0) return local
        if (cmp < 0) return remote
        val localDeleted = local.optBoolean("deleted", false)
        val remoteDeleted = remote.optBoolean("deleted", false)
        if (localDeleted && !remoteDeleted) return remote
        return local
    }

    private fun hasLocalNewer(local: Map<String, JSONObject>, remote: Map<String, JSONObject>): Boolean {
        for ((id, l) in local) {
            val r = remote[id] ?: return true
            val cmp = PlaybackResumeEvaluator.compareUtc(l.optString("updatedAt", ""), r.optString("updatedAt", ""))
            if (cmp > 0) return true
            if (cmp == 0 && !l.optBoolean("deleted", false) && r.optBoolean("deleted", false)) return true
        }
        return false
    }

    private fun hasRemoteNewer(local: Map<String, JSONObject>, remote: Map<String, JSONObject>): Boolean {
        for ((id, r) in remote) {
            val l = local[id] ?: return true
            val cmp = PlaybackResumeEvaluator.compareUtc(r.optString("updatedAt", ""), l.optString("updatedAt", ""))
            if (cmp > 0) return true
            if (cmp == 0 && !r.optBoolean("deleted", false) && l.optBoolean("deleted", false)) return true
        }
        return false
    }
}
