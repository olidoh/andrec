package de.olidoh.diktat

/**
 * Setzt erkannte Sprachsegmente an den bisherigen Text an und führt dabei
 * gesprochene Korrekturbefehle sofort aus – ganz ohne Internet.
 */
object VoiceCommands {

    private sealed class Cmd {
        object DeleteWord : Cmd()
        object DeleteSentence : Cmd()
        object Strike : Cmd()
        data class Insert(val s: String) : Cmd()
    }

    private val baseCommands: List<Pair<String, Cmd>> = listOf(
        "lösch das letzte wort" to Cmd.DeleteWord,
        "lösche das letzte wort" to Cmd.DeleteWord,
        "letztes wort löschen" to Cmd.DeleteWord,
        "letztes wort weg" to Cmd.DeleteWord,
        "lösch den letzten satz" to Cmd.DeleteSentence,
        "lösche den letzten satz" to Cmd.DeleteSentence,
        "letzten satz löschen" to Cmd.DeleteSentence,
        "streich das" to Cmd.Strike,
        "streiche das" to Cmd.Strike,
        "neuer absatz" to Cmd.Insert("\n\n"),
        "neue zeile" to Cmd.Insert("\n"),
    )

    private val punctCommands: List<Pair<String, Cmd>> = listOf(
        "ausrufezeichen" to Cmd.Insert("!"),
        "fragezeichen" to Cmd.Insert("?"),
        "doppelpunkt" to Cmd.Insert(":"),
        "semikolon" to Cmd.Insert(";"),
        "komma" to Cmd.Insert(","),
        "punkt" to Cmd.Insert("."),
    )

    /**
     * @param current         bisheriger Text
     * @param segment         neu erkanntes Segment
     * @param beforeLast      Text vor dem vorigen Segment (für „streich das“ am Segmentanfang)
     * @param spokenPunct     ausgesprochene Satzzeichen umwandeln
     * @param dropFillers     Füllwörter (äh, ähm, hm …) sofort entfernen
     */
    fun apply(
        current: String,
        rawSegment: String,
        beforeLast: String?,
        spokenPunct: Boolean,
        dropFillers: Boolean = true,
    ): String {
        val segment = if (dropFillers) removeFillers(rawSegment) else rawSegment
        val commands = (baseCommands + if (spokenPunct) punctCommands else emptyList())
            .sortedByDescending { it.first.length }
        val pattern = Regex(
            "(?<![\\p{L}])(" + commands.joinToString("|") { Regex.escape(it.first) } + ")(?![\\p{L}])",
            RegexOption.IGNORE_CASE
        )

        var text = current
        val segmentStart = current
        var pos = 0
        var wroteSomethingInSegment = false

        for (m in pattern.findAll(segment)) {
            val before = segment.substring(pos, m.range.first)
            if (before.isNotBlank()) {
                text = appendWords(text, before)
                wroteSomethingInSegment = true
            }
            val key = m.value.lowercase()
            val cmd = commands.first { it.first == key }.second
            text = when (cmd) {
                Cmd.DeleteWord -> deleteLastWord(text)
                Cmd.DeleteSentence -> deleteLastSentence(text)
                Cmd.Strike -> if (wroteSomethingInSegment) segmentStart else (beforeLast ?: deleteLastSentence(text))
                is Cmd.Insert -> insertSymbol(text, cmd.s)
            }
            pos = m.range.last + 1
        }
        val rest = segment.substring(pos)
        if (rest.isNotBlank()) text = appendWords(text, rest)
        return text
    }

    /**
     * Füllwörter: äh, ähh, ähm, öh, öhm, ehm, ähem, hm, hmm, hmhm (beliebig gedehnt, z. B. „ähhhm“).
     * Bewusst NICHT: „mhm“ (heißt „ja“), „eh“ („eh schon“), „na“, „also“ – das sind echte Wörter.
     */
    private val fillerRegex = Regex(
        "(?<![\\p{L}])(?:[äö]h+m*|eh+m+|ä+h*m+|ö+h*m+|ähem|h+m+(?:h+m+)?)(?![\\p{L}])[,.…]?",
        RegexOption.IGNORE_CASE
    )

    fun removeFillers(text: String): String {
        if (text.isBlank()) return text
        return text.replace(fillerRegex, " ")
            .replace(Regex("\\s+([,.!?;:])"), "$1")     // Leerraum vor Satzzeichen
            .replace(Regex("([,;:])\\s*(?=[,.!?;:])"), "") // doppelte Zeichen wie „, ,“ oder „,.“
            .replace(Regex("^[\\s,;:]+"), "")              // Komma am Anfang
            .replace(Regex("[ \\t]{2,}"), " ")
            .trim()
    }

    private fun appendWords(text: String, raw: String): String {
        var words = raw.trim().replace(Regex("\\s+"), " ").trimStart(',', '.', ' ')
        if (words.isEmpty()) return text
        if (needsCapital(text)) words = words.replaceFirstChar { it.uppercase() }
        return when {
            text.isEmpty() || text.endsWith("\n") -> text + words
            text.endsWith(" ") -> text + words
            else -> "$text $words"
        }
    }

    private fun needsCapital(text: String): Boolean {
        val t = text.trimEnd(' ')
        return t.isEmpty() || t.last() in ".!?\n"
    }

    private fun insertSymbol(text: String, symbol: String): String {
        if (symbol.startsWith("\n")) return text.trimEnd(' ') + symbol
        val t = text.trimEnd(' ').trimEnd(',', '.', ';', ':')
        return t + symbol
    }

    fun deleteLastWord(text: String): String =
        text.trimEnd().replace(Regex("[\\s]*[^\\s]+$"), "")

    fun deleteLastSentence(text: String): String {
        val t = text.trimEnd().trimEnd('.', '!', '?')
        val idx = t.indexOfLast { it in ".!?\n" }
        return if (idx < 0) "" else t.substring(0, idx + 1)
    }
}
