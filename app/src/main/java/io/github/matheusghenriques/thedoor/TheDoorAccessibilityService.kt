package io.github.matheusghenriques.thedoor

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.admin.DevicePolicyManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import io.github.matheusghenriques.thedoor.data.AppConfig
import io.github.matheusghenriques.thedoor.data.AppLimitRepository
import io.github.matheusghenriques.thedoor.data.AppPreferences
import io.github.matheusghenriques.thedoor.data.CurrentUsageProvider
import io.github.matheusghenriques.thedoor.data.OpenCountProvider
import io.github.matheusghenriques.thedoor.data.PackageConstants
import io.github.matheusghenriques.thedoor.data.ProtectionConfig
import io.github.matheusghenriques.thedoor.data.ProtectionOverlayManager
import io.github.matheusghenriques.thedoor.data.ProtectionShield
import io.github.matheusghenriques.thedoor.data.PauseAppSettings
import io.github.matheusghenriques.thedoor.data.RecoveryPreferences
import io.github.matheusghenriques.thedoor.data.RecoverySettings
import io.github.matheusghenriques.thedoor.data.RedirectConfig
import io.github.matheusghenriques.thedoor.data.RedirectType
import io.github.matheusghenriques.thedoor.data.TimeSchedule
import io.github.matheusghenriques.thedoor.data.UsageTracker
import io.github.matheusghenriques.thedoor.data.WindowSnapshot
import io.github.matheusghenriques.thedoor.data.resolveOverlayPhrase
import io.github.matheusghenriques.thedoor.recovery.UrgeLaunchPolicy
import io.github.matheusghenriques.thedoor.recovery.UrgeOutcome
import io.github.matheusghenriques.thedoor.recovery.UrgeSessionCoordinator
import io.github.matheusghenriques.thedoor.ui.screen.UrgeProtocolActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference

@SuppressLint("AccessibilityPolicy")
class TheDoorAccessibilityService : AccessibilityService() {

    companion object {
        const val EXTRA_REDIRECT_PHRASE = "redirect_phrase"
        private const val NOTIFICATION_CHANNEL_ID = "limit_warnings"
        private const val NOTIFICATION_CHANNEL_NAME = "Limit Warnings"
        private const val NOTIFICATION_ID_BASE = 1000
        private val BLOCKED_ACCESSIBILITY =
            listOf("accessibility", "acessibilidade", "aplicativos instalados", "installed apps")
        private val BLOCKED_DEV_OPTIONS =
            listOf("developer options", "opções do desenvolvedor", "opções de desenvolvedor")
        private val BLOCKED_VPN =
            listOf("vpn", "more connection settings", "mais configurações de conexão")
        private val BLOCKED_PRIVATE_DNS = listOf("private dns", "dns privado")
        private val BLOCKED_THE_DOOR = listOf("the door engine", "the door")
        private val BLOCKED_RETHINK = listOf("rethink")
        private val BLOCKED_LANGUAGE = listOf("language", "idioma")
        private val BLOCKED_ADMIN = listOf("admin", "administrador")
        private val BLOCKED_ADD_APPS_SECURE_FOLDER =
            listOf("AddAppsActivity", "add apps", "adicionar aplicativos")
        private val BLOCKED_UNKNOWN_INSTALL =
            listOf("install unknown apps", "instalar apps desconhecidos")
        private val BLOCKED_AUTO_BLOCKER =
            listOf("turn off auto blocker", "desativar o bloqueador automático")
        // One UI "Alert center" — reached through the generic SubSettings host,
        // so the window TITLE is the only discriminator. The EN string was
        // captured on-device (One UI 8 / Android 16); the pt-BR one is unverified
        // — a wrong translation means silent no-op on pt-BR devices (the known
        // keyword-matching gotcha), never a false block. Event-only on purpose:
        // "alert center" also appears as a menu item on the Settings home screen
        // in some languages, and a content scan would lock the whole Settings app.
        private val BLOCKED_ALERT_CENTER = listOf("alert center", "central de alertas")
        // One UI QS tile-edit drawer handle ("Available controls handle, Double tap
        // to close"). The EN string was verified on One UI 8 / Android 16; the pt-BR
        // one is unverified — a wrong translation here means silent no-op on pt-BR
        // devices (known keyword-matching gotcha), never a false block.
        private val BLOCKED_QS_EDIT =
            listOf("available controls", "controles disponíveis")
        private val CONTENT_BLOCKED_ACCESSIBILITY =
            listOf("aplicativos instalados", "installed apps")
        private const val WINDOW_SCAN_THROTTLE_MS = 150L
        // Preventive floating-Settings starts are deferred this long so the service
        // can veto known-exempt windows (device-credential screens, Samsung
        // Bluetooth/Wi-Fi dialogs). Their discriminating className event arrives
        // 40–390 ms after the window becomes visible to the scan (captured on
        // device); the veto must land before the start fires.
        private const val PREVENTIVE_DEFER_MS = 700L
        private const val OVERLAY_POLL_MS = 1_000L
        private const val CONTENT_SCAN_MAX_NODES = 400
        private const val RAPID_BLOCK_COUNT = 5
        private const val RAPID_BLOCK_WINDOW_MS = 10_000L
        private const val RAPID_BLOCK_DEDUP_MS = 50L
        // How long a launched "Pause & Choose" activity gets to report real
        // visibility. A launch that stays invisible past this deadline is treated
        // as failed and the user lands through the ordinary block-style redirect,
        // never inside the target app.
        private const val URGE_ACK_TIMEOUT_MS = 5_000L

        // Landing verification for app blocks: how long to wait after the
        // redirect before checking the user really left, and how many retries
        // are allowed (bounded, so it can never loop).
        private const val REDIRECT_VERIFY_DELAY_MS = 1_000L
        private const val REDIRECT_VERIFY_MAX_ATTEMPTS = 2

    }

    private val userBlockedApps = ConcurrentHashMap<String, Boolean>()
    private val appLimitsMs = ConcurrentHashMap<String, Long>()
    private val scheduledApps = ConcurrentHashMap<String, List<TimeSchedule>>()
    private val maxOpensMap = ConcurrentHashMap<String, Int>()
    private val openCounts = ConcurrentHashMap<String, Int>()

    private val handler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private lateinit var tracker: UsageTracker
    private lateinit var repo: AppLimitRepository
    private lateinit var shield: ProtectionShield
    private lateinit var overlayManager: ProtectionOverlayManager

    private var lastActiveApp: String? = null
    private var trackedNotificationDate: String = ""
    private val notifiedThresholds = ConcurrentHashMap<String, Int>()
    private val appNameCache = ConcurrentHashMap<String, String>()

    @Volatile
    private var cachedRedirectConfig = RedirectConfig()

    // "Pause & Choose": cached recovery settings (commitment, per-app pause
    // configuration, pause image) and the pure launch policy. The protocol is
    // a consumer of the event path, never a dependency of enforcement: if any of
    // it fails, the ordinary redirect/HOME landing still happens.
    @Volatile
    private var cachedRecoverySettings = RecoverySettings()

    /** package -> when its in-app re-pause becomes due (elapsedRealtime). */
    private val reAskDue = ConcurrentHashMap<String, Long>()

    private lateinit var recoveryPrefs: RecoveryPreferences
    private val launchPolicy = UrgeLaunchPolicy({ SystemClock.elapsedRealtime() })

    /** One-shot guard for the legacy redirect-phrase migration. */
    @Volatile
    private var legacyMigrationDone = false

    @Volatile
    private var cachedConfigs: Map<String, AppConfig> = emptyMap()

    @Volatile
    private var setupComplete = false
    private var trackedOpensDate: String = ""

    private var lastTimeChangeCheck: Long = 0L
    private var lastWindowScanAt: Long = 0L
    private var redirectPending = false

    /** Package whose block is waiting for its landing verification, if any. */
    private var redirectVerifyPackage: String? = null

    /** Remaining verification retries for the pending landing check. */
    private var redirectVerifyAttemptsLeft = 0

    private val screenOffReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    tracker.onScreenOff()
                    // Hide the containment overlay so the keyguard stays usable; the
                    // incident state survives and is re-asserted after unlock.
                    overlayManager.hide()
                    stopOverlayPoll()
                    shield.onScreenOff()
                }

                Intent.ACTION_USER_PRESENT -> {
                    if (setupComplete) {
                        // Re-assert containment as soon as the keyguard lifts.
                        // Re-assertions must not record escalation: they restore a
                        // known incident, they are not new attack detections.
                        handler.post { assertProtectionOverlay(force = true, recordEscalation = false) }
                    }
                }
            }
        }
    }

    private val protectionConfig = AtomicReference(ProtectionConfig())
    private val appPrefs by lazy { AppPreferences(this) }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        trackedNotificationDate = currentDateString()
        repo = AppLimitRepository(this)
        tracker = UsageTracker(this)
        shield = ProtectionShield({ SystemClock.uptimeMillis() }, packageName)
        overlayManager = ProtectionOverlayManager(this)

        scope.launch { watchConfigChanges() }
        scope.launch { watchRedirectConfig() }
        recoveryPrefs = RecoveryPreferences(this)
        scope.launch {
            recoveryPrefs.settings.collect { settings ->
                cachedRecoverySettings = settings
            }
        }
        // The session is only "spent" once the user actually continued into the
        // app. Every other ending (Go to Home, back press, giving up, the pause
        // being interrupted) re-arms the target completely, so leaving early can
        // never buy free access to the app.
        scope.launch {
            UrgeSessionCoordinator.sessionEnded.collect { end ->
                val pause = cachedRecoverySettings.pauseApps[end.targetPackage]
                if (end.outcome == UrgeOutcome.Continue) {
                    // Cooldown never shorter than the grace: the configured
                    // duration can be as low as 30 s, and stepping out and back
                    // into the app right after must not start a new session.
                    val entrySeconds = (pause?.entrySeconds ?: 60).toLong()
                    val cooldownMs = maxOf(entrySeconds, UrgeLaunchPolicy.GRACE_MS / 1_000L) * 1_000L
                    Log.d("DoorBug", "Pause&Choose continued pkg=${end.targetPackage}: cooldown ${cooldownMs}ms")
                    launchPolicy.onLaunchAcknowledged(end.targetPackage, cooldownMs)
                    // Tolerance for "I am inside the app already": honoured by
                    // the in-app re-pause path, which bypasses the cooldown.
                    launchPolicy.armGrace(end.targetPackage)
                    // The user is inside the app now: an opt-in re-pause may
                    // become due after the configured continuous-use window.
                    if (pause != null && pause.reAskEnabled) {
                        reAskDue[end.targetPackage] =
                            SystemClock.elapsedRealtime() + pause.reAskAfterSeconds * 1_000L
                    } else {
                        reAskDue.remove(end.targetPackage)
                    }
                } else {
                    Log.d("DoorBug", "Pause&Choose ended pkg=${end.targetPackage} outcome=${end.outcome}: target re-armed")
                    launchPolicy.resetTarget(end.targetPackage)
                    reAskDue.remove(end.targetPackage)
                }
            }
        }
        scope.launch {
            appPrefs.onboardingComplete.collect { complete ->
                setupComplete = complete
            }
        }
        scope.launch {
            appPrefs.protectionConfig.collect { config ->
                protectionConfig.set(config)
            }
        }

        handler.postDelayed(gradualReductionCheck, 6 * 60 * 60 * 1000L)
        handler.postDelayed(limitCheckRunnable, 5_000L)

        val filter = IntentFilter(Intent.ACTION_SCREEN_OFF).apply {
            addAction(Intent.ACTION_USER_PRESENT)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(screenOffReceiver, filter, RECEIVER_EXPORTED)
        } else {
            registerReceiver(screenOffReceiver, filter)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        // Belt-and-suspenders: the XML config already declares these flags; re-apply
        // at runtime (AppLock pattern) in case the declarative load is degraded.
        try {
            val info = serviceInfo
            info.flags = info.flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or
                    AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS
            serviceInfo = info
        } catch (e: Exception) {
            Log.d("DoorBug", "onServiceConnected flags failed: ${e::class.java.simpleName}")
        }
        // Covers the rebind-after-crash case with a protected window already open.
        if (setupComplete) {
            handler.post { assertProtectionOverlay(force = true, recordEscalation = false) }
        }
    }

    private suspend fun watchConfigChanges() {
        repo.allConfigs.collect { configs ->
            cachedConfigs = configs
            userBlockedApps.clear()
            userBlockedApps.putAll(configs.filter { it.value.blocked }.keys.associateWith { true })
            appLimitsMs.clear()
            recalcAppLimitsMs()
            scheduledApps.clear()
            scheduledApps.putAll(configs.mapValues { (_, cfg) -> cfg.schedules }
                .filter { it.value.isNotEmpty() })
            maxOpensMap.clear()
            maxOpensMap.putAll(configs.mapValues { it.value.maxOpensPerDay }
                .filter { it.value != null }.mapValues { it.value!! })
            val today = currentDateString()
            if (trackedOpensDate != today) {
                openCounts.clear()
                trackedOpensDate = today
            }
            OpenCountProvider.openCounts.value = openCounts.toMap()
        }
    }

    private fun recalcAppLimitsMs() {
        val todayDow = Calendar.getInstance().get(Calendar.DAY_OF_WEEK)
        appLimitsMs.clear()
        cachedConfigs.forEach { (pkg, cfg) ->
            val limitMin =
                cfg.perDayLimits[todayDow] ?: cfg.perDayLimits.values.maxOrNull() ?: return@forEach
            appLimitsMs[pkg] = limitMin * 60 * 1000L
        }
    }

    private suspend fun watchRedirectConfig() {
        repo.redirectConfig.collect { config ->
            cachedRedirectConfig = config
            // One-shot, idempotent: carries the legacy redirect phrase into the
            // personal commitment the first time the config is seen.
            if (!legacyMigrationDone) {
                legacyMigrationDone = true
                migrateLegacyRecoveryPhrase(config)
            }
        }
    }

    private suspend fun migrateLegacyRecoveryPhrase(config: RedirectConfig) {
        val legacyIsTheDoor = config.type == RedirectType.THE_DOOR
        val legacyPhrase = config.theDoorPhrase.takeIf { legacyIsTheDoor } ?: ""
        try {
            recoveryPrefs.migrateLegacyPhraseIfNeeded(
                legacyPhrase = legacyPhrase,
                legacyIsTheDoor = legacyIsTheDoor
            )
        } catch (e: Exception) {
            // The migration is a convenience, never a protection path: a failure
            // here leaves the legacy phrase exactly where it was.
            Log.w("DoorBug", "legacy recovery migration failed: ${e::class.java.simpleName}")
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacks(gradualReductionCheck)
        handler.removeCallbacks(limitCheckRunnable)
        handler.removeCallbacks(redirectVerifyRunnable)
        stopOverlayPoll()
        overlayManager.hide()
        try {
            unregisterReceiver(screenOffReceiver)
        } catch (_: Exception) {
        }
    }

    private val gradualReductionCheck = object : Runnable {
        override fun run() {
            scope.launch { repo.applyGradualReductions() }
            handler.postDelayed(this, 6 * 60 * 60 * 1000L)
        }
    }

    private val limitCheckRunnable = object : Runnable {
        override fun run() {
            // In-app re-pauses: cheap no-op unless a Continue armed one.
            checkReAskPauses()

            val tcc = TimeChangeReceiver.lastTimeChangeAt
            if (tcc > lastTimeChangeCheck) {
                lastTimeChangeCheck = tcc
                recalcAppLimitsMs()
                openCounts.clear()
                OpenCountProvider.openCounts.value = openCounts.toMap()
                notifiedThresholds.clear()
                trackedNotificationDate = currentDateString()
            }

            val today = currentDateString()
            if (trackedNotificationDate != today) {
                notifiedThresholds.clear()
                trackedNotificationDate = today
                recalcAppLimitsMs()
                openCounts.clear()
                OpenCountProvider.openCounts.value = openCounts.toMap()
                tracker.onDayReset()
            }
            val nextDelay = lastActiveApp?.let { app ->
                appLimitsMs[app]?.let { limitMs ->
                    val usage = tracker.getCurrentUsage(app)
                    val remaining = limitMs - usage
                    if (remaining <= 0) {
                        triggerBlock(blockedPackage = packageName)
                    } else {
                        val thresholds = listOf(900_000, 300_000, 60_000)
                        for (threshold in thresholds) {
                            if (threshold in remaining..<limitMs) {
                                val notified = notifiedThresholds[app] ?: Int.MAX_VALUE
                                if (threshold < notified) {
                                    showLimitWarning(app, threshold)
                                    notifiedThresholds[app] = threshold
                                }
                            }
                        }
                    }
                    val delay = when {
                        remaining > 915_000L -> remaining - 915_000L
                        remaining > 900_000L -> 20_000L
                        remaining > 315_000L -> remaining - 315_000L
                        remaining > 300_000L -> 20_000L
                        remaining > 75_000L -> remaining - 75_000L
                        remaining > 60_000L -> 20_000L
                        remaining > 20_000L -> 40_000L.coerceAtMost(remaining - 5_000L)
                        else -> remaining + 5_000L
                    }
                    delay
                }
            } ?: 300_000L
            if (appLimitsMs.isNotEmpty()) {
                CurrentUsageProvider.currentUsage.value = tracker.getAllUsage(appLimitsMs.keys)
            }
            tracker.save()
            handler.postDelayed(this, nextDelay)
        }
    }

    private var rapidBlockCount = 0
    private var lastBlockAt = 0L

    private fun triggerBlock(recordRapidBlock: Boolean = true, blockedPackage: String? = null) {
        if (recordRapidBlock) {
            val blockNow = SystemClock.uptimeMillis()
            val gap = blockNow - lastBlockAt
            lastBlockAt = blockNow
            if (gap >= RAPID_BLOCK_DEDUP_MS) {
                rapidBlockCount = if (gap <= RAPID_BLOCK_WINDOW_MS) rapidBlockCount + 1 else 1
                Log.d("DoorBug", "RapidBlock count=$rapidBlockCount gap=${gap}ms")
                if (rapidBlockCount >= RAPID_BLOCK_COUNT) {
                    rapidBlockCount = 0
                    Log.d("DoorBug", "RapidBlock 5 blocks in chain -> lockScreenViaAdmin")
                    lockScreenViaAdmin()
                }
            }
        }

        performGlobalAction(GLOBAL_ACTION_BACK)

        // Collapse stacked redirects: under event spam each triggerBlock used to post
        // its own delayed redirect, causing N startActivity calls. The pending
        // runnable covers the state; skipping never suppresses the BACK above.
        if (redirectPending) return
        redirectPending = true

        // Snapshot the redirect config NOW: the delayed runnable below must act
        // on the decision that was actually taken, not on whatever the user
        // changed in the meantime.
        val config = cachedRedirectConfig

        handler.postDelayed({
            redirectPending = false
            var navigated = false

            if (config.type != RedirectType.NONE) {
                val targetPkg = when (config.type) {
                    RedirectType.APP -> config.appPackage
                    RedirectType.THE_DOOR -> packageName
                    RedirectType.NONE -> ""
                }

                if (targetPkg.isNotBlank() && !userBlockedApps.containsKey(targetPkg) && !appLimitsMs.containsKey(
                        targetPkg
                    ) && !isScheduleActive(targetPkg)
                ) {
                    val intent = if (config.type == RedirectType.APP) {
                        packageManager.getLaunchIntentForPackage(config.appPackage)
                    } else {
                        packageManager.getLaunchIntentForPackage(packageName)
                    }
                    if (intent != null) {
                        if (config.type == RedirectType.THE_DOOR && config.theDoorPhrase.isNotBlank()) {
                            intent.putExtra(EXTRA_REDIRECT_PHRASE, config.theDoorPhrase)
                        }
                        // Resume, never relaunch: the destination keeps its own
                        // task and state (The Door shows the phrase on the
                        // existing instance via onNewIntent; a redirect target
                        // keeps its tabs/position). CLEAR_TASK would wipe both.
                        intent.addFlags(
                            if (config.type == RedirectType.THE_DOOR) {
                                Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                            } else {
                                Intent.FLAG_ACTIVITY_NEW_TASK
                            }
                        )
                        startActivity(intent)
                        navigated = true
                    }
                }
            }

            // Never leave the user parked on a blocked screen: if no redirect fired
            // (type NONE or invalid/blocked target), fall back to HOME.
            if (!navigated) {
                performGlobalAction(GLOBAL_ACTION_HOME)
            }

            if (config.toastEnabled && config.toastMessage.isNotBlank()) {
                Toast.makeText(applicationContext, config.toastMessage, Toast.LENGTH_SHORT).show()
            }

            // Verify the landing instead of trusting it: if the user is still in
            // the blocked app (tapped back inside the 30 ms window, or the
            // redirect lost the race), block once more — bounded, so it can
            // never loop, and never advancing the rapid-block counter.
            if (blockedPackage != null) {
                redirectVerifyPackage = blockedPackage
                redirectVerifyAttemptsLeft = REDIRECT_VERIFY_MAX_ATTEMPTS
                handler.postDelayed(redirectVerifyRunnable, REDIRECT_VERIFY_DELAY_MS)
            }
        }, 30L)
    }

    /**
     * Checks, once per scheduled verification, that the user actually LEFT the
     * blocked app. `lastActiveApp` is the service's own foreground tracking: a
     * working redirect moves it to the launcher, The Door or the redirect
     * target, and a failed one leaves it on the blocked package.
     */
    private val redirectVerifyRunnable: Runnable = object : Runnable {
        override fun run() {
            val pkg = redirectVerifyPackage ?: return
            if (lastActiveApp != pkg) return
            if (redirectVerifyAttemptsLeft <= 0) {
                Log.w("DoorBug", "redirect verify exhausted pkg=$pkg: user still inside")
                redirectVerifyPackage = null
                return
            }
            redirectVerifyAttemptsLeft--
            Log.w("DoorBug", "redirect verify: still inside pkg=$pkg, blocking again")
            redirectVerifyPackage = null
            handler.removeCallbacks(redirectVerifyRunnable)
            triggerBlock(recordRapidBlock = false, blockedPackage = pkg)
        }
    }

    /**
     * Protection-context block: everything triggerBlock does, PLUS the containment
     * overlay and the dedicated escalation counter (separate from app-limit
     * enforcement, never shared, never reset by lockNow).
     *
     * Escalation only counts triggers that arrive while the overlay is NOT yet
     * shown — i.e., real exposure moments (transitions, post-unlock races).
     * Repeated detections while already contained just extend the incident.
     */
    private fun triggerProtectionBlock(triggerPackage: String) {
        val overlayWasShown = overlayManager.isShown
        shield.startIncident(triggerPackage)
        if (overlayWasShown) return
        if (shield.recordEscalation()) {
            Log.d("DoorBug", "ProtectionShield escalation -> lockScreenViaAdmin")
            lockScreenViaAdmin()
        }
        // While the keyguard is up it already covers everything; showing the overlay
        // there would block the owner out of the lock screen. USER_PRESENT re-asserts.
        if (isKeyguardShowing()) return
        overlayManager.show(
            resolveOverlayPhrase(cachedRedirectConfig.theDoorPhrase, cachedRecoverySettings)
        )
        startOverlayPoll()
        triggerBlock(blockedPackage = triggerPackage)
    }

    /**
     * Device-credential challenge screens (ConfirmLockPassword* — the Secure Folder
     * PIN fallback, lock-screen confirms, install confirms) and Samsung's Bluetooth
     * pairing / Wi-Fi picker dialogs are compact windows of the SETTINGS package:
     * without this exclusion, blockSettingsPopups would contain them and lock the
     * user out of ordinary device operations. Matched by className, not window
     * text, because titles are localized while the classes are stable (all
     * captured on-device). Cleared when a non-View class reports outside this
     * screen group. Samsung dialog windows are suppressed AND veto the deferred
     * preventive start: their window may enter the scan before the first event.
     */
    private var suppressFloatingSettings = false

    private fun updateFloatingSettingsSuppression(pkg: String, className: String) {
        if (className.startsWith("android.view.") || className.startsWith("android.widget.")) return
        val exempted = pkg == PackageConstants.SETTINGS &&
            (className.contains("ConfirmLockPassword") ||
                className.contains("BluetoothScanDialog") ||
                className.contains("WifiPickerDialog"))
        if (exempted) {
            suppressFloatingSettings = true
            shield.vetoPreventiveStart()
        } else {
            suppressFloatingSettings = false
        }
    }

    /**
     * Evaluates the window set and applies the containment overlay decision.
     * Throttled for event-driven calls; pass force=true for poll/re-assert paths.
     *
     * Removal is state-based, never event-package-based: the overlay only lifts
     * after the shield confirms continuous absence of protected windows.
     */
    private fun assertProtectionOverlay(force: Boolean = false, recordEscalation: Boolean = true) {
        // Never evaluate containment while the keyguard is up: the lock screen must
        // stay usable, and absence/presence decisions made behind it are unreliable.
        if (isKeyguardShowing()) return

        val t = SystemClock.uptimeMillis()
        if (!force && t - lastWindowScanAt < WINDOW_SCAN_THROTTLE_MS) return
        lastWindowScanAt = t

        val windowList: List<AccessibilityWindowInfo> = try {
            windows.toList()
        } catch (_: Exception) {
            emptyList()
        }

        val contentTrigger = scanWindowsForProtectedContent(windowList)
        if (contentTrigger != null) {
            if (recordEscalation) {
                triggerProtectionBlock(contentTrigger)
            } else {
                // Re-assertion of a known incident (USER_PRESENT / service rebind):
                // containment and navigation, but no escalation and no lock.
                val wasShown = overlayManager.isShown
                shield.startIncident(contentTrigger)
                if (!wasShown) {
                    overlayManager.show(
                        resolveOverlayPhrase(
                            cachedRedirectConfig.theDoorPhrase,
                            cachedRecoverySettings
                        )
                    )
                    startOverlayPoll()
                    triggerBlock(blockedPackage = packageName)
                }
            }
            return
        }

        // QS tile-edit drawer open (blockVpn): BACK exits edit mode, closing the
        // only path for adding a VPN on/off tile to the quick settings bar.
        if (scanWindowsForQsEdit(windowList)) {
            triggerBlock(blockedPackage = packageName)
            return
        }

        val displayArea = currentDisplayArea()
        val snapshots = windowList.map { w ->
            val pkg = try {
                w.root?.packageName?.toString()
            } catch (_: Exception) {
                null
            }
            val rect = Rect()
            try {
                w.getBoundsInScreen(rect)
            } catch (_: Exception) {
            }
            WindowSnapshot(pkg, w.type, rect.width().toLong() * rect.height().toLong(), displayArea)
        }

        val wasShown = overlayManager.isShown
        // Preventive floating-Settings detection has its own toggle; exempt screens
        // (device-credential challenges, Samsung Bluetooth/Wi-Fi dialogs) suppress
        // it, and the start itself is deferred so the veto can land in time.
        val floatingDetectionEnabled =
            protectionConfig.get().blockSettingsPopups && !suppressFloatingSettings
        if (shield.onWindows(snapshots, floatingDetectionEnabled, PREVENTIVE_DEFER_MS)) {
            if (!wasShown) {
                overlayManager.show(
                    resolveOverlayPhrase(
                        cachedRedirectConfig.theDoorPhrase,
                        cachedRecoverySettings
                    )
                )
                startOverlayPoll()
                // Navigate away (redirect/HOME): steals the foreground from the
                // protected window and gives the user a sane landing screen.
                triggerBlock(blockedPackage = packageName)
            }
        } else {
            overlayManager.hide()
            stopOverlayPoll()
        }
    }

    private fun isKeyguardShowing(): Boolean = try {
        val km = getSystemService(KeyguardManager::class.java)
        km != null && km.isKeyguardLocked
    } catch (_: Exception) {
        false
    }

    /**
     * Content-based detection (phase 2): walks the node tree of visible Settings
     * windows looking for protection keywords. Closes the event.text dependency —
     * titles can arrive empty, but rendered content does not lie.
     */
    private fun scanWindowsForProtectedContent(windows: List<AccessibilityWindowInfo>): String? {
        val cfg = protectionConfig.get()
        val keywords = buildContentKeywords(cfg)
        if (keywords.isEmpty()) return null
        for (w in windows) {
            val root = try {
                w.root
            } catch (_: Exception) {
                null
            } ?: continue
            val pkg = try {
                root.packageName?.toString()
            } catch (_: Exception) {
                null
            } ?: continue
            if (pkg != PackageConstants.SETTINGS) continue
            val content = collectNodeText(root)
            if (content.isEmpty()) continue
            val lower = content.lowercase()
            if (keywords.any { lower.contains(it) }) {
                return PackageConstants.SETTINGS
            }
        }
        return null
    }

    /**
     * One UI quick-settings tile-edit detection: the "Available controls" drawer
     * (the only path for adding QS tiles) lives inside the same NotificationShade
     * window as the normal shade, so window title/class cannot discriminate —
     * only rendered content can. The handle node exists exclusively while the
     * drawer is open (verified against a normal-QS baseline dump).
     */
    private fun scanWindowsForQsEdit(windows: List<AccessibilityWindowInfo>): Boolean {
        val cfg = protectionConfig.get()
        if (!cfg.blockTileEditing) return false
        val keywords = BLOCKED_QS_EDIT
        for (w in windows) {
            val root = try {
                w.root
            } catch (_: Exception) {
                null
            } ?: continue
            val pkg = try {
                root.packageName?.toString()
            } catch (_: Exception) {
                null
            } ?: continue
            if (pkg != PackageConstants.SYSTEM_UI) continue
            val content = collectNodeText(root)
            if (content.isEmpty()) continue
            if (keywords.any { content.lowercase().contains(it) }) return true
        }
        return false
    }

    private fun collectNodeText(root: AccessibilityNodeInfo): String {
        val sb = StringBuilder()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty() && visited < CONTENT_SCAN_MAX_NODES) {
            val node = queue.removeFirst()
            visited++
            try {
                node.text?.let { sb.append(it).append(' ') }
                node.contentDescription?.let { sb.append(it).append(' ') }
            } catch (_: Exception) {
            }
            for (i in 0 until node.childCount) {
                try {
                    node.getChild(i)?.let { queue.add(it) }
                } catch (_: Exception) {
                }
            }
        }
        return sb.toString()
    }

    private fun buildSettingsKeywords(cfg: ProtectionConfig): List<String> = buildList {
        if (cfg.blockAccessibilitySettings) {
            addAll(BLOCKED_ACCESSIBILITY)
            // The service's own detail screen is gated by the accessibility toggle too,
            // not only by the uninstall toggle.
            addAll(BLOCKED_THE_DOOR)
        }
        if (cfg.blockDeveloperOptions) addAll(BLOCKED_DEV_OPTIONS)
        if (cfg.blockVpn) addAll(BLOCKED_VPN)
        if (cfg.blockPrivateDns) addAll(BLOCKED_PRIVATE_DNS)
        if (cfg.blockUninstallTheDoor) addAll(BLOCKED_THE_DOOR)
        if (cfg.blockUninstallRethink) addAll(BLOCKED_RETHINK)
        if (cfg.blockLanguageChanges) addAll(BLOCKED_LANGUAGE)
        if (cfg.blockAppInfo) addAll(BLOCKED_ADMIN)
        if (cfg.blockInstallUnknownApps) addAll(BLOCKED_UNKNOWN_INSTALL)
    }

    /**
     * Keywords for the CONTENT scan. Deliberately restricted to high-specificity
     * strings that identify the crown-jewel screens: generic terms like
     * "accessibility" or "language" also match the Settings home screen (which
     * renders them as menu items) and would lock the user out of the entire
     * Settings app. Generic terms stay in the event-based branch, which matches
     * window titles only.
     */
    private fun buildContentKeywords(cfg: ProtectionConfig): List<String> = buildList {
        if (cfg.blockAccessibilitySettings) {
            addAll(CONTENT_BLOCKED_ACCESSIBILITY)
            addAll(BLOCKED_THE_DOOR)
        }
        if (cfg.blockUninstallTheDoor) addAll(BLOCKED_THE_DOOR)
        if (cfg.blockDeveloperOptions) addAll(BLOCKED_DEV_OPTIONS)
        if (cfg.blockInstallUnknownApps) addAll(BLOCKED_UNKNOWN_INSTALL)
    }

    private fun currentDisplayArea(): Long {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val wm = getSystemService(WindowManager::class.java)
                val bounds = wm.currentWindowMetrics.bounds
                bounds.width().toLong() * bounds.height().toLong()
            } else {
                val dm = resources.displayMetrics
                dm.widthPixels.toLong() * dm.heightPixels.toLong()
            }
        } catch (_: Exception) {
            0L
        }
    }

    private val overlayPollRunnable = object : Runnable {
        override fun run() {
            if (!overlayManager.isShown) return
            assertProtectionOverlay(force = true)
            if (overlayManager.isShown) {
                handler.postDelayed(this, OVERLAY_POLL_MS)
            }
        }
    }

    private fun startOverlayPoll() {
        handler.removeCallbacks(overlayPollRunnable)
        handler.postDelayed(overlayPollRunnable, OVERLAY_POLL_MS)
    }

    private fun stopOverlayPoll() {
        handler.removeCallbacks(overlayPollRunnable)
    }

    private fun isScheduleActive(packageName: String): Boolean {
        val schedules = scheduledApps[packageName] ?: return false
        val now = Calendar.getInstance()
        val dayOfWeek = now.get(Calendar.DAY_OF_WEEK)
        val currentMin = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)
        return schedules.any { schedule ->
            dayOfWeek in schedule.daysOfWeek && currentMin >= schedule.startMinOfDay && currentMin < schedule.endMinOfDay
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && event.eventType != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED && event.eventType != AccessibilityEvent.TYPE_WINDOWS_CHANGED) return

        if (!setupComplete) return

        val packageName = event.packageName?.toString() ?: return
        val className = event.className?.toString() ?: ""

        updateFloatingSettingsSuppression(packageName, className)

        Log.d(
            "DoorBug",
            "event type=${event.eventType} pkg=$packageName cls=${event.className} text=\"${
                event.text.joinToString(" ")
            }\" contentDesc=\"${event.contentDescription}\""
        )

        if (event.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
            assertProtectionOverlay()
            return
        }

        // Throttled containment evaluation: preventive floating-window detection and
        // content-based keyword scan. Never suppresses the keyword branches below.
        assertProtectionOverlay()

        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) {
            val contentDesc = event.contentDescription?.toString()?.lowercase() ?: ""
            if (protectionConfig.get().blockPowerMenu && packageName == PackageConstants.SYSTEM_UI && contentDesc in setOf(
                    "power off,", "desligar,"
                )
            ) {
                triggerBlock(blockedPackage = packageName)
                return
            }
        }

        if (protectionConfig.get().blockPowerMenu && packageName == PackageConstants.SYSTEM_UI && className.contains(
                "SamsungGlobalActionsDialog"
            )
        ) {
            val dialogText = event.text.joinToString(" ").lowercase()
            if (dialogText.contains("side button settings") || dialogText.contains("configurações do botão lateral")) {
                lockScreenViaAdmin()
                return
            }
        }

        if (packageName == PackageConstants.SETTINGS) {
            val cfg = protectionConfig.get()
            val eventText = event.text.joinToString(" ").lowercase()
            val blockedKeywords = buildSettingsKeywords(cfg)
            val isAppInfoScreen =
                cfg.blockAppInfo && (className.contains("AppInfoDashboardActivity") || className.contains(
                    "InstalledAppDetailsActivity"
                ) || eventText.contains("app info") || eventText.contains("informações do aplicativo") || eventText.contains(
                    "info do app"
                ))
            val isAlertCenter = cfg.blockAlertCenter && className.contains("SubSettings") &&
                BLOCKED_ALERT_CENTER.any { eventText.contains(it) }
            if (blockedKeywords.any { eventText.contains(it) } || (cfg.blockAppInfo && className.contains(
                    "DeviceAdminSettingsActivity"
                )) || isAppInfoScreen || isAlertCenter) {
                triggerProtectionBlock(PackageConstants.SETTINGS)
                return
            }
        }

        if (packageName == PackageConstants.SAMSUNG_BIOMETRICS_SETTINGS) {
            val cfg = protectionConfig.get()
            val eventText = event.text.joinToString(" ").lowercase()
            if (cfg.blockAutoBlocker && BLOCKED_AUTO_BLOCKER.any { eventText.contains(it) }) {
                triggerProtectionBlock(PackageConstants.SAMSUNG_BIOMETRICS_SETTINGS)
                return
            }
        }

        val eventText = event.text.joinToString(" ").lowercase()
        if (packageName == PackageConstants.SECURE_FOLDER && protectionConfig.get().blockSecureFolderAddApps && BLOCKED_ADD_APPS_SECURE_FOLDER.any {
                className.contains(
                    it
                ) || eventText.contains(it)
            }) {
            triggerProtectionBlock(PackageConstants.SECURE_FOLDER)
            return
        }

        if (packageName == PackageConstants.AUTO_RESTART) {
            val cfg = protectionConfig.get()
            if (cfg.blockAutoRestart && className.contains("AutoRestartActivity")) {
                triggerProtectionBlock(PackageConstants.AUTO_RESTART)
                return
            }
        }

        val isNewApp = lastActiveApp != packageName

        if (isNewApp) {
            trackAppUsage(packageName)
        }

        if (userBlockedApps.containsKey(packageName)) {
            triggerBlock(blockedPackage = packageName)
            return
        }

        if (isScheduleActive(packageName)) {
            triggerBlock(blockedPackage = packageName)
            return
        }

        if (isNewApp && (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)) {
            maxOpensMap[packageName]?.let { maxOpens ->
                val count = (openCounts[packageName] ?: 0) + 1
                openCounts[packageName] = count
                OpenCountProvider.openCounts.value = openCounts.toMap()
                if (count > maxOpens) {
                    triggerBlock(blockedPackage = packageName)
                    return
                }
            }
        }

        appLimitsMs[packageName]?.let { limitMs ->
            if (isNewApp && tracker.getCurrentUsage(packageName) >= limitMs) {
                triggerBlock(blockedPackage = packageName)
                return
            }
        }

        if (packageName == PackageConstants.PACKAGE_INSTALLER_GOOGLE || packageName == PackageConstants.PACKAGE_INSTALLER_AOSP) {
            val cfg = protectionConfig.get()
            val eventText = event.text.joinToString(" ").lowercase()
            if (eventText.contains("uninstall") || eventText.contains("desinstalar")) {
                if (cfg.blockUninstallTheDoor && eventText.contains("the door")) {
                    triggerProtectionBlock(packageName)
                    return
                }
                if (cfg.blockUninstallFirefox && eventText.contains("firefox")) {
                    triggerProtectionBlock(packageName)
                    return
                }
                if (cfg.blockUninstallRethink && eventText.contains("rethink")) {
                    triggerProtectionBlock(packageName)
                    return
                }
            }
        }

        if (packageName == PackageConstants.FIREFOX) {
            val cfg = protectionConfig.get()
            val eventText = event.text.joinToString(" ").lowercase()
            if (cfg.blockFirefoxSettings && (eventText.contains("extensions") || eventText.contains(
                    "settings"
                ) || eventText.contains("extensões") || eventText.contains("configurações"))
            ) {
                triggerProtectionBlock(PackageConstants.FIREFOX)
                return
            }
            if (cfg.blockFirefoxUblockOrigin && eventText.contains("ublock origin")) {
                triggerProtectionBlock(PackageConstants.FIREFOX)
                return
            }
            if (cfg.blockFirefoxBlockNSFW && eventText.contains("blocknsfw")) {
                triggerProtectionBlock(PackageConstants.FIREFOX)
                return
            }
        }

        // "Pause & Choose": the LAST evaluation, reached only when every
        // violation check above let this event through. A designated app's pause
        // is independent of the blocking system — and it never starts for a
        // violation event, because those already returned here.
        maybeStartPauseProtocol(packageName, event.eventType)
    }

    /**
     * Starts the "Pause & Choose" protocol when a DESIGNATED app comes to the
     * foreground, independently of the blocking system.
     *
     * This never blocks anything and never suppresses an existing block: the
     * caller reaches this point only after every violation check has declined
     * this event. A violation event can therefore never start a protocol, and a
     * protocol outcome can never release a restriction.
     *
     * Every failure path lands the user through the ordinary redirect/HOME
     * behavior ([performProtocolFallback]) instead of leaving them inside the app.
     */
    private fun maybeStartPauseProtocol(packageName: String, eventType: Int) {
        if (packageName == this.packageName) return
        if (eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val settings = cachedRecoverySettings
        if (settings.pauseApps.isEmpty()) return
        val pause = settings.pauseApps[packageName] ?: return
        if (UrgeSessionCoordinator.isSessionActive) return
        if (UrgeSessionCoordinator.pendingLaunch.value != null) return
        // The target stays quiet for as long as ITS OWN configured pause after
        // the user actually sat through a session: re-entering before that is
        // not paused again, re-entering after it is.
        val cooldownMs = pause.entrySeconds.toLong() * 1_000L
        if (!launchPolicy.canAutoLaunch(packageName, cooldownMs)) return

        startPauseActivity(packageName, pause.entrySeconds, "entry")
    }

    /**
     * Starts the pause activity for [packageName] with [totalSeconds] of
     * session. Shared by the entry path and the in-app re-pause path (which
     * bypasses the launch policy's cooldown: its own minimum window is shorter
     * than the entry cooldown, and it only fires while the app is in use).
     */
    private fun startPauseActivity(packageName: String, totalSeconds: Int, reason: String) {
        val launchId = UrgeSessionCoordinator.beginLaunch(packageName) ?: return
        launchPolicy.onLaunchRequested(packageName)
        reAskDue.remove(packageName)

        val intent = Intent(this, UrgeProtocolActivity::class.java).apply {
            putExtra(UrgeProtocolActivity.EXTRA_LAUNCH_ID, launchId)
            putExtra(UrgeProtocolActivity.EXTRA_TARGET_PACKAGE, packageName)
            putExtra(UrgeProtocolActivity.EXTRA_TOTAL_SECONDS, totalSeconds)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        try {
            startActivity(intent)
            Log.d("DoorBug", "Pause&Choose launch pkg=$packageName id=$launchId reason=$reason")
        } catch (e: Exception) {
            Log.w(
                "DoorBug",
                "Pause&Choose start failed pkg=$packageName id=$launchId ${e::class.java.simpleName}"
            )
            launchPolicy.onLaunchFailed(packageName)
            UrgeSessionCoordinator.failLaunch(launchId)
            performProtocolFallback()
            return
        }

        handler.postDelayed({ onUrgeAckDeadline(launchId, packageName) }, URGE_ACK_TIMEOUT_MS)
    }

    /**
     * Fires an in-app re-pause when its continuous-use window has elapsed AND
     * the app is still in the foreground. Evaluated by the existing 5 s polling
     * loop, so a re-pause never interrupts the moment the user leaves the app.
     */
    private fun checkReAskPauses() {
        if (reAskDue.isEmpty()) return
        val now = SystemClock.elapsedRealtime()
        val foreground = lastActiveApp
        // Snapshot: startPauseActivity clears the entry it fires, and a cleared
        // entry must not arm a second timer.
        for ((pkg, due) in reAskDue.entries.toList()) {
            if (now < due) continue
            if (foreground != pkg) {
                // The user left the app before the window elapsed: nothing to
                // serve anymore.
                Log.d("DoorBug", "Pause&Choose re-ask dropped pkg=$pkg (not foreground)")
                reAskDue.remove(pkg)
                continue
            }
            if (UrgeSessionCoordinator.isSessionActive ||
                UrgeSessionCoordinator.pendingLaunch.value != null
            ) {
                continue
            }
            if (launchPolicy.isGraceOpen(pkg)) {
                // The user just sat through a pause and continued into the app:
                // the re-pause waits for the grace to expire instead of firing
                // right away. The entry stays, so it still fires if the app is
                // in use once the grace ends.
                Log.d("DoorBug", "Pause&Choose re-ask deferred pkg=$pkg (grace open)")
                continue
            }
            val pause = cachedRecoverySettings.pauseApps[pkg]
            if (pause == null) {
                reAskDue.remove(pkg)
                continue
            }
            Log.d("DoorBug", "Pause&Choose re-ask due pkg=$pkg seconds=${pause.reAskSeconds}")
            startPauseActivity(pkg, pause.reAskSeconds, "re-ask")
        }
    }

    /**
     * The launch either became visible or it never did. Runs on the main
     * handler, [URGE_ACK_TIMEOUT_MS] after [startActivity].
     *
     * Only the failure case is decided here. The cooldown is NOT started on
     * acknowledgement: it starts when (and only when) the session ends with
     * [UrgeOutcome.Continue], handled by the [sessionEnded] collector — a
     * session the user walked away from must leave the app fully armed.
     */
    private fun onUrgeAckDeadline(launchId: Long, packageName: String) {
        if (UrgeSessionCoordinator.pendingLaunch.value == launchId) {
            // Never acknowledged: cancel it and land the user safely. The policy
            // records a real failure, so a broken launch retries at most once a
            // minute instead of spinning.
            Log.w("DoorBug", "Pause&Choose ack timeout pkg=$packageName id=$launchId")
            launchPolicy.onLaunchFailed(packageName)
            UrgeSessionCoordinator.failLaunch(launchId)
            performProtocolFallback()
        }
    }

    /**
     * Landing used when the protocol never appeared: the ordinary block-style
     * redirect (BACK + redirect/HOME) WITHOUT the rapid-block bookkeeping that
     * [triggerBlock] does — that counter tracks enforcement failures and must
     * never be advanced by an intervention fallback.
     */
    private fun performProtocolFallback() {
        Log.d("DoorBug", "Pause&Choose fallback -> redirect landing")
        triggerBlock(recordRapidBlock = false)
    }

    private var lastSideButtonLockAt = 0L

    private fun lockScreenViaAdmin() {
        val now = android.os.SystemClock.uptimeMillis()
        if (now - lastSideButtonLockAt < 3000L) {
            Log.d("DoorBug", "SideBtn lock skipped by debounce")
            return
        }
        lastSideButtonLockAt = now
        try {
            val dpm = getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
            val admin = ComponentName(this, TheDoorAdminReceiver::class.java)
            val active = dpm.isAdminActive(admin)
            Log.d("DoorBug", "SideBtn adminActive=$active")
            if (active) {
                dpm.lockNow()
                Log.d("DoorBug", "SideBtn lockNow() called")
            }
        } catch (e: Exception) {
            Log.d("DoorBug", "SideBtn lock failed: ${e::class.java.simpleName} ${e.message}")
        }
    }

    private fun trackAppUsage(packageName: String) {
        tracker.onAppOpened(packageName)
        lastActiveApp = packageName
        if (appLimitsMs.containsKey(packageName)) {
            handler.removeCallbacks(limitCheckRunnable)
            handler.post(limitCheckRunnable)
        }
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            NOTIFICATION_CHANNEL_ID, NOTIFICATION_CHANNEL_NAME, NotificationManager.IMPORTANCE_HIGH
        )
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(channel)
    }

    private fun showLimitWarning(app: String, thresholdMs: Int) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                return
            }
        }

        val minutes = thresholdMs / 60_000
        val appName = getAppName(app)

        val message = when (minutes) {
            1 -> getString(R.string.limit_warning_1min, appName)
            5 -> getString(R.string.limit_warning_5min, appName)
            else -> getString(R.string.limit_warning_15min, appName)
        }

        val notification = NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(R.drawable.the_door_notification)
            .setContentTitle(getString(R.string.limit_warning_title, appName))
            .setContentText(message).setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true).build()

        NotificationManagerCompat.from(this)
            .notify(NOTIFICATION_ID_BASE + app.hashCode(), notification)
    }

    private fun getAppName(packageName: String): String {
        return appNameCache.getOrPut(packageName) {
            try {
                val appInfo = packageManager.getApplicationInfo(packageName, 0)
                packageManager.getApplicationLabel(appInfo).toString()
            } catch (_: Exception) {
                packageName
            }
        }
    }

    private fun currentDateString(): String {
        val cal = Calendar.getInstance()
        return String.format(
            Locale.getDefault(),
            "%04d-%02d-%02d",
            cal.get(Calendar.YEAR),
            cal.get(Calendar.MONTH) + 1,
            cal.get(Calendar.DAY_OF_MONTH)
        )
    }

    override fun onInterrupt() {
        // onInterrupt only asks to stop current feedback; the enforcement loops must
        // survive it (they were previously killed here and never rescheduled).
        handler.removeCallbacks(gradualReductionCheck)
        handler.removeCallbacks(limitCheckRunnable)
        handler.postDelayed(gradualReductionCheck, 6 * 60 * 60 * 1000L)
        handler.postDelayed(limitCheckRunnable, 5_000L)
        overlayManager.hide()
        stopOverlayPoll()
    }

    override fun onKeyEvent(event: KeyEvent?): Boolean {
        if (event != null && overlayManager.shouldConsumeKeys()) {
            return when (event.keyCode) {
                KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE ->
                    super.onKeyEvent(event)

                else -> true
            }
        }
        return super.onKeyEvent(event)
    }
}
