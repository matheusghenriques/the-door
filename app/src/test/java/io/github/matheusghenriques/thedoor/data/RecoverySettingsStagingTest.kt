package io.github.matheusghenriques.thedoor.data

import io.github.matheusghenriques.thedoor.applyPauseAppToggle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The staged per-app "Pause & Choose" toggle used by the App Limits sheet and
 * persisted only at the PIN/ZeroTrust step. Map semantics: adding a designated
 * package is idempotent (keeps its configuration), removing an unknown one is a
 * no-op, and no other staged field may change.
 */
class RecoverySettingsStagingTest {

    @Test
    fun designatingAddsPackageWithDefaultConfiguration() {
        val result = applyPauseAppToggle(
            current = RecoverySettings(),
            packageName = "com.example.app",
            designated = true
        )
        assertEquals(setOf("com.example.app"), result.pauseApps.keys)
        assertEquals(PauseAppSettings(), result.pauseApps["com.example.app"])
    }

    @Test
    fun designatingTwiceKeepsTheExistingConfiguration() {
        val once = applyPauseAppToggle(RecoverySettings(), "com.example.app", true)
        val configured = once.copy(
            pauseApps = once.pauseApps + ("com.example.app" to PauseAppSettings(entrySeconds = 30))
        )
        val twice = applyPauseAppToggle(configured, "com.example.app", true)
        assertEquals(configured, twice)
        assertEquals(30, twice.pauseApps["com.example.app"]?.entrySeconds)
    }

    @Test
    fun undesignatingRemovesPackage() {
        val staged = applyPauseAppToggle(RecoverySettings(), "a.pkg", true)
        val staged2 = applyPauseAppToggle(staged, "b.pkg", true)
        val result = applyPauseAppToggle(staged2, "a.pkg", false)
        assertEquals(setOf("b.pkg"), result.pauseApps.keys)
    }

    @Test
    fun undesignatingUnknownPackageIsNoOp() {
        val staged = applyPauseAppToggle(RecoverySettings(), "a.pkg", true)
        val result = applyPauseAppToggle(staged, "zzz.pkg", false)
        assertEquals(staged, result)
    }

    @Test
    fun multiplePackagesAccumulate() {
        var staged = RecoverySettings()
        staged = applyPauseAppToggle(staged, "a.pkg", true)
        staged = applyPauseAppToggle(staged, "b.pkg", true)
        staged = applyPauseAppToggle(staged, "c.pkg", true)
        assertEquals(setOf("a.pkg", "b.pkg", "c.pkg"), staged.pauseApps.keys)
        staged = applyPauseAppToggle(staged, "b.pkg", false)
        assertEquals(setOf("a.pkg", "c.pkg"), staged.pauseApps.keys)
    }

    @Test
    fun otherFieldsSurviveToggle() {
        val staged = RecoverySettings(
            commitmentText = "Quero minhas noites de volta.",
            commitmentDisplayEnabled = false,
            pauseImageName = "pause_image.jpg"
        )
        val result = applyPauseAppToggle(staged, "a.pkg", true)
        assertEquals(staged.commitmentText, result.commitmentText)
        assertEquals(staged.commitmentDisplayEnabled, result.commitmentDisplayEnabled)
        assertEquals(staged.pauseImageName, result.pauseImageName)
        assertNotSame(staged, result)
        assertTrue(result.pauseApps.containsKey("a.pkg"))
    }

    @Test
    fun updatingAnAppKeepsTheOtherApps() {
        var staged = applyPauseAppToggle(RecoverySettings(), "a.pkg", true)
        staged = applyPauseAppToggle(staged, "b.pkg", true)
        val updated = staged.copy(
            pauseApps = staged.pauseApps + (
                "a.pkg" to PauseAppSettings(
                    entrySeconds = 120, reAskEnabled = true, reAskAfterSeconds = 600, reAskSeconds = 30
                )
                )
        )
        assertEquals(PauseAppSettings(), updated.pauseApps["b.pkg"])
        assertEquals(120, updated.pauseApps["a.pkg"]?.entrySeconds)
        assertTrue(updated.pauseApps["a.pkg"]?.reAskEnabled == true)
        assertFalse(updated.pauseApps["b.pkg"]?.reAskEnabled == true)
    }
}