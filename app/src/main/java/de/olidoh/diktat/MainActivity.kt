package de.olidoh.diktat

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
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
    private lateinit var btnMarkdown: MaterialButton

    private val handler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var listening = false          // Nutzer will diktieren
    private var stopping = false           // Stopp gedrückt, warte auf letztes Ergebnis
    private var aiRunning = false
    private var segmentPeak = -100f        // lautester Pegel im aktuellen Satz
    private var rmsSeen = false            // manche Geräte melden gar keinen Pegel
    private var lastPartial = ""           // Rettungsanker, falls das Endergebnis leer/kürzer ist

    // Cloud-Transkription (hohe Qualität)
    private var cloudRecorder: CloudRecorder? = null
    private val sttExecutor = java.util.concurrent.Executors.newSingleThreadExecutor()
    private val pendingChunks = java.util.concurrent.atomic.AtomicInteger(0)
    private var cloudSession = false
    private var fileSession = false
    private var fileRecorder: FileRecorder? = null
    private var recordFile: java.io.File? = null
    private var recordStart = 0L
    private var transcribing = false
    private val timerTick = object : Runnable {
        override fun run() {
            if (!listening || !fileSession) return
            val sec = (System.currentTimeMillis() - recordStart) / 1000
            status.text = "Aufnahme läuft · %d:%02d · Transkription nach dem Stopp".format(sec / 60, sec % 60)
            handler.postDelayed(this, 1000)
        }
    }
    private lateinit var level: LevelMeterView
    private var beforeLastSegment: String? = null
    private var sessionStartText = ""
    private var swapText: String? = null   // Gegenstück für „Original“/„KI“ umschalten
    private var showingOriginal = false

    private var afterPermission: (() -> Unit)? = null
    private val micPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        val action = afterPermission
        afterPermission = null
        if (ok) action?.invoke() else toast(getString(R.string.mic_denied))
    }

    private fun hasMic() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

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
        findViewById<MaterialButton>(R.id.btnStructure).setOnClickListener { runAi(AiClient.Mode.STRUCTURE) }
        btnMarkdown = findViewById(R.id.btnMarkdown)
        btnMarkdown.isChecked = settings.markdown
        btnMarkdown.addOnCheckedChangeListener { _, checked -> setMarkdown(checked) }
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
        offerPendingRecording("Nicht transkribierte Aufnahme vorhanden")
    }

    override fun onPause() {
        super.onPause()
        settings.draft = text.text.toString()
        if (listening) stopDictation()
    }

    override fun onDestroy() {
        super.onDestroy()
        cloudRecorder?.stop()
        sttExecutor.shutdown()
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
        if (hasMic()) startDictation() else {
            afterPermission = { startDictation() }
            micPermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun startDictation() {
        if (transcribing) { toast("Die letzte Aufnahme wird noch transkribiert …"); return }
        val openAiKey = settings.apiKey(Provider.OPENAI)
        val mode = settings.sttMode
        fileSession = mode == SttMode.CLOUD_AFTER && openAiKey.isNotBlank()
        cloudSession = mode == SttMode.CLOUD_LIVE && openAiKey.isNotBlank()
        if (fileSession) { startFileRecording(); return }
        if (!cloudSession && !SpeechRecognizer.isRecognitionAvailable(this)) {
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
        level.reset()
        level.visibility = View.VISIBLE
        if (cloudSession) {
            status.text = "Aufnahme läuft – Text erscheint nach jeder Sprechpause (OpenAI)"
            startCloud(openAiKey)
        } else {
            if (mode != SttMode.ANDROID) status.text = "OpenAI-Modus braucht einen ChatGPT-Schlüssel – nutze Android-Erkennung"
            createRecognizer()
            listen()
        }
    }

    // ---------------- Erst aufnehmen, dann transkribieren ----------------

    private fun recordingsDir() = java.io.File(filesDir, "aufnahmen").apply { mkdirs() }

    private fun startFileRecording() {
        listening = true
        stopping = false
        showingOriginal = false
        swapText = null
        btnOriginal.isEnabled = false
        sessionStartText = text.text.toString()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        btnMic.setIconResource(R.drawable.ic_stop)
        btnMic.text = getString(R.string.btn_stop)
        level.reset()
        level.thresholdDb = -100f
        level.visibility = View.VISIBLE
        val f = java.io.File(recordingsDir(), "aufnahme-${System.currentTimeMillis()}.pcm")
        recordFile = f
        recordStart = System.currentTimeMillis()
        fileRecorder = FileRecorder(
            f,
            onLevel = { db -> runOnUiThread { level.levelDb = meterDb(db) } },
            onError = { msg -> runOnUiThread { status.text = msg; if (listening) stopDictation() } },
        ).also { it.start() }
        handler.post(timerTick)
    }

    private fun stopFileRecording() {
        val rec = fileRecorder
        fileRecorder = null
        status.text = "Aufnahme wird gespeichert …"
        Thread {
            rec?.stop()
            runOnUiThread {
                stopping = false
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                btnMic.setIconResource(R.drawable.ic_mic)
                btnMic.text = getString(R.string.btn_dictate)
                level.visibility = View.GONE
                recordFile?.let { f ->
                    if (f.length() < FileRecorder.RATE) { f.delete(); updateStatusIdle() }   // < 0,5 s
                    else { settings.pendingRecording = f.absolutePath; transcribeRecording(f) }
                }
            }
        }.start()
    }

    /** Ganze Aufnahme transkribieren; danach Sprachbefehle/Füllwörter anwenden und ggf. KI-Korrektur. */
    private fun transcribeRecording(f: java.io.File) {
        val key = settings.apiKey(Provider.OPENAI)
        if (key.isBlank()) { status.text = "Für die Transkription einen ChatGPT-Schlüssel eintragen"; return }
        transcribing = true
        btnMic.isEnabled = false
        val startText = text.text.toString()
        sessionStartText = startText
        beforeLastSegment = null
        val model = settings.sttModel
        val language = settings.language
        Thread {
            val result = runCatching {
                RecordingTranscriber.transcribe(f, key, model, language, startText,
                    onProgress = { i, n -> runOnUiThread {
                        status.text = if (n > 1) "Transkribiere Teil $i von $n …" else "Transkribiere die Aufnahme …"
                    } },
                    onPiece = { t -> runOnUiThread { appendSegment(t) } })
            }
            runOnUiThread {
                transcribing = false
                btnMic.isEnabled = true
                result.onSuccess {
                    f.delete()
                    settings.pendingRecording = null
                    settings.draft = text.text.toString()
                    val changed = text.text.toString() != startText
                    if (changed && settings.autoAi && settings.activeKey.isNotBlank()) runAi() else updateStatusIdle()
                }.onFailure { e ->
                    status.text = "Transkription fehlgeschlagen: ${e.message}"
                    offerPendingRecording("Aufnahme ist gespeichert.")
                }
            }
        }.start()
    }

    private fun offerPendingRecording(msg: String) {
        val f = settings.pendingRecording?.let { java.io.File(it) }?.takeIf { it.exists() } ?: return
        val min = f.length() / 2 / FileRecorder.RATE / 60.0
        Snackbar.make(findViewById(R.id.root), "$msg (%.1f min)".format(min), Snackbar.LENGTH_INDEFINITE)
            .setAction("Transkribieren") { transcribeRecording(f) }
            .show()
    }

    /** dBFS (-60 … -10) auf die Skala des Pegelbalkens (-2 … 10) umrechnen */
    private fun meterDb(dbfs: Float) = (dbfs + 60f) / 50f * 12f - 2f

    private fun startCloud(key: String) {
        pendingChunks.set(0)
        val model = settings.sttModel
        val language = settings.language
        var context = text.text.toString()   // wird nur im Transkriptions-Thread fortgeschrieben
        val recorder = CloudRecorder(
            onLevel = { db -> runOnUiThread {
                level.thresholdDb = meterDb(settings.cloudThresholdDbfs)
                level.levelDb = meterDb(db)
            } },
            onChunk = { wav ->
                val nr = pendingChunks.incrementAndGet()
                runOnUiThread { if (listening) status.text = "Transkribiere … ($nr in Arbeit)" }
                sttExecutor.execute {
                    val result = runCatching { AiClient.transcribe(key, model, wav, language, context) }
                    result.onSuccess { t -> if (t.isNotBlank()) context += " $t" }
                    runOnUiThread {
                        result.onSuccess { t -> appendSegment(t) }
                            .onFailure { status.text = it.message ?: "Transkriptionsfehler" }
                        val left = pendingChunks.decrementAndGet()
                        when {
                            stopping && left == 0 -> finishSession()
                            listening && result.isSuccess -> status.text = "Aufnahme läuft – Text erscheint nach jeder Sprechpause (OpenAI)"
                        }
                    }
                }
            },
            speechThresholdDb = { settings.cloudThresholdDbfs },
            onError = { msg -> runOnUiThread { status.text = msg; if (listening) stopDictation() } },
        )
        cloudRecorder = recorder
        recorder.start()
    }

    private fun stopDictation() {
        if (!listening) return
        listening = false
        stopping = true
        if (fileSession) { stopFileRecording(); return }
        if (cloudSession) {
            status.text = "Letzter Abschnitt wird transkribiert …"
            val rec = cloudRecorder
            cloudRecorder = null
            Thread {
                rec?.stop()   // übergibt den letzten Abschnitt
                runOnUiThread { if (stopping && pendingChunks.get() == 0) finishSession() }
            }.start()
            handler.postDelayed({ if (stopping) finishSession() }, 90_000)
            return
        }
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
        resetSegment()
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, settings.language)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 2500L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 2000L)
            // Ab Android 13: automatische Zeichensetzung, wenn der Erkenner das kann
            putExtra("android.speech.extra.ENABLE_FORMATTING", "quality")
            // Ab Android 13: „segmentierte Sitzung“ – der Erkenner hört über Pausen hinweg weiter und
            // liefert Satz für Satz (onSegmentResults). Kein Neustart = keine verschluckten Wörter.
            // Erkenner, die das nicht können, ignorieren es; dann greift der Neustart in onResults.
            if (Build.VERSION.SDK_INT >= 33) {
                putExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION, RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 60L * 60 * 1000)
            }
        }
        recognizer?.startListening(intent)
    }

    private fun resetSegment() {
        segmentPeak = -100f
        rmsSeen = false
        lastPartial = ""
    }

    /** Pegelfilter: nur wenn der Nutzer ihn eingestellt hat UND das Gerät überhaupt Pegel meldet */
    private fun loudEnough() = !rmsSeen || segmentPeak >= settings.minLevelDb

    /** Endergebnis übernehmen; ist es leer oder kürzer als die letzte Vorschau, die Vorschau nehmen */
    private fun commitSegment(finalText: String) {
        val best = if (finalText.isBlank() || lastPartial.length > finalText.length + 3) lastPartial else finalText
        partial.visibility = View.GONE
        if (best.isNotBlank()) {
            if (loudEnough()) appendSegment(best)
            else status.text = "Zu leise – ignoriert: „${best.take(40)}“"
        }
        resetSegment()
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
            rmsSeen = true
            segmentPeak = maxOf(segmentPeak, rmsdB)
            level.thresholdDb = settings.minLevelDb
            level.levelDb = rmsdB
        }
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {}
        override fun onEvent(eventType: Int, params: Bundle?) {}

        override fun onPartialResults(partialResults: Bundle?) {
            val raw = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
            if (raw.isNotBlank()) lastPartial = raw
            val p = when {
                !loudEnough() -> ""   // zu leise: keine Vorschau
                settings.dropFillers -> VoiceCommands.removeFillers(raw)
                else -> raw
            }
            partial.text = p
            partial.visibility = if (p.isBlank()) View.GONE else View.VISIBLE
        }

        // Segmentierte Sitzung (Android 13+): ein Satz ist fertig, die Sitzung läuft weiter
        override fun onSegmentResults(segmentResults: Bundle) {
            commitSegment(segmentResults.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty())
        }

        override fun onEndOfSegmentedSession() {
            when {
                listening -> listen()
                stopping -> finishSession()
            }
        }

        override fun onResults(results: Bundle?) {
            commitSegment(results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty())
            when {
                listening -> listen()          // weiterdiktieren
                stopping -> finishSession()
            }
        }

        override fun onError(error: Int) {
            // Was bis zum Fehler schon erkannt war, nicht wegwerfen
            if (lastPartial.isNotBlank()) commitSegment("")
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

    /** Markdown an/aus: wandelt den aktuellen Text sofort um (auch den Text hinter „Original“). */
    private fun setMarkdown(on: Boolean) {
        if (settings.markdown == on) return
        settings.markdown = on
        fun conv(t: String) = if (on) TextFormat.toMarkdown(t) else TextFormat.toPlain(t)
        val cur = text.text.toString()
        val converted = conv(cur)
        if (converted != cur) { text.setText(converted); text.setSelection(converted.length) }
        swapText = swapText?.let { conv(it) }
        settings.draft = converted
        status.text = if (on) "Markdown: Überschriften mit #, Listen mit -" else "Schlichter Text: Überschriften als eigene Zeile"
    }

    private fun runAi(mode: AiClient.Mode = AiClient.Mode.CORRECT) {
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
        status.text = if (mode == AiClient.Mode.STRUCTURE) "${provider.label} bereitet auf …" else "${provider.label} korrigiert …"
        val model = settings.model(provider)
        val region = settings.langdockRegion
        Thread {
            val markdown = settings.markdown
            val result = runCatching {
                val out = AiClient.correct(provider, key, model, region, raw, mode)
                // Die KI liefert beim Aufbereiten Markdown; ohne Markdown-Modus in schlichten Text umwandeln
                if (mode == AiClient.Mode.STRUCTURE && !markdown) TextFormat.toPlain(out) else out
            }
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
                        status.text = if (mode == AiClient.Mode.STRUCTURE) "Aufbereitet mit ${provider.label}" else "Korrigiert mit ${provider.label}"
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
        if (listening) stopDictation()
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
        val sttModeView = v.findViewById<MaterialAutoCompleteTextView>(R.id.sttMode)
        val sttModel = v.findViewById<TextInputEditText>(R.id.sttModel)
        var sttMode = settings.sttMode
        sttModeView.setSimpleItems(SttMode.entries.map { it.label }.toTypedArray())
        sttModeView.setText(sttMode.label, false)
        sttModeView.setOnItemClickListener { _, _, pos, _ -> sttMode = SttMode.entries[pos] }
        sttModel.setText(settings.sttModel)
        val sensitivity = v.findViewById<Slider>(R.id.sensitivity)
        sensitivity.value = settings.sensitivity.toFloat()
        val testLevel = v.findViewById<LevelMeterView>(R.id.testLevel)
        val btnTest = v.findViewById<MaterialButton>(R.id.btnTest)
        val testResult = v.findViewById<TextView>(R.id.testResult)
        val tester = MicTester(testLevel, testResult, btnTest) { Settings.minLevelFor(sensitivity.value.toInt()) }
        testLevel.thresholdDb = Settings.minLevelFor(sensitivity.value.toInt())
        sensitivity.addOnChangeListener { _, value, _ -> testLevel.thresholdDb = Settings.minLevelFor(value.toInt()) }
        btnTest.setOnClickListener {
            when {
                tester.running -> tester.stop()
                hasMic() -> tester.start()
                else -> { afterPermission = { tester.start() }; micPermission.launch(Manifest.permission.RECORD_AUDIO) }
            }
        }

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
                settings.sttMode = sttMode
                settings.sttModel = sttModel.text.toString()
                if (sttMode != SttMode.ANDROID && settings.apiKey(Provider.OPENAI).isBlank())
                    toast("Für die hohe Qualität bitte beim Anbieter „ChatGPT (OpenAI)“ einen API-Schlüssel eintragen.")
                updateStatusIdle()
            }
            .setNegativeButton(R.string.cancel, null)
            .setOnDismissListener { tester.release() }
            .show()
    }

    /** Pegeltest im Einstellungsdialog: hört zu, zeigt Pegel und ob ein Satz übernommen würde. */
    private inner class MicTester(
        val meter: LevelMeterView,
        val result: TextView,
        val button: MaterialButton,
        val threshold: () -> Float,
    ) : RecognitionListener {
        var running = false
        private var rec: SpeechRecognizer? = null
        private var peak = -100f

        fun start() {
            if (!SpeechRecognizer.isRecognitionAvailable(this@MainActivity)) { result.text = getString(R.string.no_recognizer); return }
            running = true
            button.text = getString(R.string.test_stop)
            result.text = "Sprich jetzt …"
            rec?.destroy()
            rec = SpeechRecognizer.createSpeechRecognizer(this@MainActivity).apply { setRecognitionListener(this@MicTester) }
            listenOnce()
        }

        private fun listenOnce() {
            peak = -100f
            rec?.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, settings.language)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            })
        }

        fun stop() {
            running = false
            button.text = getString(R.string.test)
            rec?.cancel()
            meter.reset()
        }

        fun release() { stop(); rec?.destroy(); rec = null }

        override fun onRmsChanged(rmsdB: Float) { if (running) { peak = maxOf(peak, rmsdB); meter.levelDb = rmsdB } }
        override fun onPartialResults(b: Bundle?) {
            val p = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
            if (p.isNotBlank()) result.text = "… $p"
        }
        override fun onResults(b: Bundle?) {
            val t = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
            if (t.isNotBlank()) {
                result.text = if (peak >= threshold()) "✓ würde übernommen: „$t“" else "✗ zu leise, würde ignoriert: „$t“"
            }
            if (running) listenOnce()
        }
        override fun onError(error: Int) {
            if (!running) return
            when (error) {
                SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> listenOnce()
                SpeechRecognizer.ERROR_RECOGNIZER_BUSY, SpeechRecognizer.ERROR_CLIENT ->
                    handler.postDelayed({ if (running) start() }, 300)
                else -> { stop(); result.text = "Fehler $error (${errorText(error)})" }
            }
        }
        override fun onReadyForSpeech(p: Bundle?) {}
        override fun onBeginningOfSpeech() {}
        override fun onBufferReceived(b: ByteArray?) {}
        override fun onEndOfSpeech() {}
        override fun onEvent(t: Int, p: Bundle?) {}
    }

    private fun updateStatusIdle() {
        status.text = if (settings.activeKey.isBlank()) getString(R.string.status_ai_off)
        else "Bereit · KI: ${settings.provider.label}"
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
}
