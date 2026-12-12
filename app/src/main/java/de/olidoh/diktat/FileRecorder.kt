package de.olidoh.diktat

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * „Erst aufnehmen, dann transkribieren“ (wie Plaud):
 * nimmt lückenlos als 16-kHz-Mono-PCM in eine Datei auf. Die Transkription läuft erst nach dem Stopp.
 */
class FileRecorder(
    private val file: File,
    private val onLevel: (Float) -> Unit,
    private val onError: (String) -> Unit,
) {
    companion object {
        const val RATE = 16_000
        private const val FRAME = 480 // 30 ms
    }

    @Volatile private var running = false
    private var thread: Thread? = null
    @Volatile var samples = 0L; private set

    @SuppressLint("MissingPermission")
    fun start() {
        running = true
        thread = Thread {
            val minBuf = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            fun open(src: Int) = AudioRecord(src, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, max(minBuf, FRAME * 2 * 16))
            var rec = open(MediaRecorder.AudioSource.VOICE_RECOGNITION)
            if (rec.state != AudioRecord.STATE_INITIALIZED) { rec.release(); rec = open(MediaRecorder.AudioSource.MIC) }
            if (rec.state != AudioRecord.STATE_INITIALIZED) {
                rec.release(); running = false; onError("Mikrofon konnte nicht geöffnet werden"); return@Thread
            }
            val frame = ShortArray(FRAME)
            val bytes = ByteArray(FRAME * 2)
            try {
                BufferedOutputStream(FileOutputStream(file), 64 * 1024).use { out ->
                    rec.startRecording()
                    while (running) {
                        val n = rec.read(frame, 0, FRAME)
                        if (n <= 0) continue
                        var sum = 0.0
                        for (i in 0 until n) {
                            val v = frame[i].toInt()
                            bytes[2 * i] = (v and 0xff).toByte(); bytes[2 * i + 1] = (v shr 8 and 0xff).toByte()
                            val f = v / 32768.0; sum += f * f
                        }
                        out.write(bytes, 0, n * 2)
                        samples += n
                        val rms = sqrt(sum / n)
                        onLevel(if (rms <= 1e-6) -90f else (20 * log10(rms)).toFloat())
                    }
                }
            } catch (e: Exception) {
                onError("Aufnahmefehler: ${e.message}")
            } finally {
                runCatching { rec.stop() }
                rec.release()
            }
        }.apply { name = "FileRecorder"; start() }
    }

    fun stop() {
        running = false
        thread?.join(3000)
        thread = null
    }
}

/** Zerlegt eine PCM-Aufnahme in Stücke (≤ 4 min, geschnitten an der leisesten Stelle) und transkribiert sie nacheinander. */
object RecordingTranscriber {
    private const val RATE = FileRecorder.RATE
    private const val MAX_SEC = 240
    private const val SEARCH_SEC = 60   // in den letzten 60 s des Fensters die leiseste Stelle suchen
    private const val FRAME = 480

    fun pieceCount(file: File): Int {
        val sec = file.length() / 2 / RATE
        return max(1, ((sec + MAX_SEC - 1) / MAX_SEC).toInt())
    }

    /**
     * @param onPiece wird für jedes Stück mit dessen Text aufgerufen (in Reihenfolge)
     * @param onProgress (aktuelles Stück, geschätzte Gesamtzahl)
     */
    fun transcribe(
        file: File, apiKey: String, model: String, language: String, startContext: String,
        onProgress: (Int, Int) -> Unit, onPiece: (String) -> Unit,
    ) {
        val total = pieceCount(file)
        var context = startContext
        RandomAccessFile(file, "r").use { raf ->
            val totalSamples = raf.length() / 2
            var offset = 0L
            var nr = 0
            while (offset < totalSamples) {
                val remaining = totalSamples - offset
                val windowLen = min(remaining, (MAX_SEC * RATE).toLong()).toInt()
                val pcm = readShorts(raf, offset, windowLen)
                val cut = if (remaining > MAX_SEC * RATE) quietestCut(pcm) else pcm.size
                val piece = pcm.copyOf(cut)
                offset += cut
                nr++
                onProgress(nr, max(total, nr))
                if (isSilent(piece)) continue
                normalize(piece)
                val text = AiClient.transcribe(apiKey, model, toWav(piece), language, context)
                if (text.isNotBlank()) { context += " $text"; onPiece(text) }
            }
        }
    }

    private fun readShorts(raf: RandomAccessFile, offsetSamples: Long, count: Int): ShortArray {
        val bytes = ByteArray(count * 2)
        raf.seek(offsetSamples * 2)
        raf.readFully(bytes)
        return ShortArray(count) { i -> ((bytes[2 * i].toInt() and 0xff) or (bytes[2 * i + 1].toInt() shl 8)).toShort() }
    }

    private fun frameEnergy(pcm: ShortArray, start: Int): Double {
        var sum = 0.0
        for (i in start until min(start + FRAME, pcm.size)) { val v = pcm[i].toDouble(); sum += v * v }
        return sum
    }

    /** Leiseste 30-ms-Stelle in den letzten SEARCH_SEC Sekunden – dort wird geschnitten, nicht mitten im Wort. */
    private fun quietestCut(pcm: ShortArray): Int {
        var best = pcm.size; var bestE = Double.MAX_VALUE
        var i = pcm.size - SEARCH_SEC * RATE
        while (i + FRAME <= pcm.size) {
            val e = frameEnergy(pcm, i)
            if (e < bestE) { bestE = e; best = i + FRAME / 2 }
            i += FRAME
        }
        return best
    }

    private fun isSilent(pcm: ShortArray): Boolean {
        if (pcm.size < RATE / 2) return true
        var peak = 0
        for (s in pcm) peak = max(peak, abs(s.toInt()))
        return peak < 300 // ~ -40 dBFS: nur Rauschen
    }

    /** Pegelausgleich: leise Aufnahmen anheben (max. 8-fach), ohne zu übersteuern. Maßstab: 99,9 %-Spitze statt Einzelknacker. */
    private fun normalize(pcm: ShortArray) {
        val hist = IntArray(32769)
        for (s in pcm) hist[min(32768, abs(s.toInt()))]++
        var acc = 0; var p = 32768
        val limit = pcm.size / 1000
        while (p > 0 && acc + hist[p] <= limit) { acc += hist[p]; p-- }
        val gain = min(8f, 0.85f * 32767f / max(p, 1))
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
}
