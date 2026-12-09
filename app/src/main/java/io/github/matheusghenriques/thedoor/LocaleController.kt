package io.github.matheusghenriques.thedoor

import android.content.Context
import android.content.res.Configuration
import io.github.matheusghenriques.thedoor.data.AppPreferences
import kotlinx.coroutines.flow.first
import java.util.Locale

/**
 * The language the user chose inside The Door: "pt" -> pt-BR, "en" -> en-US,
 * anything else "system", which follows the device locale.
 *
 * Pure over [code] except for the system-default branch, so the mapping is
 * unit-testable on the JVM.
 */
internal fun localeForCode(code: String): Locale = when (code) {
    "pt" -> Locale.forLanguageTag("pt-BR")
    "en" -> Locale.forLanguageTag("en-US")
    else -> Locale.getDefault()
}

/**
 * The language code currently stored, or "system" when it cannot be read.
 * Called from `attachBaseContext` (before any lifecycle exists), so it is a
 * blocking one-shot read.
 */
internal suspend fun currentLanguageCode(context: Context): String = try {
    AppPreferences(context).languageCode.first()
} catch (_: Exception) {
    "system"
}

/**
 * Wraps [base] in a configuration context that renders resources in the chosen
 * language. Applied at APPLICATION level on purpose: activities that The Door
 * starts on its own (the Pause & Choose session, launched from the
 * accessibility service) attach with the application context, so overriding
 * only in an Activity would leave them on the system language.
 *
 * Activities ALSO apply it at their own attach time, re-reading the code: that
 * is what makes an in-process language change (the main-screen toggle, which
 * recreates the activity) take effect immediately.
 */
internal fun applyLanguageLocale(base: Context, code: String): Context {
    val locale = localeForCode(code)
    Locale.setDefault(locale)
    val config = Configuration(base.resources.configuration)
    config.setLocale(locale)
    return base.createConfigurationContext(config)
}