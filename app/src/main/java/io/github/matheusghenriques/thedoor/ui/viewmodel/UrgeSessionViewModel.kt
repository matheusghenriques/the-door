package io.github.matheusghenriques.thedoor.ui.viewmodel

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.matheusghenriques.thedoor.data.RecoveryPreferences
import io.github.matheusghenriques.thedoor.data.RecoverySettings
import io.github.matheusghenriques.thedoor.recovery.UrgePhase
import io.github.matheusghenriques.thedoor.recovery.UrgeProtocol
import io.github.matheusghenriques.thedoor.recovery.UrgeSession
import io.github.matheusghenriques.thedoor.recovery.UrgeSessionCoordinator
import io.github.matheusghenriques.thedoor.ui.screen.loadPauseImageBitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withContext

/**
 * Live state for one "Pause & Choose" (Pausa e escolha) session, driven by
 * `UrgeProtocolActivity`.
 *
 * The session itself lives in [UrgeSessionCoordinator]; this ViewModel only
 * holds the copy the screen renders and moves it forward with the pure
 * [UrgeProtocol] state machine. Nothing here can release access to an app:
 * the only session mutation is [advance], the terminal decision (continue /
 * leave) is taken by the Activity and reported through the coordinator.
 *
 * The phase timer is a GATE at the screen level, not here: [remainingPhaseMs]
 * tells the UI how long the phase's button must stay locked; [advance] itself
 * stays unconditionally available so the lifecycle remains fully testable.
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class UrgeSessionViewModel(app: Application) : AndroidViewModel(app) {

    /** Same clock the coordinator stamps its sessions with, so gates line up. */
    private val protocol = UrgeProtocol { UrgeSessionCoordinator.clock() }

    private val recoveryPreferences = RecoveryPreferences(app)

    /** Recovery preferences: discreet rendering flag and the personal commitment. */
    val recoverySettings: StateFlow<RecoverySettings> = recoveryPreferences.settings
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = RecoverySettings()
        )

    /**
     * The pause image the user chose, decoded and bounded for display. Null when
     * no image was chosen or the file cannot be read (missing file, decode
     * error): the session simply renders without it, never fails.
     */
    val pauseImage: StateFlow<ImageBitmap?> = recoverySettings
        .map { it.pauseImageName }
        .distinctUntilChanged()
        .mapLatest { name ->
            if (name.isBlank()) {
                null
            } else {
                withContext(Dispatchers.IO) {
                    loadPauseImageBitmap(getApplication(), name, MAX_IMAGE_PX)?.asImageBitmap()
                }
            }
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = null
        )

    /** The session the screen renders, or null before the launch is acknowledged. */
    var session by mutableStateOf<UrgeSession?>(null)
        private set

    /**
     * Milliseconds left in the current phase, refreshed whenever [advance]
     * moves the session. The screen reads it once per composition (it seeds the
     * button's fill animation), so no heartbeat is needed here.
     */
    var remainingPhaseMs by mutableStateOf(0L)
        private set

    /** True once the session reached its terminal Choice phase. */
    val isChoicePhase: Boolean
        get() = session?.phase == UrgePhase.Choice

    /** Binds an acknowledged session and measures its first phase. */
    fun bindSession(session: UrgeSession) {
        this.session = session
        updateRemaining()
    }

    /**
     * Moves to the next phase. The UI only calls this once the phase timer has
     * run out; the call itself is unconditional so the lifecycle stays simple
     * and testable. Choice is terminal and returned unchanged.
     */
    fun advance() {
        val current = session ?: return
        session = protocol.advance(current)
        updateRemaining()
    }

    private fun updateRemaining() {
        remainingPhaseMs = session?.let { protocol.remainingPhaseMs(it) } ?: 0L
    }

    private companion object {
        /** Bounds the pause image decode: large photos must not OOM the session. */
        const val MAX_IMAGE_PX = 1024
    }
}