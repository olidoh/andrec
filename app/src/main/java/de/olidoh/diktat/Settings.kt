package de.olidoh.diktat

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Einstellungen; der API-Schlüssel wird mit einem Android-Keystore-Schlüssel verschlüsselt abgelegt. */
enum class SttMode(val label: String) {
    ANDROID("Android-Erkennung (live, kostenlos)"),
    CLOUD_AFTER("Erst aufnehmen, dann transkribieren (OpenAI, beste Qualität)"),
    CLOUD_LIVE("Abschnittsweise nach Sprechpausen (OpenAI)"),
}

class Settings(context: Context) {

    private val prefs = context.getSharedPreferences("diktat", Context.MODE_PRIVATE)

    var provider: Provider
        get() = Provider.fromName(prefs.getString("provider", null))
        set(value) = prefs.edit().putString("provider", value.name).apply()

    fun apiKey(p: Provider): String =
        prefs.getString("key_enc_${p.name}", null)?.let { decrypt(it) } ?: ""

    fun setApiKey(p: Provider, value: String) =
        prefs.edit().putString("key_enc_${p.name}", if (value.isBlank()) null else encrypt(value.trim())).apply()

    fun model(p: Provider): String =
        prefs.getString("model_${p.name}", null).orEmpty().ifBlank { p.defaultModel }

    fun setModel(p: Provider, value: String) = prefs.edit().putString("model_${p.name}", value.trim()).apply()

    var langdockRegion: String
        get() = prefs.getString("langdock_region", "eu")!!.ifBlank { "eu" }
        set(value) = prefs.edit().putString("langdock_region", value.trim().lowercase()).apply()

    /** Schlüssel des aktuell gewählten Anbieters */
    val activeKey: String get() = apiKey(provider)

    var language: String
        get() = prefs.getString("language", "de-DE")!!.ifBlank { "de-DE" }
        set(value) = prefs.edit().putString("language", value.trim()).apply()

    var autoAi: Boolean
        get() = prefs.getBoolean("auto_ai", true)
        set(value) = prefs.edit().putBoolean("auto_ai", value).apply()

    var spokenPunct: Boolean
        get() = prefs.getBoolean("spoken_punct", false)
        set(value) = prefs.edit().putBoolean("spoken_punct", value).apply()

    var dropFillers: Boolean
        get() = prefs.getBoolean("drop_fillers", true)
        set(value) = prefs.edit().putBoolean("drop_fillers", value).apply()

    /** Mikrofon-Empfindlichkeit 0–100: hoch = auch leise Sprache, niedrig = Hintergrund wird ignoriert */
    var sensitivity: Int
        get() = prefs.getInt("sensitivity", 100)
        set(value) = prefs.edit().putInt("sensitivity", value.coerceIn(0, 100)).apply()

    /** Mindestpegel (dB laut Spracherkennung), den ein Satz erreichen muss, damit er übernommen wird */
    val minLevelDb: Float
        get() = minLevelFor(sensitivity)

    companion object Levels {
        fun minLevelFor(sens: Int): Float = if (sens >= 95) -100f else 6f - sens * 0.08f
        private const val ALIAS = "diktat_api_key"
    }

    /** Text als Markdown anzeigen/teilen (sonst schlichte Überschriften und „•“-Listen) */
    var markdown: Boolean
        get() = prefs.getBoolean("markdown", false)
        set(value) = prefs.edit().putBoolean("markdown", value).apply()

    /** Art der Spracherkennung */
    var sttMode: SttMode
        get() = prefs.getString("stt_mode", null)?.let { n -> SttMode.entries.firstOrNull { it.name == n } }
            ?: if (prefs.getBoolean("cloud_stt", false)) SttMode.CLOUD_LIVE else SttMode.ANDROID
        set(value) = prefs.edit().putString("stt_mode", value.name).apply()

    /** Pfad einer Aufnahme, deren Transkription noch aussteht (z. B. kein Netz) */
    var pendingRecording: String?
        get() = prefs.getString("pending_recording", null)
        set(value) = prefs.edit().putString("pending_recording", value).apply()

    var sttModel: String
        get() = prefs.getString("stt_model", null).orEmpty().ifBlank { "gpt-4o-transcribe" }
        set(value) = prefs.edit().putString("stt_model", value.trim()).apply()

    /** Sprach-Schwelle für die Cloud-Aufnahme in dBFS (Empfindlichkeit 100 = -55, 0 = -25) */
    val cloudThresholdDbfs: Float
        get() = -25f - sensitivity * 0.3f

    var draft: String
        get() = prefs.getString("draft", "")!!
        set(value) = prefs.edit().putString("draft", value).apply()

    // --- Keystore ---
    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build()
        )
        return gen.generateKey()
    }

    private fun encrypt(plain: String): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key())
        val out = c.iv + c.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(out, Base64.NO_WRAP)
    }

    private fun decrypt(enc: String): String? = try {
        val data = Base64.decode(enc, Base64.NO_WRAP)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, data, 0, 12))
        String(c.doFinal(data, 12, data.size - 12), Charsets.UTF_8)
    } catch (e: Exception) {
        null
    }


}
