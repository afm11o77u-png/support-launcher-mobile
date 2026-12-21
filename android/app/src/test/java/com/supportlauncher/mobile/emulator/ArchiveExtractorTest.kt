package com.supportlauncher.mobile.emulator

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ArchiveExtractorTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun extractFlatZip_extractsNestedEntriesFlatly() {
        val zipFile = tempFolder.newFile("test.zip")
        ZipOutputStream(FileOutputStream(zipFile)).use { zos ->
            zos.putNextEntry(ZipEntry("nested/dir/game1.jpg"))
            zos.write("img1".toByteArray())
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("game2.jpg"))
            zos.write("img2".toByteArray())
            zos.closeEntry()
        }

        val destDir = tempFolder.newFolder("out")
        val count = ArchiveExtractor.extractFlatZip(zipFile, destDir)

        assertEquals(2, count)
        assertTrue(File(destDir, "game1.jpg").isFile)
        assertTrue(File(destDir, "game2.jpg").isFile)
        assertEquals("img1", File(destDir, "game1.jpg").readText())
    }

    @Test
    fun safeFlatFileName_rejectsTraversalAndEmpty() {
        assertNull(ArchiveExtractor.safeFlatFileName(""))
        assertNull(ArchiveExtractor.safeFlatFileName("dir/"))
        assertNull(ArchiveExtractor.safeFlatFileName("../.."))
        assertNull(ArchiveExtractor.safeFlatFileName("."))
        assertEquals("rom.nes", ArchiveExtractor.safeFlatFileName("sub\\path\\rom.nes"))
    }
}
