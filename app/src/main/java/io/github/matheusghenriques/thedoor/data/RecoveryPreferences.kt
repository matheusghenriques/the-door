package io.github.matheusghenriques.thedoor.data

import android.content.Context
import androidx.datastore.core.CorruptionException
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException

private val Context.recoveryDataStore: DataStore<Preferences> by preferencesDataStore(name = "recovery")

/**
 * Per-app "Pause & Choose" configuration.
 *
 * The whole configuration is per app and lives in one place (the App Limits
 * sheet, staged until the PIN/ZeroTrust step): the pause that fires when the
 * app is opened, and the optional pause that fires again while the app is being
 * used.
 *
 * @param entrySeconds duration of the opening pause, 30 s..5 min (steps offered:
 *   30 s, 1, 2, 3, 5 min). Minimum 30 s: a shorter pause serves nobody.
 * @param reAskEnabled whether the app pauses again DURING use.
 * @param reAskAfterSeconds continuous in-app use before the re-pause, 1..60 min.
 * @param reAskSeconds duration of the in-app re-pause, 30 s..3 min (steps
 *   offered: 30 s, 1, 2, 3 min).
 */
data class PauseAppSettings(
    val entrySeconds: Int = 60,
    val reAskEnabled: Boolean = false,
    val reAskAfterSeconds: Int = 300,
    val reAskSeconds: Int = 60
)

/**
 * Personal commitment and automatic "Pause & Choose" settings.
 *
 * Plaintext at rest is an accepted limitation: the DataStore file is excluded
 * from full backup, cloud backup and device transfer (backup_rules.xml and
 * data_extraction_rules.xml).
 */
data class RecoverySettings(
    val commitmentText: String = "",
    val commitmentDisplayEnabled: Boolean = true,
    val pauseApps: Map<String, PauseAppSettings> = emptyMap(),
    val pauseImageName: String = ""
)

class RecoveryPreferences(private val context: Context) {

    companion object {
        /** Duration bounds for the opening pause (seconds). */
        const val MIN_ENTRY_SECONDS = 30
        const val MAX_ENTRY_SECONDS = 300

        /** Continuous-use window before the in-app re-pause (seconds). */
        const val MIN_RE_ASK_AFTER_SECONDS = 60
        const val MAX_RE_ASK_AFTER_SECONDS = 3_600

        /** Duration bounds for the in-app re-pause (seconds). */
        const val MIN_RE_ASK_SECONDS = 30
        const val MAX_RE_ASK_SECONDS = 180

        private val COMMITMENT_TEXT = stringPreferencesKey("commitment_text")
        private val COMMITMENT_DISPLAY_ENABLED = booleanPreferencesKey("commitment_display_enabled")
        private val PAUSE_APPS_JSON = stringPreferencesKey("pause_apps_json")
        private val PAUSE_IMAGE_NAME = stringPreferencesKey("pause_image_name")
        private val RECOVERY_MIGRATED_V1 = booleanPreferencesKey("recovery_migrated_v1")

        /** Legacy set of designated packages, superseded by [PAUSE_APPS_JSON]. */
        private val LEGACY_BEHAVIORAL_TARGETS_JSON = stringPreferencesKey("behavioral_targets_json")

        /**
         * Clamps one app's pause configuration to its legal ranges: a corrupt or
         * hand-edited value must never produce a zero-second or hour-long pause.
         * Pure so it is JVM-testable.
         */
        internal fun sanitizePauseAppSettings(settings: PauseAppSettings): PauseAppSettings =
            settings.copy(
                entrySeconds = settings.entrySeconds.coerceIn(MIN_ENTRY_SECONDS, MAX_ENTRY_SECONDS),
                reAskAfterSeconds = settings.reAskAfterSeconds.coerceIn(
                    MIN_RE_ASK_AFTER_SECONDS, MAX_RE_ASK_AFTER_SECONDS
                ),
                reAskSeconds = settings.reAskSeconds.coerceIn(MIN_RE_ASK_SECONDS, MAX_RE_ASK_SECONDS)
            )

        /**
         * Pure migration rule (no persistence — the flag is marked by the caller).
         *
         * Copies the legacy phrase into the commitment only when the commitment is
         * still blank, the legacy phrase is not blank and the legacy redirect type
         * is THE_DOOR. Everything else is returned untouched, so applying the rule
         * twice always yields the same result. Lives in the companion so it can be
         * exercised by plain JVM tests without a Context.
         */
        internal fun migrateLegacyCommitment(
            settings: RecoverySettings,
            migrated: Boolean,
            legacyPhrase: String,
            legacyIsTheDoor: Boolean
        ): RecoverySettings {
            if (migrated) return settings
            if (!legacyIsTheDoor) return settings
            if (settings.commitmentText.isNotBlank()) return settings
            if (legacyPhrase.isBlank()) return settings
            return settings.copy(commitmentText = legacyPhrase)
        }
    }

    val settings: Flow<RecoverySettings> = context.recoveryDataStore.data.catch { e ->
        if (e is CorruptionException || e is IOException) emit(emptyPreferences()) else throw e
    }.map { prefs -> settingsFrom(prefs) }

    suspend fun save(settings: RecoverySettings) {
        context.recoveryDataStore.edit { prefs ->
            prefs[COMMITMENT_TEXT] = settings.commitmentText
            prefs[COMMITMENT_DISPLAY_ENABLED] = settings.commitmentDisplayEnabled
            prefs[PAUSE_APPS_JSON] = pauseAppsToJson(settings.pauseApps)
            prefs[PAUSE_IMAGE_NAME] = settings.pauseImageName
        }
    }

    /**
     * One-shot, idempotent migration of the legacy RedirectConfig.theDoorPhrase
     * into the personal commitment. The migrated flag is always written, even
     * when there is nothing to copy, so the migration never runs twice.
     */
    suspend fun migrateLegacyPhraseIfNeeded(legacyPhrase: String, legacyIsTheDoor: Boolean) {
        context.recoveryDataStore.edit { prefs ->
            if (prefs[RECOVERY_MIGRATED_V1] == true) return@edit
            val migrated = prefs[RECOVERY_MIGRATED_V1] ?: false
            val current = settingsFrom(prefs)
            val updated = migrateLegacyCommitment(current, migrated, legacyPhrase, legacyIsTheDoor)
            if (updated != current) {
                // The copy only ever touches the commitment text; every other
                // key stays exactly as the user wrote it.
                prefs[COMMITMENT_TEXT] = updated.commitmentText
            }
            prefs[RECOVERY_MIGRATED_V1] = true
        }
    }

    /**
     * Pure migration rule (no persistence — the flag is marked by the caller).
     * Thin wrapper over the companion rule so callers with a context use the
     * same entry point as the JVM tests.
     */
    fun migrateLegacyCommitment(
        settings: RecoverySettings,
        migrated: Boolean,
        legacyPhrase: String,
        legacyIsTheDoor: Boolean
    ): RecoverySettings = Companion.migrateLegacyCommitment(settings, migrated, legacyPhrase, legacyIsTheDoor)

    private fun settingsFrom(prefs: Preferences): RecoverySettings = RecoverySettings(
        commitmentText = prefs[COMMITMENT_TEXT] ?: "",
        commitmentDisplayEnabled = prefs[COMMITMENT_DISPLAY_ENABLED] ?: true,
        // One-shot data migration: the old format was a plain set of designated
        // packages; each of them starts with the default configuration.
        pauseApps = prefs[PAUSE_APPS_JSON]?.let { parsePauseApps(it) }
            ?: parseBehavioralTargets(prefs[LEGACY_BEHAVIORAL_TARGETS_JSON])
                .associateWith { PauseAppSettings() },
        pauseImageName = prefs[PAUSE_IMAGE_NAME] ?: ""
    )
}

/**
 * Which phrase the redirect/overlay surfaces: the personal commitment when it
 * is enabled and non-blank, the legacy redirect phrase otherwise.
 */
internal fun resolveOverlayPhrase(redirectPhrase: String, recovery: RecoverySettings): String =
    if (recovery.commitmentDisplayEnabled && recovery.commitmentText.isNotBlank())
        recovery.commitmentText
    else
        redirectPhrase

/**
 * Manual org.json serialization of the per-app pause configuration:
 * `{"pkg":{"entrySeconds":60,"reAskEnabled":false,"reAskAfterSeconds":300,
 * "reAskSeconds":60}}`, keys sorted so the stored form is deterministic.
 */
internal fun pauseAppsToJson(map: Map<String, PauseAppSettings>): String {
    if (map.isEmpty()) return "{}"
    val obj = JSONObject()
    map.keys.sorted().forEach { pkg ->
        val s = RecoveryPreferences.sanitizePauseAppSettings(map[pkg] ?: PauseAppSettings())
        obj.put(
            pkg,
            JSONObject().apply {
                put("entrySeconds", s.entrySeconds)
                put("reAskEnabled", s.reAskEnabled)
                put("reAskAfterSeconds", s.reAskAfterSeconds)
                put("reAskSeconds", s.reAskSeconds)
            }
        )
    }
    return obj.toString()
}

/**
 * Robust parser: null, blank, corrupt input or invalid package values yield an
 * empty map; each entry is clamped through [sanitizePauseAppSettings].
 */
internal fun parsePauseApps(json: String?): Map<String, PauseAppSettings> {
    if (json.isNullOrBlank()) return emptyMap()
    return try {
        val obj = JSONObject(json)
        val result = linkedMapOf<String, PauseAppSettings>()
        for (pkg in obj.keys()) {
            if (pkg.isBlank()) continue
            val raw = obj.optJSONObject(pkg) ?: continue
            result[pkg] = RecoveryPreferences.sanitizePauseAppSettings(
                PauseAppSettings(
                    entrySeconds = raw.optInt("entrySeconds", 60),
                    reAskEnabled = raw.optBoolean("reAskEnabled", false),
                    reAskAfterSeconds = raw.optInt("reAskAfterSeconds", 300),
                    reAskSeconds = raw.optInt("reAskSeconds", 60)
                )
            )
        }
        result
    } catch (e: JSONException) {
        emptyMap()
    }
}

/** Robust parser: null, blank or corrupt input yields an empty set. */
internal fun parseBehavioralTargets(json: String?): Set<String> {
    if (json.isNullOrBlank()) return emptySet()
    return try {
        val arr = JSONArray(json)
        val result = linkedSetOf<String>()
        for (i in 0 until arr.length()) {
            val pkg = arr.optString(i, "")
            if (pkg.isNotBlank()) result.add(pkg)
        }
        result.toSet()
    } catch (e: JSONException) {
        emptySet()
    }
}