package io.github.matheusghenriques.thedoor.data

import io.github.matheusghenriques.thedoor.data.PauseAppSettings
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecoveryMigrationTest {

    // The migration rule is pure and lives in the RecoveryPreferences
    // companion, so it can be exercised without a Context.
    private val phrase = "I want my evenings back."

    // region migrateLegacyCommitment

    @Test
    fun `copies legacy phrase when commitment is empty and redirect is THE_DOOR`() {
        val result = RecoveryPreferences.migrateLegacyCommitment(
            settings = RecoverySettings(commitmentText = ""),
            migrated = false,
            legacyPhrase = phrase,
            legacyIsTheDoor = true
        )
        assertEquals(phrase, result.commitmentText)
        // Every other field is left exactly as it was.
        assertTrue(result.commitmentDisplayEnabled)
        assertTrue(result.pauseApps.isEmpty())
    }

    @Test
    fun `copies legacy phrase and keeps all other settings as they are`() {
        val settings = RecoverySettings(
            commitmentText = "",
            commitmentDisplayEnabled = false,
            pauseApps = mapOf("com.example.app" to PauseAppSettings())
        )
        val result = RecoveryPreferences.migrateLegacyCommitment(
            settings = settings,
            migrated = false,
            legacyPhrase = phrase,
            legacyIsTheDoor = true
        )
        assertEquals(settings.copy(commitmentText = phrase), result)
    }

    @Test
    fun `never overwrites a non-empty commitment`() {
        val settings = RecoverySettings(commitmentText = "My own words.")
        val result = RecoveryPreferences.migrateLegacyCommitment(
            settings = settings,
            migrated = false,
            legacyPhrase = phrase,
            legacyIsTheDoor = true
        )
        assertEquals(settings, result)
    }

    @Test
    fun `does nothing when the migration already ran (caller marks the flag)`() {
        val result = RecoveryPreferences.migrateLegacyCommitment(
            settings = RecoverySettings(commitmentText = ""),
            migrated = true,
            legacyPhrase = phrase,
            legacyIsTheDoor = true
        )
        assertEquals(RecoverySettings(), result)
    }

    @Test
    fun `APP redirect type never copies`() {
        val result = RecoveryPreferences.migrateLegacyCommitment(
            settings = RecoverySettings(commitmentText = ""),
            migrated = false,
            legacyPhrase = phrase,
            legacyIsTheDoor = false
        )
        assertEquals(RecoverySettings(), result)
    }

    @Test
    fun `NONE redirect type never copies`() {
        val result = RecoveryPreferences.migrateLegacyCommitment(
            settings = RecoverySettings(commitmentText = ""),
            migrated = false,
            legacyPhrase = phrase,
            legacyIsTheDoor = false
        )
        assertEquals(RecoverySettings(), result)
    }

    @Test
    fun `blank legacy phrase is never copied`() {
        val result = RecoveryPreferences.migrateLegacyCommitment(
            settings = RecoverySettings(commitmentText = ""),
            migrated = false,
            legacyPhrase = "   ",
            legacyIsTheDoor = true
        )
        assertEquals(RecoverySettings(), result)
    }

    @Test
    fun `migration rule is idempotent`() {
        val original = RecoverySettings(commitmentText = "")
        val once = RecoveryPreferences.migrateLegacyCommitment(original, false, phrase, true)
        val twice = RecoveryPreferences.migrateLegacyCommitment(once, false, phrase, true)
        assertEquals(once, twice)
        // The caller-side flag also short-circuits on the second pass.
        val afterFlag = RecoveryPreferences.migrateLegacyCommitment(twice, true, phrase, true)
        assertEquals(once, afterFlag)
    }

    // endregion


    // region pauseAppsToJson / parsePauseApps

    @Test
    fun `pauseApps json round trip preserves every configuration`() {
        val apps = mapOf(
            "com.example.app" to PauseAppSettings(
                entrySeconds = 30,
                reAskEnabled = true,
                reAskAfterSeconds = 600,
                reAskSeconds = 120
            ),
            "com.other.app" to PauseAppSettings()
        )
        val parsed = parsePauseApps(pauseAppsToJson(apps))
        assertEquals(apps, parsed)
    }

    @Test
    fun `empty pause apps round trip to an empty map`() {
        assertTrue(parsePauseApps(pauseAppsToJson(emptyMap())).isEmpty())
        assertTrue(parsePauseApps("").isEmpty())
        assertTrue(parsePauseApps(null).isEmpty())
    }

    @Test
    fun `parsePauseApps tolerates corrupt input and clamps out of range values`() {
        assertTrue(parsePauseApps("not json at all").isEmpty())
        val clamped = parsePauseApps(
            """{"pkg":{"entrySeconds":99999,"reAskAfterSeconds":1,"reAskSeconds":-4}}"""
        )
        val settings = clamped["pkg"]!!
        assertEquals(RecoveryPreferences.MAX_ENTRY_SECONDS, settings.entrySeconds)
        assertEquals(RecoveryPreferences.MIN_RE_ASK_AFTER_SECONDS, settings.reAskAfterSeconds)
        assertEquals(RecoveryPreferences.MIN_RE_ASK_SECONDS, settings.reAskSeconds)
    }

    @Test
    fun `pauseAppsToJson writes every configured field`() {
        val json = pauseAppsToJson(
            mapOf("com.example.app" to PauseAppSettings(entrySeconds = 30))
        )
        val obj = JSONObject(json)
        val entry = obj.getJSONObject("com.example.app")
        assertEquals(30, entry.optInt("entrySeconds"))
        assertFalse(entry.optBoolean("reAskEnabled", true))
        assertEquals(300, entry.optInt("reAskAfterSeconds"))
        assertEquals(60, entry.optInt("reAskSeconds"))
    }

    @Test
    fun `parseBehavioralTargets tolerates corrupt input`() {
        assertTrue(parseBehavioralTargets("not json at all").isEmpty())
        assertTrue(parseBehavioralTargets("{}").isEmpty())
        assertTrue(parseBehavioralTargets("   ").isEmpty())
    }

    @Test
    fun `parseBehavioralTargets ignores blank entries`() {
        val parsed = parseBehavioralTargets("""["com.example.app","","  "]""")
        assertEquals(setOf("com.example.app"), parsed)
    }

    @Test
    fun `parseBehavioralTargets deduplicates`() {
        val parsed = parseBehavioralTargets("""["com.a","com.a"]""")
        assertEquals(setOf("com.a"), parsed)
    }

    // endregion
}