package com.aura.assistant.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.core.app.NotificationCompat
import com.aura.assistant.R
import com.aura.assistant.core.AppCatalog
import com.aura.assistant.core.AuraAction
import com.aura.assistant.core.AuraBrain
import com.aura.assistant.core.AuraExecutor
import com.aura.assistant.core.AuraLocalBrain
import com.aura.assistant.core.IntentAnalyzer
import com.aura.assistant.core.AuraLog
import com.aura.assistant.core.AuraMemory
import com.aura.assistant.core.AuraRouter
import com.aura.assistant.data.AuraPrefs
import com.aura.assistant.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong

class AuraForegroundService : Service() {

    companion object {
        const val ACTION_START = "com.aura.assistant.START"
        const val ACTION_STOP = "com.aura.assistant.STOP"
        const val ACTION_LISTEN_NOW = "com.aura.assistant.LISTEN_NOW"
        const val ACTION_RUN_TEXT = "com.aura.assistant.RUN_TEXT"
        const val EXTRA_TEXT = "extra_text"

        @Volatile var isRunning = false
            private set

        @Volatile var memoryInstance: AuraMemory? = null
            private set
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val commandQueue = Channel<String>(capacity = Channel.UNLIMITED)

    private lateinit var prefs: AuraPrefs
    private lateinit var memory: AuraMemory
    private lateinit var executor: AuraExecutor
    private lateinit var localBrain: AuraLocalBrain
    private var wakeLock: PowerManager.WakeLock? = null
    private var recognizer: SpeechRecognizer? = null

    private var inSession = false
    private var lastActivityMs = 0L
    private var destroyed = false
    private var lastPartialText = ""
    private var streamedHandledLen = 0
    private var isListening = false
    private var restartScheduled = false
    private val activeTaskId = AtomicLong(0L)
    private var lastStreamedClause = ""
    private var lastStreamedMs = 0L

    private val restartRunnable = Runnable {
        restartScheduled = false
        startListening()
    }

    override fun onCreate() {
        super.onCreate()
        prefs = AuraPrefs(this)
        memory = AuraMemory.get(this).also { memoryInstance = it }
        executor = AuraExecutor(this, scope, memory)
        localBrain = AuraLocalBrain(this, executor, memory)
        createChannel()
        acquireWakeLock()
        startCommandWorker()
        mainHandler.post { initRecognizer() }
    }

    private fun startCommandWorker() {
        scope.launch {
            for (cmd in commandQueue) {
                executeSingleCommand(cmd)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> { stopSelf(); return START_NOT_STICKY }
            ACTION_LISTEN_NOW -> {
                ensureForeground()
                isRunning = true
                inSession = true
                lastActivityMs = System.currentTimeMillis()
                AuraLog.setStatus("يستمع...")
                scheduleRestart(60L)
                return START_STICKY
            }
            ACTION_RUN_TEXT -> {
                ensureForeground()
                isRunning = true
                val text = intent.getStringExtra(EXTRA_TEXT).orEmpty().trim()
                if (text.isNotEmpty()) {
                    AuraLog.add("أمر مكتوب: $text")
                    activeTaskId.incrementAndGet()
                    commandQueue.trySend(text)
                }
                return START_STICKY
            }
            else -> {
                ensureForeground()
                isRunning = true
                AuraLog.setStatus("جاهز")
                AuraLog.add("Aura v6.7 نشط (فتح خلفي HyperOS + عقل محلي).")
                if (prefs.continuousWake) scheduleRestart(120L)
                return START_STICKY
            }
        }
    }

    private fun pulseHaptic(ms: Long = 20L) {
        if (!prefs.hapticsEnabled) return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
                vm.defaultVibrator.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                (getSystemService(Context.VIBRATOR_SERVICE) as Vibrator)
                    .vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
            }
        } catch (_: Exception) {}
    }

    private fun ensureForeground() {
        val n = buildNotification("نشط · لحظي · صامت")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(101, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else startForeground(101, n)
    }

    private fun createChannel() {
        (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
            .createNotificationChannel(NotificationChannel("aura_ch", "Aura", NotificationManager.IMPORTANCE_LOW))
    }

    private fun buildNotification(text: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, "aura_ch")
            .setContentTitle("Aura")
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_aura_logo)
            .setOngoing(true)
            .setContentIntent(openIntent)
            .build()
    }

    private fun acquireWakeLock() {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Aura::WakeLock").apply {
            acquire(60 * 60 * 1000L)
        }
    }

    private fun scheduleRestart(delayMs: Long) {
        if (destroyed || restartScheduled) return
        restartScheduled = true
        mainHandler.removeCallbacks(restartRunnable)
        mainHandler.postDelayed(restartRunnable, delayMs)
    }

    private fun initRecognizer() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            AuraLog.add("تنبيه: خدمة التعرف على الصوت غير متاحة.")
            return
        }
        try {
            recognizer?.destroy()
        } catch (_: Exception) {}

        recognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    isListening = true
                    lastPartialText = ""
                    streamedHandledLen = 0
                    AuraLog.setStatus(if (inSession) "يستمع..." else "انتظار النداء")
                }

                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() { isListening = false }
                override fun onEvent(eventType: Int, params: Bundle?) {}

                override fun onPartialResults(partialResults: Bundle?) {
                    val partial = partialResults
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()?.trim().orEmpty()
                    if (partial.isEmpty()) return
                    lastPartialText = partial
                    AuraLog.setLiveTranscript(partial)

                    // Live wake-word detection so user doesn't have to pause after saying "يا أورا"
                    if (!inSession) {
                        val (detected, trailing) = AuraRouter.matchWakeWord(partial, prefs.wakeWords)
                        if (detected) {
                            inSession = true
                            lastActivityMs = System.currentTimeMillis()
                            pulseHaptic(18L)
                            AuraLog.setStatus("يستمع...")
                            if (trailing.length >= 2) {
                                streamedHandledLen = partial.length - trailing.length
                            } else {
                                streamedHandledLen = partial.length
                            }
                        }
                        return
                    }

                    // REAL-TIME STREAMING: queue complete clauses while user keeps talking!
                    if (prefs.streamingEnabled) {
                        val ready = AuraRouter.extractReadyStreamingClause(partial, streamedHandledLen)
                        if (ready != null) {
                            val (clause, newOffset) = ready
                            streamedHandledLen = newOffset
                            val now = System.currentTimeMillis()
                            if (clause != lastStreamedClause || (now - lastStreamedMs) > 1500L) {
                                lastStreamedClause = clause
                                lastStreamedMs = now
                                lastActivityMs = now
                                AuraLog.add("لحظي: $clause")
                                activeTaskId.incrementAndGet()
                                commandQueue.trySend(clause)
                            }
                        }
                    }
                }

                override fun onError(error: Int) {
                    isListening = false
                    if (destroyed) return

                    val rescued = lastPartialText
                    val handledOffset = streamedHandledLen
                    lastPartialText = ""
                    streamedHandledLen = 0

                    if (rescued.length > handledOffset + 2 &&
                        (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT)
                    ) {
                        onTranscript(rescued.substring(handledOffset).trim())
                        if (prefs.continuousWake) scheduleRestart(80L)
                        return
                    }

                    checkSessionTimeout()

                    // Recreate recognizer only on hard client/audio/busy errors
                    if (error == SpeechRecognizer.ERROR_CLIENT ||
                        error == SpeechRecognizer.ERROR_AUDIO ||
                        error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY
                    ) {
                        val delayMs = if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) 750L else 500L
                        mainHandler.postDelayed({
                            if (!destroyed) {
                                initRecognizer()
                                if (prefs.continuousWake) scheduleRestart(120L)
                            }
                        }, delayMs)
                        return
                    }

                    val delayMs = when (error) {
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> 5000L
                        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> 900L
                        else -> 80L
                    }
                    if (prefs.continuousWake) scheduleRestart(delayMs)
                }

                override fun onResults(results: Bundle?) {
                    isListening = false
                    val full = results
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()?.trim().orEmpty()
                        .ifEmpty { lastPartialText }

                    val handledOffset = streamedHandledLen
                    lastPartialText = ""
                    streamedHandledLen = 0

                    if (full.isNotEmpty()) AuraLog.setLiveTranscript(full)

                    val tail = when {
                        handledOffset in 1 until full.length -> full.substring(handledOffset).trim()
                        handledOffset >= full.length && full.isNotEmpty() -> ""
                        else -> full
                    }

                    if (tail.isNotEmpty()) onTranscript(tail)

                    // Seamlessly keep microphone hot without blocking on command execution
                    if (!destroyed && prefs.continuousWake) scheduleRestart(60L)
                }
            })
        }
    }

    private fun startListening() {
        if (destroyed || isListening) return
        if (recognizer == null) initRecognizer()
        try {
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ar-EG")
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "ar-EG")
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, false)
                // Generous silence thresholds so the mic stays open while thinking/speaking
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 6000L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 4000L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 12000L)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            }
            recognizer?.startListening(intent)
        } catch (e: Exception) {
            isListening = false
            AuraLog.add("إعادة تهيئة المايك: ${e.message?.take(40)}")
            if (prefs.continuousWake) scheduleRestart(800L)
        }
    }

    private fun checkSessionTimeout() {
        if (inSession && (System.currentTimeMillis() - lastActivityMs) > prefs.sessionTimeoutSec * 1000L) {
            inSession = false
            AuraLog.setStatus("انتظار النداء")
        }
    }

    private fun onTranscript(text: String) {
        val cleaned = text.trim()
        if (cleaned.isEmpty()) return

        if (!inSession) {
            val (detected, trailing) = AuraRouter.matchWakeWord(cleaned, prefs.wakeWords)
            if (!detected) return
            inSession = true
            lastActivityMs = System.currentTimeMillis()
            pulseHaptic(18L)
            AuraLog.add("نداء مقبول.")
            if (trailing.isNotEmpty()) {
                AuraLog.add("أمر: $trailing")
                commandQueue.trySend(trailing)
            }
            return
        }

        lastActivityMs = System.currentTimeMillis()
        if (AuraRouter.isSessionExit(cleaned)) {
            if (executor.isAutoScrolling()) executor.stopAutoScroll()
            inSession = false
            AuraLog.setStatus("انتظار النداء")
            AuraLog.add("تم الخروج من الجلسة.")
            return
        }

        AuraLog.add("أمر: $cleaned")
        activeTaskId.incrementAndGet()
        commandQueue.trySend(cleaned)
    }

    private suspend fun executeSingleCommand(command: String) {
        val myTaskId = activeTaskId.get()
        AuraLog.setStatus("ينفّذ...")
        val allowSwitch = AuraRouter.allowAppSwitch(command)
        val dm = resources.displayMetrics
        val screenSize = "${dm.widthPixels}x${dm.heightPixels}"

        try {
            // 0a. Support repeat multiplier commands locally (e.g. "اضغط زر الرجوع 30 مره", "سكرول 5 مرات")
            val (baseCmd, repeatCount) = IntentAnalyzer.extractRepeatCount(command)
            if (repeatCount > 1) {
                AuraLog.add("محلي (0 توكن): تكرار '$baseCmd' × $repeatCount")
                for (r in 1..repeatCount) {
                    if (activeTaskId.get() != myTaskId) {
                        AuraLog.add("إيقاف التكرار عند $r")
                        break
                    }
                    val ok = localBrain.tryHandle(baseCmd)
                    if (!ok) break
                    delay(180L)
                }
                pulseHaptic(18L)
                return
            }

            // 0b. PRIMARY: Local-First Hybrid Brain (0 tokens, 0 429, 10-50ms!)
            if (localBrain.tryHandle(command)) {
                pulseHaptic(18L)
                return
            }

            // 1. Instant 0-token Fast-Path
            AuraRouter.route(command)?.let { plan ->
                executor.execute(plan.actions, allowAppSwitch = true)
                memory.recordZeroTokenSave()
                pulseHaptic(18L)
                return
            }

            // 2. Instant 0-token Pure Open App (Memory -> Catalog -> App Drawer)
            AuraRouter.extractPureOpenApp(command)?.let { appName ->
                val pkg = AppCatalog.resolvePackage(this@AuraForegroundService, appName, memory)
                if (pkg != null) {
                    executor.launchAppByPackage(pkg)
                    memory.recordZeroTokenSave()
                    pulseHaptic(18L)
                    return
                } else if (executor.findAndOpenAppInDrawer(appName)) {
                    pulseHaptic(22L)
                    return
                }
            }

            // 3. Instant 0-token Learned Button Tap on current page
            AuraRouter.extractCachedButtonQuery(command)?.let { btnQuery ->
                if (executor.tryCachedButtonTap(btnQuery)) {
                    pulseHaptic(18L)
                    return
                }
            }

            // 4. Instant 0-token Learned Command Macro Replay
            val startPkg = AuraAccessibilityService.currentPackage
            memory.findMacro(startPkg, command)?.let { macro ->
                AuraLog.add("ماكرو محفوظ (0 توكن): ${macro.size} خطوات")
                val res = executor.execute(macro, allowAppSwitch = allowSwitch)
                if (res.done.isNotEmpty() && !res.done.any { it.contains("FAIL") || it.contains("MISSING") }) {
                    memory.recordZeroTokenSave()
                    pulseHaptic(18L)
                    return
                }
                memory.forgetMacro(startPkg, command)
            }

            // Skip incomplete fragments so we don't burn Cloud API quota on partial noise
            val cleanedFrag = IntentAnalyzer.clean(command)
            if (cleanedFrag in listOf("افتح", "ابحث عن", "ابحث", "اكتب", "اضغط", "دوس", "معاق")) {
                AuraLog.add("تجاهل أمر غير مكتمل (0 توكن): $command")
                return
            }

            // 5. Intelligent Multi-Provider / Multi-Key AI (fallback only if a key is actually ready!)
            val brain = AuraBrain(prefs)
            if (!brain.hasAvailableProvider()) {
                AuraLog.add("محلي: غير متاح حالياً (المزودون في راحة 429)")
                return
            }
            var loc = AuraAccessibilityService.currentLocation()
            val initialSnap = AuraAccessibilityService.instance?.takeSnapshot()
            if (initialSnap != null) executor.lastSnapshot = initialSnap
            var uiDump: String? = initialSnap?.compact
            val done = mutableListOf<String>()
            val recordedActions = mutableListOf<AuraAction>()
            var lastResultNote = ""
            var verifying = false

            val seenActionSigs = mutableSetOf<String>()
            for (step in 1..4) {
                if (activeTaskId.get() != myTaskId) {
                    AuraLog.add("توقف للمقاطعة بأمر جديد")
                    break
                }
                val memHint = memory.formatPageMemory(
                    AuraAccessibilityService.currentPackage,
                    AuraAccessibilityService.currentActivity
                )
                val plan = brain.plan(
                    command = command,
                    location = loc,
                    screenSize = screenSize,
                    memoryHint = memHint,
                    uiDump = uiDump,
                    doneHistory = done,
                    lastResultNote = lastResultNote,
                    isVerificationStep = verifying
                )
                AuraLog.add("${plan.source} #$step [${plan.status}] (${plan.actions.size})")

                if (plan.actions.isEmpty() && (plan.status == "done" || plan.status == "failed")) {
                    if (plan.status == "done" && recordedActions.isNotEmpty() &&
                        !done.any { it.contains("FAIL") || it.contains("MISSING") }
                    ) {
                        memory.saveMacro(startPkg, command, recordedActions)
                    }
                    break
                }

                // Anti-loop guard: stop immediately if AI repeats identical action(s)
                val sig = plan.actions.joinToString("|") { "${it.action}:${it.args}" }
                if (plan.actions.isNotEmpty() && !seenActionSigs.add(sig)) {
                    AuraLog.add("إيقاف التكرار الذكي")
                    break
                }
                recordedActions.addAll(plan.actions)
                val result = executor.execute(plan.actions, allowAppSwitch = allowSwitch)
                done.addAll(result.done)
                lastResultNote = result.done.joinToString("; ")
                loc = AuraAccessibilityService.currentLocation()

                val hadFailure = result.done.any { it.contains("FAIL") || it.contains("MISSING") }
                val hasDraw = recordedActions.any { it.action.startsWith("draw_") }
                if (plan.status == "done" && !hadFailure && !result.shouldVerifyScreen && !result.needsUiFollowup) {
                    if (!hasDraw && command.split(" ").size >= 2) memory.saveMacro(startPkg, command, recordedActions)
                    break
                }

                if (result.needsUiFollowup && result.snapshot != null) {
                    uiDump = result.snapshot.compact
                    verifying = true
                } else {
                    val waitMs = if (result.done.any { it.startsWith("open_app") }) 1300L else 650L
                    delay(waitMs)
                    val snap = AuraAccessibilityService.instance?.takeSnapshot()
                    if (snap != null) {
                        executor.lastSnapshot = snap
                        uiDump = snap.compact
                    }
                    loc = AuraAccessibilityService.currentLocation()
                    verifying = true
                }
            }
            pulseHaptic(22L)
        } catch (e: Exception) {
            AuraLog.add("خطأ: ${e.message}")
        } finally {
            lastActivityMs = System.currentTimeMillis()
            AuraLog.setStatus(if (isListening && inSession) "يستمع..." else if (isListening) "انتظار النداء" else "جاهز")
        }
    }

    override fun onDestroy() {
        destroyed = true
        isRunning = false
        mainHandler.removeCallbacksAndMessages(null)
        commandQueue.close()
        executor.stopAutoScroll(quiet = true)
        mainHandler.post {
            try { recognizer?.destroy() } catch (_: Exception) {}
            recognizer = null
        }
        wakeLock?.let { if (it.isHeld) it.release() }
        scope.cancel()
        AuraLog.setStatus("متوقف")
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
