package de.olidoh.diktat

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import java.io.ByteArrayOutputStream
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Nimmt durchgehend auf (keine Lücken) und schneidet bei Sprechpausen Abschnitte heraus.
 * Jeder Abschnitt wird auf einen gleichmäßigen Pegel angehoben (leise Sprache wird verstärkt)
 * und als WAV an [onChunk] übergeben. Reine Stille-Abschnitte werden verworfen.
 */
class CloudRecorder(
    /** Pegel in dBFS (-90 … 0) für die Anzeige */
    private val onLevel: (Float) -> Unit,
    /** fertiger Abschnitt als WAV-Bytes */
    private val onChunk: (ByteArray) -> Unit,
    /** Mindestpegel (dBFS), ab dem ein Abschnitt als Sprache gilt */
    private val speechThresholdDb: () -> Float,
    private val onError: (String) -> Unit = {},
) {
    companion object {
        const val RATE = 16_000
        private const val FRAME = 480                 // 30 ms
        private const val PAUSE_FRAMES = 27           // ~0,8 s Pause beendet einen Abschnitt …
        private const val MIN_FRAMES = 100            // … wenn er mindestens ~3 s lang ist
        private const val MAX_FRAMES = 1500           // spätestens nach ~45 s schneiden
        private const val TARGET_PEAK = 0.85f
        private const val MAX_GAIN = 8f
    }

    @Volatile private var running = false
    private var thread: Thread? = null

    @SuppressLint("MissingPermission") // Berechtigung prüft die Activity vorher
    fun start() {
        if (running) return
        running = true
        thread = Thread {
            val minBuf = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            fun open(src: Int) = AudioRecord(
                src, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, max(minBuf, FRAME * 2 * 8)
            )
            // VOICE_RECOGNITION liefert unbearbeiteten Ton; manche Geräte können das nicht → normales Mikrofon
            var rec = open(MediaRecorder.AudioSource.VOICE_RECOGNITION)
            if (rec.state != AudioRecord.STATE_INITIALIZED) { rec.release(); rec = open(MediaRecorder.AudioSource.MIC) }
            if (rec.state != AudioRecord.STATE_INITIALIZED) {
                rec.release(); running = false; onError("Mikrofon konnte nicht geöffnet werden"); return@Thread
            }
            val frame = ShortArray(FRAME)
            val chunk = ShortArrayBuilder()
            var silent = 0
            var frames = 0
            var peakDb = -90f
            var noiseFloor = -60f
            try {
                rec.startRecording()
                while (running) {
                    val n = rec.read(frame, 0, FRAME)
                    if (n <= 0) continue
                    val db = rmsDb(frame, n)
                    onLevel(db)
                    chunk.add(frame, n)
                    frames++
                    peakDb = max(peakDb, db)
                    // Grundrauschen langsam nachführen: fällt sofort, steigt nur langsam
                    noiseFloor = min(db, noiseFloor + 0.05f)
                    val speech = db >= max(speechThresholdDb(), noiseFloor + 10f)
                    silent = if (speech) 0 else silent + 1

                    val pauseCut = frames >= MIN_FRAMES && silent >= PAUSE_FRAMES
                    if (pauseCut || frames >= MAX_FRAMES) {
                        emit(chunk, peakDb)
                        chunk.clear(); frames = 0; silent = 0; peakDb = -90f
                    }
                }
                emit(chunk, peakDb) // Rest beim Stoppen
            } catch (e: Exception) {
                onError("Aufnahmefehler: ${e.message}")
            } finally {
                runCatching { rec.stop() }
                rec.release()
            }
        }.apply { name = "CloudRecorder"; start() }
    }

    /** Stoppt die Aufnahme; der letzte Abschnitt wird noch übergeben. Blockiert kurz. */
    fun stop() {
        running = false
        thread?.join(2000)
        thread = null
    }

    private fun emit(chunk: ShortArrayBuilder, peakDb: Float) {
        if (chunk.size < RATE / 2) return                 // < 0,5 s
        if (peakDb < speechThresholdDb() + 6f) return     // nur Stille/Rauschen
        val pcm = chunk.toArray()
        normalize(pcm)
        onChunk(toWav(pcm))
    }

    private fun rmsDb(buf: ShortArray, n: Int): Float {
        var sum = 0.0
        for (i in 0 until n) { val v = buf[i] / 32768.0; sum += v * v }
        val rms = sqrt(sum / n)
        return if (rms <= 1e-6) -90f else (20 * log10(rms)).toFloat().coerceAtLeast(-90f)
    }

    /** Automatische Pegelanpassung: leise Aufnahmen werden angehoben (max. 8-fach), laute nicht übersteuert. */
    private fun normalize(pcm: ShortArray) {
        var peak = 1
        for (s in pcm) peak = max(peak, abs(s.toInt()))
        val gain = min(MAX_GAIN, TARGET_PEAK * 32767f / peak)
        if (gain <= 1.05f) return
        for (i in pcm.indices) pcm[i] = (pcm[i] * gain).toInt().coerceIn(-32768, 32767).toShort()
    }

    private fun toWav(pcm: ShortArray): ByteArray {
        val data = pcm.size * 2
        val out = ByteArrayOutputStream(44 + data)
        fun i32(v: Int) { out.write(v and 0xff); out.write(v shr 8 and 0xff); out.write(v shr 16 and 0xff); out.write(v shr 24 and 0xff) }
        fun i16(v: Int) { out.write(v and 0xff); out.write(v shr 8 and 0xff) }
        out.write("RIFF".toByteArray()); i32(36 + data); out.write("WAVE".toByteArray())
        out.write("fmt ".toByteArray()); i32(16); i16(1); i16(1); i32(RATE); i32(RATE * 2); i16(2); i16(16)
        out.write("data".toByteArray()); i32(data)
        for (s in pcm) i16(s.toInt())
        return out.toByteArray()
    }

    private class ShortArrayBuilder {
        private var buf = ShortArray(RATE * 10)
        var size = 0; private set
        fun add(src: ShortArray, n: Int) {
            if (size + n > buf.size) buf = buf.copyOf(max(buf.size * 2, size + n))
            System.arraycopy(src, 0, buf, size, n); size += n
        }
        fun clear() { size = 0 }
        fun toArray() = buf.copyOf(size)
    }
}
