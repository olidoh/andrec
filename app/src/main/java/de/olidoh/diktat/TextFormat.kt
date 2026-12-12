package de.olidoh.diktat

/**
 * Wandelt Text zwischen Markdown und schlichtem Text um – ohne Internet.
 * Schlicht: Überschriften stehen als eigene, kurze Zeile ohne Satzzeichen, Listen mit „• “.
 */
object TextFormat {

    private val heading = Regex("^#{1,6}\\s+(.*?)\\s*#*\\s*$")
    private val bullet = Regex("^(\\s*)[-*+]\\s+")
    private val plainBullet = Regex("^(\\s*)[•–]\\s+")

    /** Anrede- und Grußzeilen sind nie Überschriften */
    private val greeting = Regex(
        "^(hallo|hi|hey|moin|servus|liebe[rs]?|sehr geehrte[rs]?|guten (morgen|tag|abend)|" +
            "viele grüße|liebe grüße|beste grüße|freundliche grüße|mit freundlichen grüßen|grüße|gruß|lg|vg|bis (bald|dann|morgen))\\b",
        RegexOption.IGNORE_CASE
    )

    fun isMarkdown(text: String): Boolean =
        text.lines().any { heading.matches(it) || bullet.containsMatchIn(it) } ||
            Regex("\\*\\*[^*]+\\*\\*").containsMatchIn(text)

    fun toPlain(md: String): String = md.lines().joinToString("\n") { line ->
        var l = line
        heading.matchEntire(l)?.let { l = it.groupValues[1] }
        l = l.replace(bullet, "$1• ")
        l = l.replace(Regex("\\*\\*(.+?)\\*\\*"), "$1")
            .replace(Regex("__(.+?)__"), "$1")
            .replace(Regex("(?<![*\\w])\\*(?!\\s)(.+?)(?<!\\s)\\*(?![*\\w])"), "$1")
        l
    }.trimEnd()

    fun toMarkdown(plain: String): String {
        val lines = plain.lines()
        val out = StringBuilder()
        var firstHeading = true
        for ((i, raw) in lines.withIndex()) {
            val line = raw.trimEnd()
            val prevBlank = i == 0 || lines[i - 1].isBlank()
            val next = lines.getOrNull(i + 1)
            val nextIsText = next != null && next.isNotBlank() ||
                (next != null && next.isBlank() && lines.getOrNull(i + 2)?.isNotBlank() == true)
            val looksLikeHeading = line.isNotBlank() && prevBlank && nextIsText &&
                line.length <= 60 && line.last() !in ".,;:!?…" && !plainBullet.containsMatchIn(line) &&
                line.split(" ").size <= 8 && !heading.matches(line) && !greeting.containsMatchIn(line)
            val converted = when {
                looksLikeHeading -> {
                    val prefix = if (firstHeading && i == 0) "# " else "## "
                    firstHeading = false
                    prefix + line
                }
                else -> line.replace(plainBullet, "$1- ")
            }
            out.append(converted)
            if (i < lines.lastIndex) out.append('\n')
        }
        // Überschrift braucht eine Leerzeile danach
        return out.toString().replace(Regex("(?m)^(#{1,6} .+)\\n(?!\\n)"), "$1\n\n").trimEnd()
    }
}
