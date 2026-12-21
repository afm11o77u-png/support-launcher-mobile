package com.supportlauncher.mobile.sync

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncMergerTest {
    @Test
    fun mergesNotesByUpdatedAtAndPreservesProtectedAndGridFields() {
        val localArray = """
            [
              {
                "id": "note-1",
                "title": "Mobile Edit",
                "body": "Updated",
                "kind": "text",
                "updatedAt": "2026-12-19T11:00:00Z",
                "updatedBy": "android"
              }
            ]
        """.trimIndent()

        val remoteFile = """
            {
              "schemaVersion": 1,
              "updatedAt": "2026-12-19T10:00:00Z",
              "device": "pc",
              "notes": [
                {
                  "id": "note-1",
                  "title": "Old PC",
                  "body": "Old",
                  "kind": "text",
                  "updatedAt": "2026-12-19T10:00:00Z",
                  "updatedBy": "pc"
                },
                {
                  "id": "note-2",
                  "title": "Protected Grid",
                  "kind": "grid",
                  "grid": { "schemaVersion": 2, "rowCount": 2, "columnCount": 2, "cells": ["A","B","C","D"] },
                  "protectedData": "encrypted-blob",
                  "updatedAt": "2026-12-19T10:30:00Z",
                  "updatedBy": "pc"
                }
              ]
            }
        """.trimIndent()

        val result = SyncMerger.mergeNotes(localArray, remoteFile, "2026-12-19T11:05:00Z")
        assertTrue(result.shouldUpload)
        assertTrue(result.localChanged)

        val merged = JSONArray(result.mergedArrayJson)
        assertEquals(2, merged.length())

        val map = (0 until merged.length()).associate { i ->
            val o = merged.getJSONObject(i)
            o.getString("id") to o
        }
        assertEquals("Mobile Edit", map["note-1"]!!.getString("title"))
        assertEquals("encrypted-blob", map["note-2"]!!.getString("protectedData"))
        assertEquals(2, map["note-2"]!!.getJSONObject("grid").getInt("rowCount"))
    }

    @Test
    fun preservesScopeFieldAcrossMergeAndSave() {
        val localArray = """
            [
              {
                "id": "note-work-local",
                "title": "Work Note",
                "body": "Updated scope",
                "kind": "text",
                "scope": "work",
                "updatedAt": "2026-12-19T12:00:00Z",
                "updatedBy": "android"
              }
            ]
        """.trimIndent()

        val remoteFile = """
            {
              "schemaVersion": 1,
              "updatedAt": "2026-12-19T11:00:00Z",
              "device": "pc",
              "notes": [
                {
                  "id": "note-work-local",
                  "title": "Work Note",
                  "body": "Old",
                  "kind": "text",
                  "scope": "personal",
                  "updatedAt": "2026-12-19T10:00:00Z",
                  "updatedBy": "pc"
                },
                {
                  "id": "note-work-remote",
                  "title": "PC Work",
                  "body": "From PC",
                  "kind": "text",
                  "scope": "work",
                  "updatedAt": "2026-12-19T11:00:00Z",
                  "updatedBy": "pc"
                }
              ]
            }
        """.trimIndent()

        val result = SyncMerger.mergeNotes(localArray, remoteFile, "2026-12-19T12:05:00Z")
        assertTrue(result.shouldUpload)
        assertTrue(result.localChanged)

        val merged = JSONArray(result.mergedArrayJson)
        assertEquals(2, merged.length())

        val map = (0 until merged.length()).associate { i ->
            val o = merged.getJSONObject(i)
            o.getString("id") to o
        }
        assertEquals("work", map["note-work-local"]!!.getString("scope"))
        assertEquals("work", map["note-work-remote"]!!.getString("scope"))

        val payloadNotes = JSONObject(result.filePayloadJson).getJSONArray("notes")
        val payloadMap = (0 until payloadNotes.length()).associate { i ->
            val o = payloadNotes.getJSONObject(i)
            o.getString("id") to o
        }
        assertEquals("work", payloadMap["note-work-local"]!!.getString("scope"))
        assertEquals("work", payloadMap["note-work-remote"]!!.getString("scope"))
    }

    @Test
    fun parsesAndMergesShortcutsWhileRespectingTombstones() {
        val remote = """
            {
              "schemaVersion": 1,
              "updatedAt": "2026-12-19T10:00:00Z",
              "device": "pc",
              "folders": [
                { "id": "ysf-1", "parentId": "", "name": "Music", "order": 0, "deleted": false, "updatedAt": "2026-12-19T10:00:00Z" }
              ],
              "items": [
                { "id": "ysi-1", "folderId": "ysf-1", "url": "https://m.youtube.com/watch?v=dQw4w9WgXcQ", "title": "Song", "order": 0, "deleted": false, "updatedAt": "2026-12-19T10:00:00Z" },
                { "id": "ysi-2", "folderId": "ysf-1", "url": "https://m.youtube.com/@test", "title": "Deleted", "order": 1, "deleted": true, "updatedAt": "2026-12-19T10:00:00Z" }
              ]
            }
        """.trimIndent()

        val book = SyncMerger.parseShortcutBook(remote)
        assertEquals(1, book.folders.size)
        assertEquals(1, book.items.size)
        assertEquals("Song", book.items[0].title)
    }

    @Test
    fun prefersActiveRecordOverDeletedRecordWhenUpdatedAtMatches() {
        val ts = "2026-12-19T12:00:00Z"
        val localDeletedRemoteActive = SyncMerger.mergeShortcuts(
            localFileJson = """
                {
                  "schemaVersion": 1,
                  "folders": [
                    { "id": "ysf-1", "parentId": "", "name": "Music", "order": 0, "deleted": true, "updatedAt": "$ts" }
                  ],
                  "items": [
                    { "id": "ysi-1", "folderId": "ysf-1", "url": "https://m.youtube.com/watch?v=dQw4w9WgXcQ", "title": "Song", "order": 0, "deleted": true, "updatedAt": "$ts" }
                  ]
                }
            """.trimIndent(),
            remoteFileJson = """
                {
                  "schemaVersion": 1,
                  "folders": [
                    { "id": "ysf-1", "parentId": "", "name": "Music", "order": 0, "deleted": false, "updatedAt": "$ts" }
                  ],
                  "items": [
                    { "id": "ysi-1", "folderId": "ysf-1", "url": "https://m.youtube.com/watch?v=dQw4w9WgXcQ", "title": "Song", "order": 0, "deleted": false, "updatedAt": "$ts" }
                  ]
                }
            """.trimIndent(),
            nowIso = "2026-12-19T12:01:00Z",
        )
        assertTrue(localDeletedRemoteActive.localChanged)
        assertFalse(localDeletedRemoteActive.shouldUpload)
        val book1 = SyncMerger.parseShortcutBook(localDeletedRemoteActive.filePayloadJson)
        assertEquals(1, book1.folders.size)
        assertEquals(1, book1.items.size)

        val localActiveRemoteDeleted = SyncMerger.mergeShortcuts(
            localFileJson = """
                {
                  "schemaVersion": 1,
                  "folders": [],
                  "items": [
                    { "id": "ysi-1", "folderId": "", "url": "https://m.youtube.com/watch?v=dQw4w9WgXcQ", "title": "Song", "order": 0, "deleted": false, "updatedAt": "$ts" }
                  ]
                }
            """.trimIndent(),
            remoteFileJson = """
                {
                  "schemaVersion": 1,
                  "folders": [],
                  "items": [
                    { "id": "ysi-1", "folderId": "", "url": "https://m.youtube.com/watch?v=dQw4w9WgXcQ", "title": "Song", "order": 0, "deleted": true, "updatedAt": "$ts" }
                  ]
                }
            """.trimIndent(),
            nowIso = "2026-12-19T12:01:00Z",
        )
        assertFalse(localActiveRemoteDeleted.localChanged)
        assertTrue(localActiveRemoteDeleted.shouldUpload)
        val book2 = SyncMerger.parseShortcutBook(localActiveRemoteDeleted.filePayloadJson)
        assertEquals(1, book2.items.size)
    }

    @Test
    fun sortsFoldersAndItemsByFractionalDoubleOrder() {
        val json = """
            {
              "schemaVersion": 1,
              "folders": [
                { "id": "f2", "parentId": "", "name": "Second", "order": 1.5, "deleted": false, "updatedAt": "2026-12-19T10:00:00Z" },
                { "id": "f1", "parentId": "", "name": "First", "order": 1.25, "deleted": false, "updatedAt": "2026-12-19T10:00:00Z" },
                { "id": "f0", "parentId": "", "name": "Zero", "order": 0.5, "deleted": false, "updatedAt": "2026-12-19T10:00:00Z" }
              ],
              "items": [
                { "id": "i2", "folderId": "", "url": "https://m.youtube.com/watch?v=3", "title": "Third", "order": 2.0, "deleted": false, "updatedAt": "2026-12-19T10:00:00Z" },
                { "id": "i1", "folderId": "", "url": "https://m.youtube.com/watch?v=2", "title": "Middle", "order": 1.1, "deleted": false, "updatedAt": "2026-12-19T10:00:00Z" },
                { "id": "i0", "folderId": "", "url": "https://m.youtube.com/watch?v=1", "title": "Top", "order": 1.05, "deleted": false, "updatedAt": "2026-12-19T10:00:00Z" }
              ]
            }
        """.trimIndent()

        val book = SyncMerger.parseShortcutBook(json)
        assertEquals(listOf("f0", "f1", "f2"), book.folders.map { it.id })
        assertEquals(0.5, book.folders[0].order, 0.0001)
        assertEquals(1.25, book.folders[1].order, 0.0001)
        assertEquals(1.5, book.folders[2].order, 0.0001)

        assertEquals(listOf("i0", "i1", "i2"), book.items.map { it.id })
        assertEquals(1.05, book.items[0].order, 0.0001)
        assertEquals(1.1, book.items[1].order, 0.0001)
    }

    @Test
    fun mergesEmulatorFavoritesBidirectionallyAndMatchesCommonFormat() {
        val localEntries = mapOf(
            "fc/local-only.nes" to FavoriteEntry(favorite = true, updatedAt = "2026-12-22T01:00:00Z"),
            "fc/unfav-on-mobile.nes" to FavoriteEntry(favorite = false, updatedAt = "2026-12-22T03:00:00Z"),
            "sfc/older-on-mobile.smc" to FavoriteEntry(favorite = true, updatedAt = "2026-12-22T00:30:00Z"),
        )
        val remoteJson = """
            {
              "version": 1,
              "updatedAt": "2026-12-22T02:00:00Z",
              "entries": {
                "fc/unfav-on-mobile.nes": { "favorite": true, "updatedAt": "2026-12-22T01:00:00Z" },
                "sfc/older-on-mobile.smc": { "favorite": false, "updatedAt": "2026-12-22T02:00:00Z" },
                "sfc/remote-only.smc": { "favorite": true, "updatedAt": "2026-12-22T01:30:00Z" }
              }
            }
        """.trimIndent()

        val result = SyncMerger.mergeEmulatorFavorites(localEntries, remoteJson, "2026-12-22T04:00:00Z")
        assertTrue(result.shouldUpload)
        assertTrue(result.localChanged)
        assertEquals(4, result.mergedEntries.size)
        assertEquals(true, result.mergedEntries["fc/local-only.nes"]?.favorite)
        assertEquals(false, result.mergedEntries["fc/unfav-on-mobile.nes"]?.favorite)
        assertEquals(false, result.mergedEntries["sfc/older-on-mobile.smc"]?.favorite)
        assertEquals(true, result.mergedEntries["sfc/remote-only.smc"]?.favorite)

        val payload = JSONObject(result.filePayloadJson)
        assertEquals(1, payload.getInt("version"))
        assertEquals("2026-12-22T04:00:00Z", payload.getString("updatedAt"))
        val entries = payload.getJSONObject("entries")
        assertEquals(true, entries.getJSONObject("fc/local-only.nes").getBoolean("favorite"))
        assertEquals("2026-12-22T01:00:00Z", entries.getJSONObject("fc/local-only.nes").getString("updatedAt"))
        assertEquals(false, entries.getJSONObject("fc/unfav-on-mobile.nes").getBoolean("favorite"))
        assertEquals(true, entries.getJSONObject("sfc/remote-only.smc").getBoolean("favorite"))
    }

    @Test
    fun prefersTrueFavoriteWhenUpdatedAtMatches() {
        val ts = "2026-12-22T00:00:00Z"
        val result = SyncMerger.mergeEmulatorFavorites(
            localEntries = mapOf("fc/game.nes" to FavoriteEntry(favorite = false, updatedAt = ts)),
            remoteFileJson = """
                {
                  "version": 1,
                  "updatedAt": "$ts",
                  "entries": {
                    "fc/game.nes": { "favorite": true, "updatedAt": "$ts" }
                  }
                }
            """.trimIndent(),
            nowIso = "2026-12-22T00:01:00Z",
        )
        assertTrue(result.localChanged)
        assertFalse(result.shouldUpload)
        assertEquals(true, result.mergedEntries["fc/game.nes"]?.favorite)
    }
}
