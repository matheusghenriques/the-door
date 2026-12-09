package io.github.matheusghenriques.thedoor.data

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupExclusionTest {

    private val recoveryExclude =
        """<exclude domain="file" path="datastore/recovery.preferences_pb"/>"""

    // The unit-test working directory is the module directory (app/), so the
    // repository layout is "src/main/res/xml"; the other candidates keep the
    // test working if it is ever run from another directory.
    private fun resolveDir(): File = sequenceOf(
        File("src/main/res/xml"),
        File("app/src/main/res/xml"),
        File("../app/src/main/res/xml")
    ).firstOrNull { it.isDirectory } ?: error("no resource xml directory found")

    private fun load(fileName: String): String {
        val file = File(resolveDir(), fileName)
        assertTrue("missing file: ${file.path}", file.exists())
        return file.readText()
    }

    /** Returns the body of a single tag, e.g. "cloud-backup". */
    private fun section(text: String, tag: String): String {
        val start = text.indexOf("<$tag>")
        assertTrue("section <$tag> not found", start >= 0)
        val end = text.indexOf("</$tag>", start)
        assertTrue("section </$tag> not found", end > start)
        return text.substring(start, end)
    }

    @Test
    fun backupRules_excludeRecoveryDataStore_fromFullBackup() {
        val text = load("backup_rules.xml")
        assertTrue(
            "recovery DataStore not excluded from full backup",
            section(text, "full-backup-content").contains(recoveryExclude)
        )
        assertTrue(text.contains("datastore/recovery.preferences_pb"))
    }

    @Test
    fun dataExtractionRules_excludeRecoveryDataStore_fromCloudAndTransfer() {
        val text = load("data_extraction_rules.xml")
        assertTrue(
            "recovery DataStore not excluded from cloud backup",
            section(text, "cloud-backup").contains(recoveryExclude)
        )
        assertTrue(
            "recovery DataStore not excluded from device transfer",
            section(text, "device-transfer").contains(recoveryExclude)
        )
        assertTrue(text.contains("datastore/recovery.preferences_pb"))
    }

    @Test
    fun backupRules_keepExistingExclusions() {
        val text = load("backup_rules.xml")
        listOf("app_preferences.xml", "app_limits.xml", "pin_secure_prefs.xml").forEach { path ->
            assertTrue("lost exclusion for $path", text.contains("path=\"$path\""))
        }
    }

    @Test
    fun dataExtractionRules_keepExistingExclusions_inEverySection() {
        val text = load("data_extraction_rules.xml")
        listOf("app_preferences.xml", "app_limits.xml", "pin_secure_prefs.xml").forEach { path ->
            assertTrue(
                "lost cloud-backup exclusion for $path",
                section(text, "cloud-backup").contains("path=\"$path\"")
            )
            assertTrue(
                "lost device-transfer exclusion for $path",
                section(text, "device-transfer").contains("path=\"$path\"")
            )
        }
    }
}