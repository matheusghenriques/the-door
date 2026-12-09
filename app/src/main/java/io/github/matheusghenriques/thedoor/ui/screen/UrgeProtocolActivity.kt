package io.github.matheusghenriques.thedoor.ui.screen

import android.content.Context
import io.github.matheusghenriques.thedoor.applyLanguageLocale
import io.github.matheusghenriques.thedoor.currentLanguageCode
import kotlinx.coroutines.runBlocking

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import io.github.matheusghenriques.thedoor.R
import io.github.matheusghenriques.thedoor.recovery.UrgeOutcome
import io.github.matheusghenriques.thedoor.recovery.UrgePhase
import io.github.matheusghenriques.thedoor.recovery.UrgeProtocol
import io.github.matheusghenriques.thedoor.recovery.UrgeSessionCoordinator
import io.github.matheusghenriques.thedoor.ui.theme.TheDoorTheme
import io.github.matheusghenriques.thedoor.ui.viewmodel.UrgeSessionViewModel

/**
 * "Pause & Choose" (Pausa e escolha) session screen.
 *
 * Launched by the accessibility service when a designated app comes to the
 * foreground — the ONLY way this screen exists. The launch is only honoured
 * once the Activity is actually visible: `onResume` acknowledges it through
 * [UrgeSessionCoordinator], and a stale or failed launch finishes the Activity
 * immediately so the caller's redirect fallback stays in control.
 *
 * Session rules enforced here:
 * - The pause is not skippable: each phase's advance button stays locked until
 *   its timer runs out (the [TimedButton] fill animation shows the progress),
 *   and there is no skip control at all.
 * - Back press, screen-off, recents, leaving in any way without a normal
 *   ending: the session is ABANDONED and access is NOT released. Leaving
 *   early never buys access to the app — the next open pauses again.
 * - "Continue to the app" simply finishes: the target app's own task resumes
 *   below with its state intact, and the target app is never relaunched. It is
 *   the only ending that spends the app's cooldown.
 * - "Go to home" is always available, in every phase: giving up on entering the
 *   app is a legitimate choice, never a punishment.
 */
class UrgeProtocolActivity : ComponentActivity() {

    companion object {
        /** Id returned by [UrgeSessionCoordinator.beginLaunch]. */
        const val EXTRA_LAUNCH_ID = "urge_launch_id"

        /** App the user was about to open. Always present. */
        const val EXTRA_TARGET_PACKAGE = "urge_target_package"

        /** Session length in minutes, supplied by the user. */
        const val EXTRA_TOTAL_SECONDS = "urge_total_seconds"
    }

    /** Where the user lands once the session is over. */
    private enum class Destination {
        /** Nothing to launch: the blocked app's own task resumes below. */
        StayBehind,

        /** Explicit system home intent. */
        SystemHome
    }

    private val launchId: Long by lazy { intent.getLongExtra(EXTRA_LAUNCH_ID, 0L) }
    private val targetPackage: String by lazy {
        intent.getStringExtra(EXTRA_TARGET_PACKAGE) ?: ""
    }
    private val totalSeconds: Int by lazy {
        intent.getIntExtra(EXTRA_TOTAL_SECONDS, UrgeProtocol.DEFAULT_TOTAL_SECONDS)
    }

    private lateinit var sessionViewModel: UrgeSessionViewModel

    /** Acknowledge is a one-shot attempt; later resumes only rebind. */
    private var acknowledgementAttempted = false

    /** A normal ending was recorded: never abandon from onStop/onDestroy. */
    private var endedNormally = false

    /** The abandon path already ran: never repeat its navigation. */
    private var abandoning = false

    override fun attachBaseContext(newBase: Context) {
        // Launched by the accessibility service, with no MainActivity in the
        // picture: read the CURRENT choice here so a session that starts after
        // an in-app language change uses the language in force.
        super.attachBaseContext(
            applyLanguageLocale(newBase, runBlocking { currentLanguageCode(newBase) })
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        sessionViewModel = ViewModelProvider(this)[UrgeSessionViewModel::class.java]

        // Back is never a normal ending: it abandons the session and lands the
        // user on the safe side, it never releases access to the target app.
        onBackPressedDispatcher.addCallback(this) { abandonAndLeave() }

        setContent {
            TheDoorTheme {
                UrgeSessionScreen(
                    viewModel = sessionViewModel,
                    onContinueToApp = {
                        endSessionNormally(UrgeOutcome.Continue, Destination.StayBehind)
                    },
                    onLeave = {
                        endSessionNormally(UrgeOutcome.GoHome, Destination.SystemHome)
                    }
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()

        // A session that was already acknowledged (this instance was recreated,
        // e.g. by a configuration change) is simply rebound and continued.
        val active = UrgeSessionCoordinator.activeSession.value
        if (active != null && active.id == launchId) {
            sessionViewModel.bindSession(active)
            return
        }

        if (acknowledgementAttempted) return
        acknowledgementAttempted = true

        // Real visibility: turn the pending launch into the running session. A
        // stale or already consumed launch ends the Activity right away.
        if (!UrgeSessionCoordinator.acknowledge(launchId, totalSeconds)) {
            finish()
            return
        }
        val started = UrgeSessionCoordinator.activeSession.value
        if (started == null) {
            finish()
            return
        }
        sessionViewModel.bindSession(started)
    }

    override fun onStop() {
        super.onStop()
        // The session is no longer visible without a normal ending: screen off,
        // home button, recents. Abandon it now — the target app must not be
        // reachable through a pause the user simply walked away from, and a
        // half-alive session must not block the next launch either.
        if (!endedNormally && !abandoning && UrgeSessionCoordinator.isSessionActive) {
            abandonAndLeave()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isFinishing && !endedNormally && !abandoning) {
            // Destroyed without a normal ending: access is never released.
            abandoning = true
            UrgeSessionCoordinator.abandonSession(launchId)
            goTo(Destination.SystemHome)
        }
    }

    /** A normal ending: the user picked. Records the outcome and leaves. */
    private fun endSessionNormally(outcome: UrgeOutcome, destination: Destination) {
        if (endedNormally || abandoning) return
        endedNormally = true
        UrgeSessionCoordinator.finishSession(launchId, outcome)
        goTo(destination)
        finish()
    }

    /** Back press, stop, or any other non-normal ending: abandon, never release. */
    private fun abandonAndLeave() {
        if (endedNormally || abandoning) return
        abandoning = true
        UrgeSessionCoordinator.abandonSession(launchId)
        goTo(Destination.SystemHome)
        finish()
    }

    private fun goTo(destination: Destination) {
        when (destination) {
            Destination.StayBehind -> {
                // Nothing to launch: the target app's own task resumes below,
                // with whatever state the user had left it in.
            }

            Destination.SystemHome -> startActivity(
                Intent(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_HOME)
                    .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }
}

/** Visual radius of the pause image's rounded corners. */
private val PauseImageCornerRadius = 20.dp

/**
 * The session itself: phase indicator, phase prompt and the phase controls.
 *
 * The user's image expands through ALL the space between the session text and
 * the buttons, on every phase, with genuinely rounded corners (the clip rounds
 * the rectangle the bitmap is actually painted in — clipping the whole layout
 * node would round invisible letterbox space instead).
 *
 * Each phase's advance button is a [TimedButton] that fills while the phase
 * timer runs and only unlocks when it is done — the pause cannot be skipped,
 * and leaving to home is always one tap away.
 */
@Composable
private fun UrgeSessionScreen(
    viewModel: UrgeSessionViewModel,
    onContinueToApp: () -> Unit,
    onLeave: () -> Unit
) {
    // Plain reads: the ViewModel's snapshot state is tracked by composition.
    val session = viewModel.session
    val remainingMs = viewModel.remainingPhaseMs
    val recovery by viewModel.recoverySettings.collectAsState()
    val pauseImage by viewModel.pauseImage.collectAsState()

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.systemBars)
        ) {
            // Scrollable session text: title, phase indicator, prompt and (in
            // the late phases) the commitment. Natural height, never weighted.
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Spacer(Modifier.height(32.dp))

                Text(
                    text = stringResource(R.string.urge_title),
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onBackground,
                    textAlign = TextAlign.Center
                )

                Spacer(Modifier.height(24.dp))

                val phase = session?.phase
                PhaseIndicator(phase = phase)

                Spacer(Modifier.height(24.dp))

                Text(
                    text = phasePrompt(phase),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                    textAlign = TextAlign.Center
                )

                val commitment = recovery.commitmentText
                if (recovery.commitmentDisplayEnabled && commitment.isNotBlank() &&
                    (phase == UrgePhase.Reflect || phase == UrgePhase.Choice)
                ) {
                    Spacer(Modifier.height(16.dp))
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant
                    ) {
                        Text(
                            text = commitment,
                            style = MaterialTheme.typography.bodyMedium,
                            fontStyle = FontStyle.Italic,
                            color = MaterialTheme.colorScheme.onSurface,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(16.dp)
                        )
                    }
                }

                Spacer(Modifier.height(16.dp))
            }

            // The user's image expands through all the space left between the
            // session text and the buttons, on every phase. Absent when none
            // was chosen or it cannot be read: never a placeholder, never a
            // failure — the space simply stays empty.
            val image = pauseImage
            if (image != null) {
                Image(
                    bitmap = image,
                    contentDescription = null,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 8.dp)
                        .clipToPaintedImage(image, PauseImageCornerRadius),
                    contentScale = ContentScale.Fit
                )
            } else {
                Spacer(Modifier.weight(1f))
            }

            // Buttons pinned to the bottom of the screen, always.
            Column(modifier = Modifier.padding(horizontal = 24.dp)) {
                // The phase gate: the button fills while the timer runs and
                // only unlocks afterwards. While it fills there is no other way
                // forward except leaving the app behind.
                TimedButton(
                    text = stringResource(
                        if (session?.phase == UrgePhase.Choice) R.string.urge_btn_continue
                        else R.string.urge_btn_next
                    ),
                    onClick = {
                        if (session?.phase == UrgePhase.Choice) onContinueToApp()
                        else viewModel.advance()
                    },
                    delayMillis = remainingMs.toInt().coerceAtLeast(1),
                    restartKey = session?.phase,
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(Modifier.height(12.dp))

                TextButton(
                    onClick = onLeave,
                    text = stringResource(R.string.urge_btn_home),
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(Modifier.height(32.dp))
            }
        }
    }
}

/**
 * Rounds the corners of exactly the rectangle the bitmap is PAINTED in
 * (`ContentScale.Fit` letterboxes inside the layout node; clipping the node
 * would round invisible empty space). The image itself is never cropped.
 */
@Composable
private fun Modifier.clipToPaintedImage(
    bitmap: ImageBitmap,
    radius: Dp
): Modifier {
    val radiusPx = with(LocalDensity.current) { radius.toPx() }
    return this.drawWithContent {
        val scale = minOf(
            size.width / bitmap.width.toFloat(),
            size.height / bitmap.height.toFloat()
        )
        val paintedWidth = bitmap.width * scale
        val paintedHeight = bitmap.height * scale
        val left = (size.width - paintedWidth) / 2f
        val top = (size.height - paintedHeight) / 2f
        val path = Path().apply {
            addRoundRect(
                RoundRect(
                    Rect(left, top, left + paintedWidth, top + paintedHeight),
                    CornerRadius(radiusPx)
                )
            )
        }
        clipPath(path) { this@drawWithContent.drawContent() }
    }
}

/** Four steps, in order: Pause, Notice, Reflect, Choose. */
@Composable
private fun PhaseIndicator(phase: UrgePhase?) {
    val current = phase ?: UrgePhase.Pause
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically
    ) {
        PhaseStep(
            label = stringResource(R.string.urge_phase_pause),
            isCurrent = current == UrgePhase.Pause
        )
        PhaseStep(
            label = stringResource(R.string.urge_phase_notice),
            isCurrent = current == UrgePhase.Notice
        )
        PhaseStep(
            label = stringResource(R.string.urge_phase_reflect),
            isCurrent = current == UrgePhase.Reflect
        )
        PhaseStep(
            label = stringResource(R.string.urge_phase_choice),
            isCurrent = current == UrgePhase.Choice
        )
    }
}

@Composable
private fun PhaseStep(label: String, isCurrent: Boolean) {
    val dotColor = when {
        !isCurrent -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.25f)
        else -> MaterialTheme.colorScheme.primary
    }
    val labelColor = when {
        !isCurrent -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f)
        else -> MaterialTheme.colorScheme.primary
    }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            modifier = Modifier
                .size(if (isCurrent) 10.dp else 8.dp)
                .background(dotColor, CircleShape)
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
            color = labelColor
        )
    }
}

/** Big tap target for leaving — always available, never disabled. */
@Composable
private fun TextButton(
    onClick: () -> Unit,
    text: String,
    modifier: Modifier = Modifier
) {
    OutlinedButton(
        onClick = onClick,
        modifier = modifier.height(56.dp)
    ) {
        Text(text = text, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun phasePrompt(phase: UrgePhase?): String = when (phase ?: UrgePhase.Pause) {
    UrgePhase.Pause -> stringResource(R.string.pause_choose_pause_prompt)
    UrgePhase.Notice -> stringResource(R.string.pause_choose_notice_prompt)
    UrgePhase.Reflect -> stringResource(R.string.pause_choose_reflect_prompt)
    UrgePhase.Choice -> stringResource(R.string.pause_choose_choice_prompt)
}