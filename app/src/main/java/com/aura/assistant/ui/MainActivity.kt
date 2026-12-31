package com.aura.assistant.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.text.method.ScrollingMovementMethod
import android.view.LayoutInflater
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.aura.assistant.R
import com.aura.assistant.core.AuraLog
import com.aura.assistant.core.AuraMemory
import com.aura.assistant.data.AuraPrefs
import com.aura.assistant.service.AuraForegroundService
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var prefs: AuraPrefs
    private lateinit var memory: AuraMemory
    private lateinit var tvStatusPill: TextView
    private lateinit var tvActiveProvider: TextView
    private lateinit var tvLiveTranscript: TextView
    private lateinit var tvLocation: TextView
    private lateinit var tvLog: TextView
    private lateinit var tvButtonsCount: TextView
    private lateinit var tvAppsCount: TextView
    private lateinit var tvMacrosCount: TextView
    private lateinit var tvSavedCount: TextView
    private lateinit var btnToggleService: Button

    private val permLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { startAuraService() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        prefs = AuraPrefs(this)
        memory = AuraMemory.get(this)

        tvStatusPill = findViewById(R.id.tvStatusPill)
        tvActiveProvider = findViewById(R.id.tvActiveProvider)
        tvLiveTranscript = findViewById(R.id.tvLiveTranscript)
        tvLocation = findViewById(R.id.tvLocation)
        tvLog = findViewById(R.id.tvLog)
        tvLog.movementMethod = ScrollingMovementMethod()
        tvButtonsCount = findViewById(R.id.tvButtonsCount)
        tvAppsCount = findViewById(R.id.tvAppsCount)
        tvMacrosCount = findViewById(R.id.tvMacrosCount)
        tvSavedCount = findViewById(R.id.tvSavedCount)
        btnToggleService = findViewById(R.id.btnToggleService)

        findViewById<Button>(R.id.btnSettings).setOnClickListener { showSettingsDialog() }
        findViewById<Button>(R.id.btnClearLog).setOnClickListener { AuraLog.clear() }
        findViewById<Button>(R.id.btnCopyLog).setOnClickListener { copyAllLogs() }

        btnToggleService.setOnClickListener {
            if (AuraForegroundService.isRunning) {
                stopService(Intent(this, AuraForegroundService::class.java))
                btnToggleService.text = "تشغيل"
            } else requestPermissionsAndStart()
        }

        findViewById<Button>(R.id.btnListenNow).setOnClickListener {
            ContextCompat.startForegroundService(
                this, Intent(this, AuraForegroundService::class.java).setAction(AuraForegroundService.ACTION_LISTEN_NOW)
            )
        }

        val etCmd = findViewById<EditText>(R.id.etCommand)
        findViewById<Button>(R.id.btnSendCommand).setOnClickListener {
            val text = etCmd.text.toString().trim()
            if (text.isNotEmpty()) {
                ContextCompat.startForegroundService(
                    this,
                    Intent(this, AuraForegroundService::class.java).apply {
                        action = AuraForegroundService.ACTION_RUN_TEXT
                        putExtra(AuraForegroundService.EXTRA_TEXT, text)
                    }
                )
                etCmd.setText("")
            }
        }

        findViewById<Button>(R.id.btnAccessibility).setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        findViewById<Button>(R.id.btnOverlay).setOnClickListener { openOverlayPermission() }
        findViewById<Button>(R.id.btnBattery).setOnClickListener { requestIgnoreBatteryOptimizations() }

        observeState()
    }

    private fun copyAllLogs() {
        val header = "Memory: buttons=${memory.buttonCount.value}, apps=${memory.appCount.value}, macros=${memory.macroCount.value}, saved=${memory.savedCalls.value} | Order=${prefs.providerOrder}"
        val fullText = AuraLog.getAllText(header)
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("Aura Logs", fullText))
        Toast.makeText(this, "تم نسخ كل اللوجز للحافظة!", Toast.LENGTH_SHORT).show()
    }

    override fun onResume() {
        super.onResume()
        btnToggleService.text = if (AuraForegroundService.isRunning) "إيقاف" else "تشغيل"
    }

    private fun observeState() {
        lifecycleScope.launch { AuraLog.status.collect { tvStatusPill.text = it } }
        lifecycleScope.launch { AuraLog.activeProvider.collect { tvActiveProvider.text = it } }
        lifecycleScope.launch {
            AuraLog.liveTranscript.collect { live ->
                tvLiveTranscript.text = live.ifEmpty { "الكلام المباشر سيظهر هنا..." }
            }
        }
        lifecycleScope.launch { AuraLog.location.collect { tvLocation.text = "المكان الحالي: $it" } }
        lifecycleScope.launch { AuraLog.logText.collect { tvLog.text = it } }
        lifecycleScope.launch { memory.buttonCount.collect { tvButtonsCount.text = it.toString() } }
        lifecycleScope.launch { memory.appCount.collect { tvAppsCount.text = it.toString() } }
        lifecycleScope.launch { memory.macroCount.collect { tvMacrosCount.text = it.toString() } }
        lifecycleScope.launch { memory.savedCalls.collect { tvSavedCount.text = it.toString() } }
    }

    private fun requestPermissionsAndStart() {
        val needed = mutableListOf<String>()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
            needed.add(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) needed.add(Manifest.permission.POST_NOTIFICATIONS)

        if (needed.isNotEmpty()) permLauncher.launch(needed.toTypedArray())
        else startAuraService()
    }

    private fun startAuraService() {
        if (!prefs.hasAnyKey()) {
            Toast.makeText(this, "ضيف مفتاح واحد على الأقل (Gemini أو Groq أو OpenRouter)", Toast.LENGTH_LONG).show()
            showSettingsDialog()
            return
        }
        ContextCompat.startForegroundService(
            this, Intent(this, AuraForegroundService::class.java).setAction(AuraForegroundService.ACTION_START)
        )
        btnToggleService.text = "إيقاف"
    }

    @SuppressLint("BatteryLife")
    private fun requestIgnoreBatteryOptimizations() {
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        if (!pm.isIgnoringBatteryOptimizations(packageName)) {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).setData(Uri.parse("package:$packageName")))
        } else Toast.makeText(this, "البطارية بلا قيود بالفعل.", Toast.LENGTH_SHORT).show()
    }

    private fun openOverlayPermission() {
        if (!Settings.canDrawOverlays(this)) {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        } else Toast.makeText(this, "إذن النوافذ متفعّل.", Toast.LENGTH_SHORT).show()
    }

    private fun showSettingsDialog() {
        val view = LayoutInflater.from(this).inflate(R.layout.dialog_settings, null)
        val rgOrder = view.findViewById<RadioGroup>(R.id.rgOrder)
        val etGeminiKeys = view.findViewById<EditText>(R.id.etGeminiKeys)
        val etGeminiModel = view.findViewById<EditText>(R.id.etGeminiModel)
        val etGroqKeys = view.findViewById<EditText>(R.id.etGroqKeys)
        val spGroqModel = view.findViewById<Spinner>(R.id.spGroqModel)
        val etGroqModel = view.findViewById<EditText>(R.id.etGroqModel)
        val etOpenRouterKeys = view.findViewById<EditText>(R.id.etOpenRouterKeys)
        val etOpenRouterModel = view.findViewById<EditText>(R.id.etOpenRouterModel)
        val etWakeWords = view.findViewById<EditText>(R.id.etWakeWords)
        val etTimeout = view.findViewById<EditText>(R.id.etTimeout)
        val cbWake = view.findViewById<CheckBox>(R.id.cbContinuousWake)
        val cbStreaming = view.findViewById<CheckBox>(R.id.cbStreaming)
        val cbHaptics = view.findViewById<CheckBox>(R.id.cbHaptics)

        when (prefs.providerOrder) {
            "groq_first" -> view.findViewById<RadioButton>(R.id.rbGroqFirst).isChecked = true
            "openrouter_first" -> view.findViewById<RadioButton>(R.id.rbOpenRouterFirst).isChecked = true
            else -> view.findViewById<RadioButton>(R.id.rbGeminiFirst).isChecked = true
        }

        etGeminiKeys.setText(prefs.geminiKeysRaw)
        etGeminiModel.setText(prefs.geminiModel)
        etGroqKeys.setText(prefs.groqKeysRaw)
        etGroqModel.setText(prefs.groqModel)
        etOpenRouterKeys.setText(prefs.openRouterKeysRaw)
        etOpenRouterModel.setText(prefs.openRouterModel)
        etWakeWords.setText(prefs.wakeWordsRaw)
        etTimeout.setText(prefs.sessionTimeoutSec.toString())
        cbWake.isChecked = prefs.continuousWake
        cbStreaming.isChecked = prefs.streamingEnabled
        cbHaptics.isChecked = prefs.hapticsEnabled

        val groqOptions = listOf("اختر موديل Groq سريع...") + AuraPrefs.GROQ_MODELS
        spGroqModel.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, groqOptions)
        spGroqModel.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                if (pos > 0) etGroqModel.setText(groqOptions[pos])
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        view.findViewById<Button>(R.id.btnResetMemory).setOnClickListener {
            memory.clearAll()
            Toast.makeText(this, "تم مسح الذاكرة بالكامل.", Toast.LENGTH_SHORT).show()
        }

        AlertDialog.Builder(this)
            .setTitle("إعدادات Aura v6.8 (Phonetic AR-EN)")
            .setView(view)
            .setPositiveButton("حفظ") { _, _ ->
                prefs.providerOrder = when (rgOrder.checkedRadioButtonId) {
                    R.id.rbGroqFirst -> "groq_first"
                    R.id.rbOpenRouterFirst -> "openrouter_first"
                    else -> "gemini_first"
                }
                prefs.geminiKeysRaw = etGeminiKeys.text.toString()
                prefs.geminiModel = etGeminiModel.text.toString()
                prefs.groqKeysRaw = etGroqKeys.text.toString()
                prefs.groqModel = etGroqModel.text.toString()
                prefs.openRouterKeysRaw = etOpenRouterKeys.text.toString()
                prefs.openRouterModel = etOpenRouterModel.text.toString()
                prefs.wakeWordsRaw = etWakeWords.text.toString()
                prefs.sessionTimeoutSec = etTimeout.text.toString().toIntOrNull() ?: 45
                prefs.continuousWake = cbWake.isChecked
                prefs.streamingEnabled = cbStreaming.isChecked
                prefs.hapticsEnabled = cbHaptics.isChecked
                Toast.makeText(this, "تم الحفظ!", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }
}
