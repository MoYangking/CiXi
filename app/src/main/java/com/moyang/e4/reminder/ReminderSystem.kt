package com.moyang.e4.reminder

import android.app.KeyguardManager
import android.app.NotificationChannel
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
import android.provider.Settings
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import com.moyang.e4.MainActivity
import com.moyang.e4.R
import com.moyang.e4.appContainer
import com.moyang.e4.data.AppSettings
import com.moyang.e4.data.QuizQuestion
import com.moyang.e4.data.QuizRecordResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.math.max

private const val CHANNEL_ID = "word_reminder_channel"
private const val NOTIFICATION_ID = 1001
private const val POLL_INTERVAL_MS = 30 * 1000L
private const val TAG = "ReminderService"

class QuizPromptCoordinator {
    private val _inAppQuestion = MutableStateFlow<QuizQuestion?>(null)
    private val _overlayActive = MutableStateFlow(false)

    val inAppQuestion: StateFlow<QuizQuestion?> = _inAppQuestion.asStateFlow()
    val overlayActive: StateFlow<Boolean> = _overlayActive.asStateFlow()

    fun hasActiveQuestion(): Boolean = _inAppQuestion.value != null || _overlayActive.value

    fun tryShowInApp(question: QuizQuestion): Boolean {
        if (hasActiveQuestion()) return false
        _inAppQuestion.value = question
        return true
    }

    fun dismissInApp(questionId: String? = null) {
        if (questionId == null || _inAppQuestion.value?.questionId == questionId) {
            _inAppQuestion.value = null
        }
    }

    fun tryAcquireOverlay(): Boolean {
        if (hasActiveQuestion()) return false
        _overlayActive.value = true
        return true
    }

    fun releaseOverlay() {
        _overlayActive.value = false
    }
}

class ReminderController(
    private val context: Context,
) {
    fun start() {
        ReminderService.start(context)
    }

    fun stop() {
        ReminderService.stop(context)
    }
}

class ReminderService : Service() {
    private val serviceBinder = Binder()
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val notificationManager by lazy { getSystemService(NotificationManager::class.java) }

    private lateinit var overlayWindow: OverlayQuizWindow
    private lateinit var keepAliveWindow: KeepAliveAnchorWindow
    private var screenReceiver: BroadcastReceiver? = null
    private var pendingUnlockedReminder = false

    override fun onBind(intent: Intent?): IBinder = serviceBinder

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        startForeground(NOTIFICATION_ID, buildNotification(ReminderNotificationState.initial()))

        overlayWindow = OverlayQuizWindow(
            context = this,
            onAnswer = { question, selectedIndex ->
                serviceScope.launch {
                    val repository = appContainer().wordRepository
                    val correct = repository.answerQuestion(question, selectedIndex)
                    val remaining = appContainer().settingsRepository.finishAnsweredQuestion()
                    if (correct) {
                        if (remaining <= 0) {
                            overlayWindow.dismiss()
                            refreshNotification()
                        } else {
                            overlayWindow.showStatus("答对了，还剩 $remaining 题", isError = false)
                            presentFollowUpQuestion(question)
                        }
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
                    appContainer().wordRepository.recordQuizResult(question, result, selectedAnswer)
                    val remaining = appContainer().settingsRepository.finishAnsweredQuestion()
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
                    val repository = appContainer().wordRepository
                    repository.snoozeQuestion(question)
                    appContainer().settingsRepository.setLastReminderAt(System.currentTimeMillis())
                    appContainer().settingsRepository.clearReminderSession()
                    overlayWindow.dismiss()
                    refreshNotification()
                }
            },
            onDismiss = {
                appContainer().promptCoordinator.releaseOverlay()
            },
        )
        keepAliveWindow = KeepAliveAnchorWindow(this)

        registerScreenReceiver()
        serviceScope.launch {
            refreshNotification()
            tickerLoop()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!canDrawOverlaysCompat()) {
            stopSelf()
            return START_NOT_STICKY
        }
        keepAliveWindow.show()
        serviceScope.launch {
            refreshNotification()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        keepAliveWindow.dismiss()
        overlayWindow.dismiss()
        screenReceiver?.let { receiver ->
            runCatching { unregisterReceiver(receiver) }
        }
        serviceScope.cancel()
        super.onDestroy()
    }

    private suspend fun tickerLoop() {
        while (true) {
            val settings = appContainer().settingsRepository.snapshot()
            if (!settings.reminderEnabled) {
                stopSelf()
                return
            }

            val hasTodayWords = appContainer().wordRepository.hasTodayWords(settings.activeRoundKey)
            if (!hasTodayWords) {
                pendingUnlockedReminder = false
                appContainer().settingsRepository.clearReminderSession()
                refreshNotification(settings, hasTodayWords = false)
                delay(POLL_INTERVAL_MS)
                continue
            }

            val sessionActive = settings.sessionRemainingCount > 0
            val due = isReminderDue(settings)
            if ((sessionActive || due) && !appContainer().promptCoordinator.hasActiveQuestion()) {
                if (canPresentNow()) {
                    presentNextQuestion(
                        settings = settings,
                        startNewSession = !sessionActive,
                    )
                } else {
                    pendingUnlockedReminder = true
                }
            }

            refreshNotification(settings, hasTodayWords = true)
            delay(POLL_INTERVAL_MS)
        }
    }

    private suspend fun presentNextQuestion(
        settings: AppSettings? = null,
        startNewSession: Boolean? = null,
    ) {
        val snapshot = settings ?: appContainer().settingsRepository.snapshot()
        val shouldStartNewSession = startNewSession ?: (snapshot.sessionRemainingCount <= 0)
        if (appContainer().promptCoordinator.hasActiveQuestion()) return
        val question = appContainer().wordRepository.buildNextQuestion(snapshot.activeRoundKey) ?: return
        pendingUnlockedReminder = false

        val reminderIntervalMinutes = snapshot.reminderIntervalMinutes.coerceAtLeast(1)
        val shown = if (isAppInForeground()) {
            appContainer().promptCoordinator.tryShowInApp(question)
        } else {
            if (!canDrawOverlaysCompat()) {
                Log.w(TAG, "Reminder is due but overlay permission is missing")
                false
            } else if (!appContainer().promptCoordinator.tryAcquireOverlay()) {
                false
            } else {
                overlayWindow.show(question, reminderIntervalMinutes).also { success ->
                    if (!success) {
                        appContainer().promptCoordinator.releaseOverlay()
                    }
                }
            }
        }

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
        val nextQuestion = appContainer().wordRepository.buildNextQuestion(
            date = previousQuestion.date,
            excludeWordId = previousQuestion.wordId,
        ) ?: run {
            appContainer().settingsRepository.clearReminderSession()
            overlayWindow.dismiss()
            refreshNotification()
            return
        }

        if (isAppInForeground()) {
            overlayWindow.dismiss()
            appContainer().promptCoordinator.tryShowInApp(nextQuestion)
            refreshNotification()
            return
        }

        if (!overlayWindow.show(nextQuestion, settings.reminderIntervalMinutes)) {
            overlayWindow.dismiss()
        }
        refreshNotification()
    }

    private suspend fun continueQuizAfterFeedback(question: QuizQuestion) {
        delay(80)
        val remaining = appContainer().settingsRepository.snapshot().sessionRemainingCount
        if (remaining <= 0) {
            overlayWindow.dismiss()
            refreshNotification()
            return
        }
        presentFollowUpQuestion(question)
    }

    private fun canPresentNow(): Boolean {
        val powerManager = getSystemService(PowerManager::class.java)
        val keyguardManager = getSystemService(KeyguardManager::class.java)
        return powerManager?.isInteractive == true && keyguardManager?.isKeyguardLocked == false
    }

    private fun isAppInForeground(): Boolean {
        return ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
    }

    private fun registerScreenReceiver() {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                when (intent?.action) {
                    Intent.ACTION_SCREEN_OFF -> Unit
                    Intent.ACTION_USER_PRESENT,
                    Intent.ACTION_SCREEN_ON -> {
                        if (pendingUnlockedReminder && canPresentNow()) {
                            serviceScope.launch {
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

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.reminder_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = getString(R.string.reminder_channel_description)
        }
        notificationManager?.createNotificationChannel(channel)
    }

    private suspend fun refreshNotification(
        settings: AppSettings? = null,
        hasTodayWords: Boolean? = null,
    ) {
        val snapshot = settings ?: appContainer().settingsRepository.snapshot()
        val todayWordsReady = hasTodayWords ?: appContainer().wordRepository.hasTodayWords(snapshot.activeRoundKey)
        notificationManager?.notify(
            NOTIFICATION_ID,
            buildNotification(
                createNotificationState(
                    settings = snapshot,
                    now = System.currentTimeMillis(),
                    hasTodayWords = todayWordsReady,
                )
            )
        )
    }

    private fun createNotificationState(
        settings: AppSettings,
        now: Long,
        hasTodayWords: Boolean,
    ): ReminderNotificationState {
        if (!hasTodayWords) {
            return ReminderNotificationState(
                contentText = getString(R.string.reminder_notification_empty_deck),
                nextReminderAt = now,
                useCountdown = false,
            )
        }

        if (settings.sessionRemainingCount > 0) {
            return ReminderNotificationState(
                contentText = "这一轮还剩 ${settings.sessionRemainingCount} 题",
                nextReminderAt = now,
                useCountdown = false,
            )
        }

        val nextReminderAt = settings.lastReminderAt + reminderIntervalMs(settings)
        val remainingMs = max(0L, nextReminderAt - now)
        val isDue = isReminderDue(settings, now)
        return when {
            pendingUnlockedReminder && isDue -> ReminderNotificationState(
                contentText = getString(R.string.reminder_notification_waiting_unlock),
                nextReminderAt = now,
                useCountdown = false,
            )

            isDue -> ReminderNotificationState(
                contentText = getString(R.string.reminder_notification_due_now),
                nextReminderAt = now,
                useCountdown = false,
            )

            else -> ReminderNotificationState(
                contentText = getString(
                    R.string.reminder_notification_countdown_text,
                    formatRemaining(remainingMs),
                ),
                nextReminderAt = nextReminderAt,
                useCountdown = true,
            )
        }
    }

    private fun buildNotification(state: ReminderNotificationState) = NotificationCompat.Builder(this, CHANNEL_ID)
        .setSmallIcon(R.mipmap.ic_launcher)
        .setContentTitle(getString(R.string.reminder_notification_title))
        .setContentText(state.contentText)
        .setSubText(getString(R.string.reminder_notification_subtitle))
        .setOnlyAlertOnce(true)
        .setOngoing(true)
        .setShowWhen(state.useCountdown)
        .setWhen(state.nextReminderAt)
        .setUsesChronometer(state.useCountdown)
        .setStyle(NotificationCompat.BigTextStyle().bigText(state.contentText))
        .setContentIntent(
            PendingIntent.getActivity(
                this,
                0,
                Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        )
        .apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                setChronometerCountDown(state.useCountdown)
            }
        }
        .build()

    private fun isReminderDue(settings: AppSettings, now: Long = System.currentTimeMillis()): Boolean {
        return now - settings.lastReminderAt >= reminderIntervalMs(settings)
    }

    private fun reminderIntervalMs(settings: AppSettings): Long {
        return settings.reminderIntervalMinutes.coerceAtLeast(1) * 60_000L
    }

    private fun formatRemaining(remainingMs: Long): String {
        val totalSeconds = (remainingMs / 1000).coerceAtLeast(0)
        val minutes = totalSeconds / 60
        val seconds = totalSeconds % 60
        return "%02d:%02d".format(minutes, seconds)
    }

    companion object {
        fun start(context: Context) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, ReminderService::class.java),
            )
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, ReminderService::class.java))
        }
    }
}

private data class ReminderNotificationState(
    val contentText: String,
    val nextReminderAt: Long,
    val useCountdown: Boolean,
) {
    companion object {
        fun initial(): ReminderNotificationState {
            return ReminderNotificationState(
                contentText = "提醒服务已开启，正在准备下一轮",
                nextReminderAt = System.currentTimeMillis(),
                useCountdown = false,
            )
        }
    }
}

class ReminderBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (
            intent.action != Intent.ACTION_BOOT_COMPLETED &&
            intent.action != Intent.ACTION_LOCKED_BOOT_COMPLETED &&
            intent.action != Intent.ACTION_MY_PACKAGE_REPLACED
        ) {
            return
        }

        val pendingResult = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            runCatching {
                val settings = context.appContainer().settingsRepository.snapshot()
                if (settings.reminderEnabled && Settings.canDrawOverlays(context)) {
                    ReminderService.start(context)
                }
            }
            pendingResult.finish()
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
            setBackgroundColor(Color.parseColor("#01000000"))
        }
        return runCatching {
            windowManager.addView(view, createLayoutParams())
            anchorView = view
            true
        }.getOrElse { error ->
            Log.e(TAG, "Failed to attach keep-alive anchor overlay", error)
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
            Log.e(TAG, "Failed to attach reminder overlay", error)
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
            Log.e(TAG, "Failed to attach reminder feedback overlay", error)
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
            Log.e(TAG, "Failed to attach reminder status overlay", error)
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
            Log.e(TAG, "Failed to attach reminder choices overlay", error)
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
