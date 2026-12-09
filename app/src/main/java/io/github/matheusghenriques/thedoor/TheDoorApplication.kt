package io.github.matheusghenriques.thedoor

import android.app.Application
import android.content.Context
import kotlinx.coroutines.runBlocking

/**
 * Applies the language the user chose in The Door to EVERY context of the
 * process — all activities, dialogs and the accessibility service.
 *
 * This used to live in `MainActivity.attachBaseContext`, which left any other
 * activity (the Pause & Choose session is started by the service, with no
 * MainActivity involved) rendering on the system language instead.
 */
class TheDoorApplication : Application() {

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(
            applyLanguageLocale(base, runBlocking { currentLanguageCode(base) })
        )
    }
}