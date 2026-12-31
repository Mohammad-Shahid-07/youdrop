package com.youdrop.app.core.storage

import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class MediaStoreExporterRenameTest {

    @get:Rule
    val tempDir = TemporaryFolder()

    @Test
    fun sanitizesInvalidFilenameCharactersAndTrims() {
        assertEquals("My_ Video_ S01E04", MediaStoreExporter.sanitizeExportTitle("  My: Video? S01E04  "))
    }

    @Test
    fun capsSanitizedTitleLength() {
        assertEquals(120, MediaStoreExporter.sanitizeExportTitle("a".repeat(200)).length)
    }

    @Test
    fun renameTargetKeepsExtensionAndUsesCollisionSuffix() {
        val source = File(tempDir.root, "Old.mp4").apply { writeText("old") }
        File(tempDir.root, "New.mp4").writeText("existing")

        val target = MediaStoreExporter.nextAvailableRenameTarget(source, "New", "mp4")

        assertEquals(File(tempDir.root, "New (1).mp4").absolutePath, target.absolutePath)
    }

    @Test
    fun renameTargetReturnsSourceWhenNameUnchanged() {
        val source = File(tempDir.root, "Same.mp4").apply { writeText("old") }

        val target = MediaStoreExporter.nextAvailableRenameTarget(source, "Same", "mp4")

        assertEquals(source.absolutePath, target.absolutePath)
    }
}
