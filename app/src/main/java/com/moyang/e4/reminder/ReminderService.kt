package com.moyang.e4.reminder

import android.app.AlarmManager
import android.app.KeyguardManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.moyang.e4.MainActivity
import com.moyang.e4.R
import com.moyang.e4.appContainer
import com.moyang.e4.data.AppSettings
import com.moyang.e4.data.QuizQuestion
import com.moyang.e4.data.QuizRecordResult
import com.moyang.e4.data.ReminderQuestionAvailability
import com.moyang.e4.data.ReviewBookType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlin.math.max

private const val REVIEW_ONLY_LOOP_DELAY_MS = 30_000L
private const val TICKER_FAILURE_RETRY_MS = 30_000L
private const val REMINDER_RECOVERY_REQUEST_CODE = 4107
private const val REMINDER_RECOVERY_DELAY_MS = 1_500L

private data class OverlayReviewSession(
    val type: ReviewBookType,
    val allowedWordIds: Set<Long>,
    val remainingCount: Int,
)

class ReminderService : Service() {
    companion object {
        internal val isRunning = MutableStateFlow(false)
        internal val manualSessionActive = MutableStateFlow(false)
        @Volatile
        private var persistentRecoveryEnabled = false
        @Volatile
        private var recoverySuppressed = false

        fun start(context: Context) {
            persistentRecoveryEnabled = true
            recoverySuppressed = false
            cancelRecovery(context)
            runCatching {
                ContextCompat.startForegroundService(
                    context,
                    Intent(context, ReminderService::class.java).apply {
                        putExtra(ReminderIntentContract.EXTRA_ENABLE_PERSISTENT_RECOVERY, true)
                    },
                )
            }.onFailure { error ->
                Log.e(REMINDER_LOG_TAG, "Failed to start reminder service", error)
            }
        }

        fun stop(context: Context) {
            persistentRecoveryEnabled = false
            recoverySuppressed = true
            cancelRecovery(context)
            context.stopService(Intent(context, ReminderService::class.java))
        }

        private fun recoveryPendingIntent(
            context: Context,
            flags: Int,
        ): PendingIntent {
            return PendingIntent.getBroadcast(
                context,
                REMINDER_RECOVERY_REQUEST_CODE,
                Intent(context, ReminderRecoverReceiver::class.java).apply {
                    action = ReminderIntentContract.ACTION_RECOVER_REMINDER_SERVICE
                },
                flags or PendingIntent.FLAG_IMMUTABLE,
            )
        }

        fun scheduleRecovery(
            context: Context,
            reason: String,
        ) {
            val appContext = context.applicationContext
            val alarmManager = appContext.getSystemService(AlarmManager::class.java) ?: return
            val pendingIntent = recoveryPendingIntent(
                context = appContext,
                flags = PendingIntent.FLAG_UPDATE_CURRENT,
            )
            Log.i(
                REMINDER_LOG_TAG,
                "Scheduling reminder recovery: reason=$reason, delayMs=$REMINDER_RECOVERY_DELAY_MS",
            )
            runCatching {
                alarmManager.setAndAllowWhileIdle(
                    AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    SystemClock.elapsedRealtime() + REMINDER_RECOVERY_DELAY_MS,
                    pendingIntent,
                )
            }.onFailure { error ->
                Log.e(REMINDER_LOG_TAG, "Failed to schedule reminder recovery", error)
            }
        }

        fun cancelRecovery(context: Context) {
            val appContext = context.applicationContext
            val alarmManager = appContext.getSystemService(AlarmManager::class.java) ?: return
            runCatching {
                val pendingIntent = recoveryPendingIntent(
                    context = appContext,
                    flags = PendingIntent.FLAG_NO_CREATE,
                )
                pendingIntent?.let {
                    alarmManager.cancel(it)
                    it.cancel()
                }
            }
        }
    }

    private val serviceBinder = Binder()
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val notificationManager by lazy { getSystemService(NotificationManager::class.java) }

    private lateinit var overlayWindow: OverlayQuizWindow
    private lateinit var keepAliveWindow: KeepAliveAnchorWindow
    private var screenReceiver: BroadcastReceiver? = null
    private var pendingUnlockedReminder = false
    private var tickerStarted = false
    private var reviewLaunchPending = false
    private var activeReviewSession: OverlayReviewSession? = null
    private var lastNotificationDebugSignature: String? = null
    private var lastTickerDebugSignature: String? = null

    override fun onBind(intent: Intent?): IBinder = serviceBinder

    override fun onCreate() {
        super.onCreate()
        Log.i(REMINDER_LOG_TAG, "ReminderService onCreate")
        persistentRecoveryEnabled = resolvePersistentRecoveryEnabled()
        recoverySuppressed = false
        cancelRecovery(this)
        startForeground(REMINDER_NOTIFICATION_ID, buildNotification(ReminderNotificationState.initial()))
        isRunning.value = true
        serviceScope.launch {
            runCatching { refreshNotification() }
                .onFailure { error ->
                    if (error is CancellationException) throw error
                    Log.e(REMINDER_LOG_TAG, "Failed to refresh reminder notification on create", error)
                }
        }

        overlayWindow = OverlayQuizWindow(
            context = this,
            onAnswer = { question, selectedIndex ->
                serviceScope.launch {
                    val repository = appContainer().learningRepository
                    val correct = repository.answerQuestion(question, selectedIndex)
                    val remaining = finishQuestionSession(question)
                    if (correct) {
                        overlayWindow.showFeedback(
                            question = question,
                            title = "答对了，正确释义是",
                            isError = false,
                            continueLabel = if (remaining <= 0) "完成" else "下一题",
                            onContinue = {
                                serviceScope.launch {
                                    continueQuizAfterFeedback(question)
                                }
                            },
                        )
                    } else {
                        overlayWindow.showFeedback(
                            question = question,
                            title = "记错了，正确意思是",
                            isError = true,
                            continueLabel = if (remaining <= 0) "完成" else "下一题",
                            onContinue = {
                                serviceScope.launch {
                                    continueQuizAfterFeedback(question)
                                }
                            },
                        )
                    }
                }
            },
            onSelfAssessment = { question, result ->
                serviceScope.launch {
                    val selectedAnswer = when (result) {
                        QuizRecordResult.FUZZY -> "易混"
                        QuizRecordResult.WRONG -> "完全不会"
                        else -> null
                    }
                    appContainer().learningRepository.recordQuizResult(question, result, selectedAnswer)
                    val remaining = finishQuestionSession(question)
                    overlayWindow.showFeedback(
                        question = question,
                        title = if (result == QuizRecordResult.FUZZY) "有点易混，先再看一眼" else "完全不会也没关系，正确意思在这里",
                        isError = result == QuizRecordResult.WRONG,
                        continueLabel = if (remaining <= 0) "完成" else "下一题",
                        onContinue = {
                            serviceScope.launch {
                                continueQuizAfterFeedback(question)
                            }
                        },
                    )
                }
            },
            onSnooze = { question ->
                serviceScope.launch {
                    val repository = appContainer().learningRepository
                    repository.snoozeQuestion(question)
                    if (question.reviewBookType != null) {
                        activeReviewSession = null
                        syncManualSessionState()
                    } else {
                        appContainer().settingsRepository.setLastReminderAt(System.currentTimeMillis())
                        appContainer().settingsRepository.clearReminderSession()
                    }
                    overlayWindow.dismiss()
                    refreshNotification()
                    maybeStopServiceIfIdle()
                }
            },
            onDismiss = {
                appContainer().promptCoordinator.releaseOverlay()
                syncManualSessionState()
            },
        )
        keepAliveWindow = KeepAliveAnchorWindow(this)
        if (persistentRecoveryEnabled && canDrawOverlaysCompat()) {
            syncKeepAliveAnchor()
        }
        registerScreenReceiver()
        if (!tickerStarted) {
            tickerStarted = true
            serviceScope.launch {
                tickerLoop()
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val overlayGranted = canDrawOverlaysCompat()
        val notificationGranted = hasNotificationPermissionCompat()
        val foregroundServiceAllowed = canUseSpecialUseForegroundServiceCompat()
        persistentRecoveryEnabled = resolvePersistentRecoveryEnabled(intent)
        cancelRecovery(this)
        Log.i(
            REMINDER_LOG_TAG,
            "ReminderService onStartCommand: action=${intent?.action}, overlay=$overlayGranted, notification=$notificationGranted, fgsAllowed=$foregroundServiceAllowed, persistentRecovery=$persistentRecoveryEnabled, recoverySuppressed=$recoverySuppressed",
        )
        if (!overlayGranted || !notificationGranted) {
            Log.w(REMINDER_LOG_TAG, "ReminderService stopping because required permissions are missing")
            requestStopSelf("required_permissions_missing")
            return START_NOT_STICKY
        }
        syncKeepAliveAnchor()
        if (intent?.action == ReminderIntentContract.ACTION_START_REVIEW_SESSION) {
            reviewLaunchPending = true
            syncManualSessionState()
        }
        serviceScope.launch {
            runCatching { refreshNotification() }
                .onFailure { error ->
                    if (error is CancellationException) throw error
                    Log.e(REMINDER_LOG_TAG, "Failed to refresh reminder notification on start", error)
                }
        }
        if (intent?.action == ReminderIntentContract.ACTION_START_REVIEW_SESSION) {
            serviceScope.launch {
                startRequestedReviewSession(intent)
            }
        }
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        val shouldRecover = shouldScheduleRecovery()
        Log.i(REMINDER_LOG_TAG, "ReminderService onTaskRemoved: shouldRecover=$shouldRecover, persistentRecovery=$persistentRecoveryEnabled, recoverySuppressed=$recoverySuppressed")
        if (shouldRecover) {
            scheduleRecovery(this, "task_removed")
        }
    }

    override fun onDestroy() {
        val shouldRecover = shouldScheduleRecovery()
        Log.i(REMINDER_LOG_TAG, "ReminderService onDestroy: shouldRecover=$shouldRecover, persistentRecovery=$persistentRecoveryEnabled, recoverySuppressed=$recoverySuppressed")
        if (shouldRecover) {
            scheduleRecovery(this, "destroy")
        }
        keepAliveWindow.dismiss()
        overlayWindow.dismiss()
        screenReceiver?.let { receiver ->
            runCatching { unregisterReceiver(receiver) }
        }
        serviceScope.cancel()
        isRunning.value = false
        manualSessionActive.value = false
        super.onDestroy()
    }

    private fun shouldScheduleRecovery(): Boolean {
        if (!persistentRecoveryEnabled) {
            return false
        }
        if (recoverySuppressed) {
            return false
        }
        if (!canDrawOverlaysCompat() || !hasNotificationPermissionCompat()) {
            return false
        }
        return true
    }

    private fun requestStopSelf(reason: String) {
        recoverySuppressed = true
        Log.i(REMINDER_LOG_TAG, "ReminderService stopSelf requested: reason=$reason")
        stopSelf()
    }

    private fun resolvePersistentRecoveryEnabled(intent: Intent? = null): Boolean {
        val settingsEnabled = runCatching {
            appContainer().settingsRepository.peekReminderEnabled()
        }.getOrDefault(persistentRecoveryEnabled)
        val requestedEnabled = intent?.getBooleanExtra(ReminderIntentContract.EXTRA_ENABLE_PERSISTENT_RECOVERY, false) == true
        return persistentRecoveryEnabled || settingsEnabled || requestedEnabled
    }

    private suspend fun tickerLoop() {
        Log.i(REMINDER_LOG_TAG, "Reminder ticker loop started")
        while (true) {
            try {
                val settings = appContainer().settingsRepository.snapshot()
                val hasManualSession = activeReviewSession != null || reviewLaunchPending || appContainer().promptCoordinator.hasActiveQuestion()
                if (!settings.reminderEnabled && !hasManualSession) {
                    requestStopSelf("reminder_disabled_and_idle")
                    return
                }
                if (!settings.reminderEnabled) {
                    refreshNotification(settings)
                    delay(REVIEW_ONLY_LOOP_DELAY_MS)
                    continue
                }

                val questionAvailability = appContainer().learningRepository.getReminderQuestionAvailability(
                    roundKey = settings.activeRoundKey,
                )
                if (!questionAvailability.hasWords) {
                    pendingUnlockedReminder = false
                    appContainer().settingsRepository.clearReminderSession()
                    refreshNotification(settings, questionAvailability)
                    delay(
                        ReminderTimingPolicy.computeLoopDelayMs(
                            settings = settings,
                            now = System.currentTimeMillis(),
                            questionAvailability = questionAvailability,
                            pendingUnlockedReminder = pendingUnlockedReminder,
                        )
                    )
                    continue
                }

                val hasActiveQuestion = appContainer().promptCoordinator.hasActiveQuestion()
                if (hasActiveQuestion) {
                    pendingUnlockedReminder = false
                }

                val sessionActive = settings.sessionRemainingCount > 0
                val due = isReminderDue(settings)
                val loopDelayMs = ReminderTimingPolicy.computeLoopDelayMs(
                    settings = settings,
                    now = System.currentTimeMillis(),
                    questionAvailability = questionAvailability,
                    pendingUnlockedReminder = pendingUnlockedReminder,
                )
                logTickerState(
                    settings = settings,
                    questionAvailability = questionAvailability,
                    sessionActive = sessionActive,
                    due = due,
                    hasActiveQuestion = hasActiveQuestion,
                    nextDelayMs = loopDelayMs,
                )
                if ((sessionActive || due) && questionAvailability.availableNow && !hasActiveQuestion) {
                    if (canPresentNow()) {
                        Log.i(
                            REMINDER_LOG_TAG,
                            "Reminder due and ready to present: sessionActive=$sessionActive, due=$due, nextEligibleAt=${questionAvailability.nextEligibleAt}",
                        )
                        presentNextQuestion(
                            settings = settings,
                            startNewSession = !sessionActive,
                        )
                    } else {
                        Log.i(
                            REMINDER_LOG_TAG,
                            "Reminder due but waiting for unlock: sessionActive=$sessionActive, due=$due, nextEligibleAt=${questionAvailability.nextEligibleAt}",
                        )
                        pendingUnlockedReminder = true
                    }
                } else if (!questionAvailability.availableNow) {
                    pendingUnlockedReminder = false
                }

                refreshNotification(settings, questionAvailability)
                delay(loopDelayMs)
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                Log.e(REMINDER_LOG_TAG, "Reminder ticker loop failed, retrying", error)
                delay(TICKER_FAILURE_RETRY_MS)
            }
        }
    }

    private suspend fun presentNextQuestion(
        settings: AppSettings? = null,
        startNewSession: Boolean? = null,
    ) {
        val snapshot = settings ?: appContainer().settingsRepository.snapshot()
        val shouldStartNewSession = startNewSession ?: (snapshot.sessionRemainingCount <= 0)
        if (appContainer().promptCoordinator.hasActiveQuestion()) return
        val question = appContainer().learningRepository.buildNextQuestion(snapshot.activeRoundKey) ?: run {
            pendingUnlockedReminder = false
            refreshNotification(snapshot)
            return
        }
        pendingUnlockedReminder = false

        if (!canDrawOverlaysCompat()) {
            Log.w(REMINDER_LOG_TAG, "Reminder is due but overlay permission is missing")
            refreshNotification(snapshot)
            return
        }
        val shown = showOverlayQuestion(
            question = question,
            reminderIntervalMinutes = snapshot.reminderIntervalMinutes.coerceAtLeast(1),
        )

        if (shown) {
            if (shouldStartNewSession) {
                appContainer().settingsRepository.beginReminderSession(
                    questionCount = snapshot.questionsPerSession,
                )
            }
            pendingUnlockedReminder = false
        }
        refreshNotification()
    }

    private suspend fun presentFollowUpQuestion(previousQuestion: QuizQuestion) {
        delay(650)
        val settings = appContainer().settingsRepository.snapshot()
        val nextQuestion = nextQuestionFor(previousQuestion) ?: run {
            clearSessionAfterExhausted(previousQuestion)
            overlayWindow.dismiss()
            refreshNotification()
            maybeStopServiceIfIdle()
            return
        }

        if (!showOverlayQuestion(nextQuestion, settings.reminderIntervalMinutes.coerceAtLeast(1))) {
            overlayWindow.dismiss()
            maybeStopServiceIfIdle()
        }
        refreshNotification()
    }

    private suspend fun continueQuizAfterFeedback(question: QuizQuestion) {
        delay(80)
        val remaining = if (question.reviewBookType != null) {
            activeReviewSession?.remainingCount ?: 0
        } else {
            appContainer().settingsRepository.snapshot().sessionRemainingCount
        }
        if (remaining <= 0) {
            overlayWindow.dismiss()
            refreshNotification()
            maybeStopServiceIfIdle()
            return
        }
        presentFollowUpQuestion(question)
    }

    private suspend fun startRequestedReviewSession(intent: Intent) {
        val type = intent.getStringExtra(ReminderIntentContract.EXTRA_REVIEW_TYPE)
            ?.let { runCatching { enumValueOf<ReviewBookType>(it) }.getOrNull() }
        val roundKey = intent.getStringExtra(ReminderIntentContract.EXTRA_REVIEW_ROUND_KEY)
        val questionCount = intent.getIntExtra(ReminderIntentContract.EXTRA_REVIEW_QUESTION_COUNT, 0).coerceAtLeast(1)
        val allowedWordIds = intent.getLongArrayExtra(ReminderIntentContract.EXTRA_REVIEW_WORD_IDS)
            ?.toSet()
            ?.filter { it > 0L }
            ?.toSet()
            .orEmpty()

        if (type == null || roundKey.isNullOrBlank() || allowedWordIds.isEmpty()) {
            reviewLaunchPending = false
            syncManualSessionState()
            maybeStopServiceIfIdle()
            return
        }

        appContainer().settingsRepository.clearReminderSession()
        activeReviewSession = OverlayReviewSession(
            type = type,
            allowedWordIds = allowedWordIds,
            remainingCount = minOf(questionCount, allowedWordIds.size).coerceAtLeast(1),
        )
        val firstQuestion = appContainer().learningRepository.buildNextQuestion(
            roundKey = roundKey,
            allowedWordIds = allowedWordIds,
            reviewBookType = type,
            includeHistoricalReview = false,
        )
        reviewLaunchPending = false
        syncManualSessionState()
        if (firstQuestion == null) {
            activeReviewSession = null
            syncManualSessionState()
            refreshNotification()
            maybeStopServiceIfIdle()
            return
        }

        if (!showOverlayQuestion(firstQuestion, appContainer().settingsRepository.snapshot().reminderIntervalMinutes.coerceAtLeast(1))) {
            activeReviewSession = null
            syncManualSessionState()
            refreshNotification()
            maybeStopServiceIfIdle()
            return
        }

        refreshNotification()
    }

    private suspend fun finishQuestionSession(question: QuizQuestion): Int {
        if (question.reviewBookType == null) {
            return appContainer().settingsRepository.finishAnsweredQuestion()
        }

        val session = activeReviewSession?.takeIf { it.type == question.reviewBookType } ?: return 0
        val remaining = (session.remainingCount - 1).coerceAtLeast(0)
        activeReviewSession = if (remaining > 0) session.copy(remainingCount = remaining) else null
        syncManualSessionState()
        return remaining
    }

    private suspend fun nextQuestionFor(question: QuizQuestion): QuizQuestion? {
        val reviewSession = activeReviewSession
        return if (question.reviewBookType != null) {
            if (reviewSession == null) return null
            appContainer().learningRepository.buildNextQuestion(
                roundKey = question.roundKey,
                excludeWordId = question.wordId,
                allowedWordIds = reviewSession.allowedWordIds,
                reviewBookType = reviewSession.type,
                includeHistoricalReview = false,
            )
        } else {
            appContainer().learningRepository.buildNextQuestion(
                roundKey = question.roundKey,
                excludeWordId = question.wordId,
            )
        }
    }

    private suspend fun clearSessionAfterExhausted(question: QuizQuestion) {
        if (question.reviewBookType != null) {
            activeReviewSession = null
            syncManualSessionState()
        } else {
            appContainer().settingsRepository.clearReminderSession()
        }
    }

    private fun showOverlayQuestion(
        question: QuizQuestion,
        reminderIntervalMinutes: Int,
    ): Boolean {
        val promptCoordinator = appContainer().promptCoordinator
        val alreadyActive = promptCoordinator.hasActiveQuestion()
        if (!alreadyActive && !promptCoordinator.tryAcquireOverlay()) {
            return false
        }
        val shown = overlayWindow.show(question, reminderIntervalMinutes)
        if (!shown) {
            promptCoordinator.releaseOverlay()
        }
        return shown
    }

    private suspend fun maybeStopServiceIfIdle() {
        val settings = appContainer().settingsRepository.snapshot()
        if (!settings.reminderEnabled &&
            activeReviewSession == null &&
            !reviewLaunchPending &&
            !appContainer().promptCoordinator.hasActiveQuestion()
        ) {
            requestStopSelf("idle_without_enabled_reminder")
        }
    }

    private fun syncKeepAliveAnchor() {
        if (shouldUseKeepAliveAnchor()) {
            keepAliveWindow.show()
        } else {
            keepAliveWindow.dismiss()
        }
    }

    private fun shouldUseKeepAliveAnchor(): Boolean {
        return persistentRecoveryEnabled
    }

    private fun syncManualSessionState() {
        manualSessionActive.value = reviewLaunchPending ||
            activeReviewSession != null ||
            appContainer().promptCoordinator.hasActiveQuestion()
    }

    private fun canPresentNow(): Boolean {
        val powerManager = getSystemService(PowerManager::class.java)
        val keyguardManager = getSystemService(KeyguardManager::class.java)
        return powerManager?.isInteractive == true && keyguardManager?.isKeyguardLocked == false
    }

    private fun registerScreenReceiver() {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                when (intent?.action) {
                    Intent.ACTION_SCREEN_OFF -> Unit
                    Intent.ACTION_USER_PRESENT,
                    Intent.ACTION_SCREEN_ON -> {
                        serviceScope.launch {
                            if (pendingUnlockedReminder && canPresentNow()) {
                                val settings = appContainer().settingsRepository.snapshot()
                                presentNextQuestion(
                                    settings = settings,
                                    startNewSession = settings.sessionRemainingCount <= 0,
                                )
                            }
                        }
                    }
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        screenReceiver = receiver
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(receiver, filter)
        }
    }

    private suspend fun refreshNotification(
        settings: AppSettings? = null,
        questionAvailability: ReminderQuestionAvailability? = null,
    ) {
        val snapshot = settings ?: appContainer().settingsRepository.snapshot()
        val reminderQuestionAvailability = questionAvailability ?: appContainer().learningRepository.getReminderQuestionAvailability(
            roundKey = snapshot.activeRoundKey,
        )
        val state = createNotificationState(
            settings = snapshot,
            now = System.currentTimeMillis(),
            questionAvailability = reminderQuestionAvailability,
        )
        logNotificationState(
            state = state,
            settings = snapshot,
            questionAvailability = reminderQuestionAvailability,
        )
        notificationManager?.notify(
            REMINDER_NOTIFICATION_ID,
            buildNotification(state)
        )
    }

    private fun createNotificationState(
        settings: AppSettings,
        now: Long,
        questionAvailability: ReminderQuestionAvailability,
    ): ReminderNotificationState {
        activeReviewSession?.let { reviewSession ->
            return ReminderNotificationState(
                contentText = "专项复习还剩 ${reviewSession.remainingCount} 题",
                nextReminderAt = now,
                useCountdown = false,
                debugKind = "REVIEW_SESSION",
            )
        }
        val decision = ReminderTimingPolicy.createNotificationDecision(
            settings = settings,
            now = now,
            questionAvailability = questionAvailability,
            pendingUnlockedReminder = pendingUnlockedReminder,
        )
        val remainingMs = max(0L, decision.nextReminderAt - now)
        val contentText = when (decision.kind) {
            ReminderNotificationKind.EMPTY_DECK -> getString(R.string.reminder_notification_empty_deck)
            ReminderNotificationKind.SESSION_ACTIVE -> "这一轮还剩 ${settings.sessionRemainingCount} 题"
            ReminderNotificationKind.SESSION_WAITING_QUESTION -> getString(
                R.string.reminder_notification_session_waiting,
                settings.sessionRemainingCount,
                formatRemaining(remainingMs),
            )
            ReminderNotificationKind.WAITING_UNLOCK -> getString(R.string.reminder_notification_waiting_unlock)
            ReminderNotificationKind.DUE_NOW -> getString(R.string.reminder_notification_due_now)
            ReminderNotificationKind.COOLING_DOWN -> getString(
                R.string.reminder_notification_cooling_text,
                formatRemaining(remainingMs),
            )
            ReminderNotificationKind.LONG_COOLING_DOWN -> getString(
                R.string.reminder_notification_long_cooling_text,
                formatRemaining(remainingMs),
            )
            ReminderNotificationKind.COUNTDOWN -> getString(
                R.string.reminder_notification_countdown_text,
                formatRemaining(remainingMs),
            )
        }
        return ReminderNotificationState(
            contentText = contentText,
            nextReminderAt = decision.nextReminderAt,
            useCountdown = decision.useCountdown,
            debugKind = decision.kind.name,
        )
    }

    private fun logNotificationState(
        state: ReminderNotificationState,
        settings: AppSettings,
        questionAvailability: ReminderQuestionAvailability,
    ) {
        val signature = buildString {
            append(state.debugKind)
            append('|')
            append(state.contentText)
            append('|')
            append(settings.reminderEnabled)
            append('|')
            append(settings.sessionRemainingCount)
            append('|')
            append(questionAvailability.hasWords)
            append('|')
            append(questionAvailability.availableNow)
            append('|')
            append(questionAvailability.nextEligibleAt)
            append('|')
            append(pendingUnlockedReminder)
        }
        if (signature == lastNotificationDebugSignature) return
        lastNotificationDebugSignature = signature
        Log.i(
            REMINDER_LOG_TAG,
            "Notification state: kind=${state.debugKind}, text=${state.contentText}, enabled=${settings.reminderEnabled}, sessionRemaining=${settings.sessionRemainingCount}, pendingUnlock=$pendingUnlockedReminder, hasWords=${questionAvailability.hasWords}, availableNow=${questionAvailability.availableNow}, nextEligibleAt=${questionAvailability.nextEligibleAt}, lastReminderAt=${settings.lastReminderAt}",
        )
    }

    private fun logTickerState(
        settings: AppSettings,
        questionAvailability: ReminderQuestionAvailability,
        sessionActive: Boolean,
        due: Boolean,
        hasActiveQuestion: Boolean,
        nextDelayMs: Long,
    ) {
        val signature = buildString {
            append(settings.reminderEnabled)
            append('|')
            append(sessionActive)
            append('|')
            append(due)
            append('|')
            append(hasActiveQuestion)
            append('|')
            append(pendingUnlockedReminder)
            append('|')
            append(questionAvailability.hasWords)
            append('|')
            append(questionAvailability.availableNow)
            append('|')
            append(questionAvailability.nextEligibleAt)
            append('|')
            append(nextDelayMs)
        }
        if (signature == lastTickerDebugSignature) return
        lastTickerDebugSignature = signature
        Log.i(
            REMINDER_LOG_TAG,
            "Ticker state: enabled=${settings.reminderEnabled}, sessionActive=$sessionActive, due=$due, hasActiveQuestion=$hasActiveQuestion, pendingUnlock=$pendingUnlockedReminder, hasWords=${questionAvailability.hasWords}, availableNow=${questionAvailability.availableNow}, nextEligibleAt=${questionAvailability.nextEligibleAt}, nextDelayMs=$nextDelayMs, intervalMinutes=${settings.reminderIntervalMinutes}, sessionRemaining=${settings.sessionRemainingCount}",
        )
    }

    private fun buildNotification(state: ReminderNotificationState) = NotificationCompat.Builder(this, REMINDER_CHANNEL_ID)
        .setSmallIcon(R.mipmap.ic_launcher)
        .setContentTitle(getString(R.string.reminder_notification_title))
        .setContentText(state.contentText)
        .setSubText(getString(R.string.reminder_notification_subtitle))
        .setOnlyAlertOnce(true)
        .setOngoing(true)
        .setShowWhen(false)
        .setUsesChronometer(false)
        .setStyle(NotificationCompat.BigTextStyle().bigText(state.contentText))
        .setContentIntent(
            PendingIntent.getActivity(
                this,
                0,
                Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        )
        .build()

    private fun isReminderDue(settings: AppSettings, now: Long = System.currentTimeMillis()): Boolean {
        return now - settings.lastReminderAt >= reminderIntervalMs(settings)
    }

    private fun reminderIntervalMs(settings: AppSettings): Long {
        return settings.reminderIntervalMinutes.coerceAtLeast(1) * 60_000L
    }

    private fun formatRemaining(remainingMs: Long): String {
        val totalSeconds = (remainingMs / 1000).coerceAtLeast(0)
        val days = totalSeconds / (24 * 60 * 60)
        val hours = (totalSeconds % (24 * 60 * 60)) / (60 * 60)
        val minutes = (totalSeconds % (60 * 60)) / 60
        val seconds = totalSeconds % 60
        return when {
            days > 0 -> if (hours > 0) "${days}天${hours}小时" else "${days}天"
            hours > 0 -> if (minutes > 0) "${hours}小时${minutes}分" else "${hours}小时"
            else -> "%02d:%02d".format(minutes, seconds)
        }
    }
}

private data class ReminderNotificationState(
    val contentText: String,
    val nextReminderAt: Long,
    val useCountdown: Boolean,
    val debugKind: String,
) {
    companion object {
        fun initial(): ReminderNotificationState {
            return ReminderNotificationState(
                contentText = "提醒服务已开启，正在准备下一轮",
                nextReminderAt = System.currentTimeMillis(),
                useCountdown = false,
                debugKind = "INITIAL",
            )
        }
    }
}

private class KeepAliveAnchorWindow(
    private val context: Context,
) {
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private var anchorView: View? = null

    fun show(): Boolean {
        if (anchorView != null) return true
        val view = View(context).apply {
            alpha = 0.01f
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            setBackgroundColor(Color.BLACK)
        }
        return runCatching {
            windowManager.addView(view, createLayoutParams())
            anchorView = view
            true
        }.getOrElse { error ->
            Log.e(REMINDER_LOG_TAG, "Failed to attach keep-alive anchor overlay", error)
            anchorView = null
            false
        }
    }

    fun dismiss() {
        anchorView?.let { view ->
            runCatching { windowManager.removeViewImmediate(view) }
            anchorView = null
        }
    }

    private fun createLayoutParams(): WindowManager.LayoutParams {
        return WindowManager.LayoutParams(
            1,
            1,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = 0
            setTitle("ReminderKeepAliveAnchor")
        }
    }
}

private class OverlayQuizWindow(
    private val context: Context,
    private val onAnswer: (QuizQuestion, Int) -> Unit,
    private val onSelfAssessment: (QuizQuestion, QuizRecordResult) -> Unit,
    private val onSnooze: (QuizQuestion) -> Unit,
    private val onDismiss: () -> Unit,
) {
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private var contentView: View? = null

    fun show(question: QuizQuestion, reminderIntervalMinutes: Int): Boolean {
        dismiss(notify = false)
        val view = buildRecallView(question, reminderIntervalMinutes.coerceAtLeast(1))
        return runCatching {
            windowManager.addView(view, createLayoutParams())
            contentView = view
            true
        }.getOrElse { error ->
            Log.e(REMINDER_LOG_TAG, "Failed to attach reminder overlay", error)
            contentView = null
            false
        }
    }

    fun showFeedback(
        question: QuizQuestion,
        title: String,
        isError: Boolean,
        continueLabel: String,
        onContinue: () -> Unit,
    ): Boolean {
        dismiss(notify = false)
        val view = buildFeedbackView(question, title, isError, continueLabel, onContinue)
        return runCatching {
            windowManager.addView(view, createLayoutParams())
            contentView = view
            true
        }.getOrElse { error ->
            Log.e(REMINDER_LOG_TAG, "Failed to attach reminder feedback overlay", error)
            contentView = null
            false
        }
    }

    fun showStatus(message: String, isError: Boolean): Boolean {
        dismiss(notify = false)
        val view = buildStatusView(message, isError)
        return runCatching {
            windowManager.addView(view, createLayoutParams())
            contentView = view
            true
        }.getOrElse { error ->
            Log.e(REMINDER_LOG_TAG, "Failed to attach reminder status overlay", error)
            contentView = null
            false
        }
    }

    fun dismiss() {
        dismiss(notify = true)
    }

    private fun dismiss(notify: Boolean) {
        contentView?.let { view ->
            runCatching { windowManager.removeViewImmediate(view) }
            contentView = null
        }
        if (notify) onDismiss()
    }

    private fun buildRecallView(question: QuizQuestion, reminderIntervalMinutes: Int): View {
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(16))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(28).toFloat()
                colors = intArrayOf(Color.parseColor("#FFFDF6"), Color.parseColor("#FFF7EE"))
                setStroke(dp(1), Color.parseColor("#1C4B48"))
            }
            elevation = dp(18).toFloat()
            layoutParams = LinearLayout.LayoutParams(dp(336), LinearLayout.LayoutParams.WRAP_CONTENT)
        }

        container.addView(buildLabel("单词问答", 13f, "#B45A2A", Typeface.BOLD))
        container.addView(buildSpacer(8))
        container.addView(buildLabel("你现在对这个单词更像哪一种？", 15f, "#1C4B48", Typeface.BOLD))
        container.addView(buildSpacer(10))
        container.addView(
            buildLabel(
                question.prompt,
                28f,
                "#102625",
                Typeface.BOLD,
                serif = true,
            )
        )
        container.addView(buildSpacer(16))
        container.addView(buildActionCard("熟悉") {
            showChoices(question, reminderIntervalMinutes)
        })
        container.addView(buildSpacer(10))
        container.addView(buildActionCard("易混") {
            onSelfAssessment(question, QuizRecordResult.FUZZY)
        })
        container.addView(buildSpacer(10))
        container.addView(buildActionCard("完全不会") {
            onSelfAssessment(question, QuizRecordResult.WRONG)
        })
        container.addView(buildSpacer(16))

        val footer = LinearLayout(context).apply {
            gravity = Gravity.END
            addView(buildGhostAction("${reminderIntervalMinutes} 分钟后再问") { onSnooze(question) })
        }
        container.addView(footer)

        return buildOverlayFrame(container)
    }

    private fun showChoices(question: QuizQuestion, reminderIntervalMinutes: Int) {
        dismiss(notify = false)
        val view = buildChoicesView(question, reminderIntervalMinutes)
        runCatching {
            windowManager.addView(view, createLayoutParams())
            contentView = view
        }.onFailure { error ->
            Log.e(REMINDER_LOG_TAG, "Failed to attach reminder choices overlay", error)
            contentView = null
        }
    }

    private fun buildChoicesView(question: QuizQuestion, reminderIntervalMinutes: Int): View {
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(16))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(28).toFloat()
                colors = intArrayOf(Color.parseColor("#FFFDF6"), Color.parseColor("#FFF7EE"))
                setStroke(dp(1), Color.parseColor("#1C4B48"))
            }
            elevation = dp(18).toFloat()
            layoutParams = LinearLayout.LayoutParams(dp(336), LinearLayout.LayoutParams.WRAP_CONTENT)
        }

        container.addView(buildLabel("单词问答", 13f, "#B45A2A", Typeface.BOLD))
        container.addView(buildSpacer(8))
        container.addView(buildLabel("选出正确中文", 15f, "#1C4B48", Typeface.BOLD))
        container.addView(buildSpacer(10))
        container.addView(
            buildLabel(
                question.prompt,
                28f,
                "#102625",
                Typeface.BOLD,
                serif = true,
            )
        )
        container.addView(buildSpacer(16))

        question.options.forEachIndexed { index, option ->
            container.addView(buildChoice(question, index, option))
            container.addView(buildSpacer(10))
        }

        val footer = LinearLayout(context).apply {
            gravity = Gravity.END
            addView(buildGhostAction("${reminderIntervalMinutes} 分钟后再问") { onSnooze(question) })
        }
        container.addView(footer)

        return buildOverlayFrame(container)
    }

    private fun buildFeedbackView(
        question: QuizQuestion,
        title: String,
        isError: Boolean,
        continueLabel: String,
        onContinue: () -> Unit,
    ): View {
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(20), dp(24), dp(20))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(28).toFloat()
                colors = if (isError) {
                    intArrayOf(Color.parseColor("#FFF4EF"), Color.parseColor("#FFF8F4"))
                } else {
                    intArrayOf(Color.parseColor("#F2FAF6"), Color.parseColor("#F8FCF9"))
                }
                setStroke(
                    dp(1),
                    if (isError) Color.parseColor("#C45A32") else Color.parseColor("#2E7D5B")
                )
            }
            elevation = dp(18).toFloat()
            layoutParams = LinearLayout.LayoutParams(dp(320), LinearLayout.LayoutParams.WRAP_CONTENT)
            gravity = Gravity.CENTER_HORIZONTAL
        }

        container.addView(
            buildLabel(
                title,
                18f,
                if (isError) "#B54C25" else "#256A49",
                Typeface.BOLD,
            )
        )
        container.addView(buildSpacer(10))
        container.addView(
            buildLabel(
                question.prompt,
                24f,
                "#102625",
                Typeface.BOLD,
                serif = true,
            )
        )
        container.addView(buildSpacer(10))
        container.addView(
            buildLabel(
                question.meaningText,
                15f,
                "#173B39",
                Typeface.NORMAL,
            )
        )
        if (question.memoryHint.isNotBlank()) {
            container.addView(buildSpacer(10))
            container.addView(
                buildLabel(
                    "联想记忆：${question.memoryHint}",
                    14f,
                    "#6C4A2F",
                    Typeface.NORMAL,
                )
            )
        }
        container.addView(buildSpacer(16))
        container.addView(buildActionCard(continueLabel, onContinue))

        return buildOverlayFrame(container)
    }

    private fun buildOverlayFrame(content: View): View {
        val card = ScrollView(context).apply {
            setBackgroundColor(Color.TRANSPARENT)
            isFillViewport = true
            addView(content)
        }

        return FrameLayout(context).apply {
            setBackgroundColor(Color.parseColor("#60102625"))
            isClickable = true
            addView(
                card,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.CENTER,
                )
            )
        }
    }

    private fun buildStatusView(message: String, isError: Boolean): View {
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(20), dp(24), dp(20))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(28).toFloat()
                colors = if (isError) {
                    intArrayOf(Color.parseColor("#FFF4EF"), Color.parseColor("#FFF8F4"))
                } else {
                    intArrayOf(Color.parseColor("#F2FAF6"), Color.parseColor("#F8FCF9"))
                }
                setStroke(
                    dp(1),
                    if (isError) Color.parseColor("#C45A32") else Color.parseColor("#2E7D5B")
                )
            }
            elevation = dp(18).toFloat()
            layoutParams = LinearLayout.LayoutParams(dp(300), LinearLayout.LayoutParams.WRAP_CONTENT)
            gravity = Gravity.CENTER_HORIZONTAL
        }

        container.addView(
            buildLabel(
                if (isError) "答错了" else "回答正确",
                18f,
                if (isError) "#B54C25" else "#256A49",
                Typeface.BOLD,
            )
        )
        container.addView(buildSpacer(10))
        container.addView(
            buildLabel(
                message,
                15f,
                "#173B39",
                Typeface.NORMAL,
            )
        )

        return FrameLayout(context).apply {
            setBackgroundColor(Color.parseColor("#60102625"))
            isClickable = true
            addView(
                container,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.CENTER,
                )
            )
        }
    }

    private fun buildChoice(question: QuizQuestion, index: Int, option: String): View {
        return TextView(context).apply {
            text = option
            textSize = 16f
            setTextColor(Color.parseColor("#173B39"))
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(18).toFloat()
                colors = intArrayOf(Color.parseColor("#FFF4E6"), Color.parseColor("#FFF8F0"))
                setStroke(dp(1), Color.parseColor("#E1C5A2"))
            }
            setOnClickListener { onAnswer(question, index) }
        }
    }

    private fun buildActionCard(label: String, onClick: () -> Unit): View {
        return TextView(context).apply {
            text = label
            textSize = 16f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#173B39"))
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(18).toFloat()
                colors = intArrayOf(Color.parseColor("#FFF4E6"), Color.parseColor("#FFF8F0"))
                setStroke(dp(1), Color.parseColor("#E1C5A2"))
            }
            setOnClickListener { onClick() }
        }
    }

    private fun buildGhostAction(label: String, onClick: () -> Unit): View {
        return TextView(context).apply {
            text = label
            textSize = 14f
            setTextColor(Color.parseColor("#B45A2A"))
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setOnClickListener { onClick() }
        }
    }

    private fun buildLabel(
        textValue: String,
        sizeSp: Float,
        colorHex: String,
        typefaceStyle: Int,
        serif: Boolean = false,
    ): TextView {
        return TextView(context).apply {
            text = textValue
            textSize = sizeSp
            setTextColor(Color.parseColor(colorHex))
            setTypeface(if (serif) Typeface.SERIF else Typeface.DEFAULT, typefaceStyle)
        }
    }

    private fun buildSpacer(heightDp: Int): View {
        return View(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(heightDp),
            )
        }
    }

    private fun createLayoutParams(): WindowManager.LayoutParams {
        return WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.CENTER
        }
    }

    private fun dp(value: Int): Int {
        val density = context.resources.displayMetrics.density
        return (value * density).toInt()
    }
}
