package de.olidoh.diktat

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.android.material.slider.Slider
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.textfield.MaterialAutoCompleteTextView
import com.google.android.material.textfield.TextInputEditText

class MainActivity : AppCompatActivity() {

    private lateinit var settings: Settings
    private lateinit var text: EditText
    private lateinit var partial: TextView
    private lateinit var status: TextView
    private lateinit var btnMic: MaterialButton
    private lateinit var btnAi: MaterialButton
    private lateinit var btnOriginal: MaterialButton

    private val handler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var listening = false          // Nutzer will diktieren
    private var stopping = false           // Stopp gedrückt, warte auf letztes Ergebnis
    private var aiRunning = false
    private var segmentPeak = -100f        // lautester Pegel im aktuellen Satz
    private lateinit var level: LinearProgressIndicator
    private var beforeLastSegment: String? = null
    private var sessionStartText = ""
    private var swapText: String? = null   // Gegenstück für „Original“/„KI“ umschalten
    private var showingOriginal = false

    private val micPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) startDictation() else toast(getString(R.string.mic_denied))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // Randlos auf allen Android-Versionen; weiße Statusleisten-Symbole auf der roten Titelleiste
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT))
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        settings = Settings(this)
        applyInsets()

        text = findViewById(R.id.text)
        partial = findViewById(R.id.partial)
        status = findViewById(R.id.status)
        btnMic = findViewById(R.id.btnMic)
        btnAi = findViewById(R.id.btnAi)
        btnOriginal = findViewById(R.id.btnOriginal)
        level = findViewById(R.id.level)

        text.setText(settings.draft)
        text.setSelection(text.text.length)

        btnMic.setOnClickListener { if (listening) stopDictation() else ensurePermissionAndStart() }
        btnAi.setOnClickListener { runAi() }
        btnOriginal.setOnClickListener { toggleOriginal() }
        findViewById<MaterialButton>(R.id.btnClear).setOnClickListener { clearText() }
        findViewById<MaterialButton>(R.id.btnCopy).setOnClickListener { copyText() }
        findViewById<MaterialButton>(R.id.btnShare).setOnClickListener { shareText() }
        findViewById<ImageButton>(R.id.btnSettings).setOnClickListener { showSettings() }
        findViewById<ImageButton>(R.id.btnHelp).setOnClickListener {
            MaterialAlertDialogBuilder(this).setTitle("Sprachbefehle")
                .setMessage(R.string.help).setPositiveButton("OK", null).show()
        }

        updateStatusIdle()
    }

    override fun onPause() {
        super.onPause()
        settings.draft = text.text.toString()
        if (listening) stopDictation()
    }

    override fun onDestroy() {
        super.onDestroy()
        recognizer?.destroy()
        recognizer = null
    }

    /** Randlos-Darstellung (Android 15): Titelleiste unter die Statusleiste, Inhalt über Navigation/Tastatur. */
    private fun applyInsets() {
        val title = findViewById<View>(R.id.titleBar)
        val content = findViewById<View>(R.id.content)
        val pad = content.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.root)) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            title.updatePadding(top = bars.top)
            content.updatePadding(bottom = pad + maxOf(bars.bottom, ime.bottom))
            insets
        }
    }

    // ---------------- Diktat ----------------

    private fun ensurePermissionAndStart() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            startDictation()
        } else {
            micPermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun startDictation() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            toast(getString(R.string.no_recognizer)); return
        }
        listening = true
        stopping = false
        showingOriginal = false
        swapText = null
        btnOriginal.isEnabled = false
        btnOriginal.text = getString(R.string.btn_original)
        sessionStartText = text.text.toString()
        beforeLastSegment = null
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        btnMic.setIconResource(R.drawable.ic_stop)
        btnMic.text = getString(R.string.btn_stop)
        status.text = getString(R.string.status_listening)
        level.visibility = View.VISIBLE
        createRecognizer()
        listen()
    }

    private fun stopDictation() {
        if (!listening) return
        listening = false
        stopping = true
        recognizer?.stopListening()
        // Falls kein letztes Ergebnis mehr kommt:
        handler.postDelayed({ if (stopping) finishSession() }, 2500)
    }

    private fun finishSession() {
        stopping = false
        recognizer?.cancel()
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        btnMic.setIconResource(R.drawable.ic_mic)
        btnMic.text = getString(R.string.btn_dictate)
        partial.visibility = View.GONE
        level.visibility = View.GONE
        settings.draft = text.text.toString()
        val changed = text.text.toString() != sessionStartText
        if (changed && settings.autoAi && settings.activeKey.isNotBlank()) runAi() else updateStatusIdle()
    }

    private fun createRecognizer() {
        recognizer?.destroy()
        recognizer = SpeechRecognizer.createSpeechRecognizer(this).apply { setRecognitionListener(listener) }
    }

    private fun listen() {
        segmentPeak = -100f
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, settings.language)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 2500L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 2000L)
            // Ab Android 13: automatische Zeichensetzung, wenn der Erkenner das kann
            putExtra("android.speech.extra.ENABLE_FORMATTING", "quality")
        }
        recognizer?.startListening(intent)
    }

    private fun appendSegment(segment: String) {
        if (segment.isBlank()) return
        val current = text.text.toString()
        val updated = VoiceCommands.apply(current, segment, beforeLastSegment, settings.spokenPunct, settings.dropFillers)
        beforeLastSegment = current
        text.setText(updated)
        text.setSelection(updated.length)
    }

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {}
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rmsdB: Float) {
            if (!listening) return
            segmentPeak = maxOf(segmentPeak, rmsdB)
            // Pegelanzeige 0–100 (Erkenner liefert etwa -2 … 10 dB); grau = unter der Schwelle
            level.setProgressCompat(((rmsdB + 2f) / 12f * 100f).toInt().coerceIn(0, 100), true)
            val loud = rmsdB >= settings.minLevelDb
            level.setIndicatorColor(MaterialColors.getColor(level,
                if (loud) com.google.android.material.R.attr.colorPrimary else com.google.android.material.R.attr.colorOutline))
        }
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {}
        override fun onEvent(eventType: Int, params: Bundle?) {}

        override fun onPartialResults(partialResults: Bundle?) {
            val raw = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
            val p = when {
                segmentPeak < settings.minLevelDb -> ""   // zu leise: keine Vorschau
                settings.dropFillers -> VoiceCommands.removeFillers(raw)
                else -> raw
            }
            partial.text = p
            partial.visibility = if (p.isBlank()) View.GONE else View.VISIBLE
        }

        override fun onResults(results: Bundle?) {
            val best = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
            partial.visibility = View.GONE
            if (segmentPeak >= settings.minLevelDb) appendSegment(best)
            else if (best.isNotBlank()) status.text = "Zu leise – ignoriert: „${best.take(40)}“"
            when {
                listening -> listen()          // weiterdiktieren
                stopping -> finishSession()
            }
        }

        override fun onError(error: Int) {
            if (stopping) { finishSession(); return }
            if (!listening) return
            when (error) {
                SpeechRecognizer.ERROR_NO_MATCH,
                SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> listen()
                SpeechRecognizer.ERROR_RECOGNIZER_BUSY,
                SpeechRecognizer.ERROR_CLIENT -> handler.postDelayed({
                    if (listening) { createRecognizer(); listen() }
                }, 300)
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                    listening = false; finishSession(); toast(getString(R.string.mic_denied))
                }
                else -> {
                    listening = false
                    finishSession()
                    status.text = "Spracherkennung: Fehler $error (${errorText(error)})"
                }
            }
        }
    }

    private fun errorText(e: Int) = when (e) {
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "kein Netz"
        SpeechRecognizer.ERROR_AUDIO -> "Mikrofon"
        SpeechRecognizer.ERROR_SERVER -> "Server"
        12, 13 -> "Sprache nicht unterstützt – Sprachpaket installieren"
        else -> "unbekannt"
    }

    // ---------------- KI-Korrektur ----------------

    private fun runAi() {
        if (aiRunning) return
        val raw = text.text.toString()
        if (raw.isBlank()) return
        val provider = settings.provider
        val key = settings.apiKey(provider)
        if (key.isBlank()) {
            status.text = getString(R.string.status_ai_off)
            showSettings(); return
        }
        aiRunning = true
        btnAi.isEnabled = false
        status.text = "${provider.label} korrigiert …"
        val model = settings.model(provider)
        val region = settings.langdockRegion
        Thread {
            val result = runCatching { AiClient.correct(provider, key, model, region, raw) }
            runOnUiThread {
                aiRunning = false
                btnAi.isEnabled = true
                result.onSuccess { corrected ->
                    if (corrected.isNotBlank() && text.text.toString() == raw) {
                        swapText = raw
                        showingOriginal = false
                        text.setText(corrected)
                        text.setSelection(corrected.length)
                        settings.draft = corrected
                        btnOriginal.isEnabled = true
                        btnOriginal.text = getString(R.string.btn_original)
                        status.text = "Korrigiert mit ${provider.label}"
                    } else updateStatusIdle()
                }.onFailure { status.text = it.message ?: "KI-Fehler" }
            }
        }.start()
    }

    private fun toggleOriginal() {
        val other = swapText ?: return
        swapText = text.text.toString()
        text.setText(other)
        text.setSelection(other.length)
        showingOriginal = !showingOriginal
        btnOriginal.text = if (showingOriginal) "Korrigiert" else getString(R.string.btn_original)
    }

    // ---------------- Teilen & Co. ----------------

    private fun shareText() {
        val t = text.text.toString().trim()
        if (t.isEmpty()) return
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, t)
        }
        startActivity(Intent.createChooser(send, getString(R.string.btn_share)))
    }

    private fun copyText() {
        val t = text.text.toString().trim()
        if (t.isEmpty()) return
        val cm = getSystemService(ClipboardManager::class.java)
        cm.setPrimaryClip(ClipData.newPlainText("Diktat", t))
        toast(getString(R.string.copied))
    }

    private fun clearText() {
        val old = text.text.toString()
        if (old.isEmpty()) return
        text.setText("")
        settings.draft = ""
        swapText = null
        btnOriginal.isEnabled = false
        Snackbar.make(findViewById(R.id.root), "Text geleert", Snackbar.LENGTH_LONG)
            .setAction("Rückgängig") { text.setText(old); text.setSelection(old.length) }
            .show()
    }

    private fun showSettings() {
        val v = layoutInflater.inflate(R.layout.dialog_settings, null)
        val providerView = v.findViewById<MaterialAutoCompleteTextView>(R.id.provider)
        val apiKey = v.findViewById<TextInputEditText>(R.id.apiKey)
        val model = v.findViewById<TextInputEditText>(R.id.model)
        val regionLayout = v.findViewById<View>(R.id.regionLayout)
        val region = v.findViewById<TextInputEditText>(R.id.region)
        val language = v.findViewById<TextInputEditText>(R.id.language)
        val autoAi = v.findViewById<MaterialSwitch>(R.id.autoAi)
        val spokenPunct = v.findViewById<MaterialSwitch>(R.id.spokenPunct)
        val dropFillers = v.findViewById<MaterialSwitch>(R.id.dropFillers)
        val sensitivity = v.findViewById<Slider>(R.id.sensitivity)
        sensitivity.value = settings.sensitivity.toFloat()

        // Zwischenspeicher je Anbieter, damit beim Umschalten nichts verloren geht
        val keys = Provider.entries.associateWith { settings.apiKey(it) }.toMutableMap()
        val models = Provider.entries.associateWith { settings.model(it) }.toMutableMap()
        var current = settings.provider

        fun show(p: Provider) {
            apiKey.setText(keys[p]); model.setText(models[p])
            regionLayout.visibility = if (p == Provider.LANGDOCK) View.VISIBLE else View.GONE
        }
        providerView.setSimpleItems(Provider.entries.map { it.label }.toTypedArray())
        providerView.setText(current.label, false)
        providerView.setOnItemClickListener { _, _, pos, _ ->
            keys[current] = apiKey.text.toString(); models[current] = model.text.toString()
            current = Provider.entries[pos]
            show(current)
        }
        show(current)
        region.setText(settings.langdockRegion)
        language.setText(settings.language)
        autoAi.isChecked = settings.autoAi
        spokenPunct.isChecked = settings.spokenPunct
        dropFillers.isChecked = settings.dropFillers

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.settings)
            .setView(v)
            .setPositiveButton(R.string.save) { _, _ ->
                keys[current] = apiKey.text.toString(); models[current] = model.text.toString()
                Provider.entries.forEach {
                    settings.setApiKey(it, keys[it].orEmpty())
                    settings.setModel(it, models[it].orEmpty())
                }
                settings.provider = current
                settings.langdockRegion = region.text.toString()
                settings.language = language.text.toString()
                settings.autoAi = autoAi.isChecked
                settings.spokenPunct = spokenPunct.isChecked
                settings.dropFillers = dropFillers.isChecked
                settings.sensitivity = sensitivity.value.toInt()
                updateStatusIdle()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun updateStatusIdle() {
        status.text = if (settings.activeKey.isBlank()) getString(R.string.status_ai_off)
        else "Bereit · KI: ${settings.provider.label}"
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
}
