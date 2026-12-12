package de.olidoh.diktat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TextFormatTest {
    private val md = """# Projekt Diktat

Die App wandelt Sprache in Text um.

## Nächste Schritte

- Logo prüfen
- **Intune** einrichten"""

    private val plain = """Projekt Diktat

Die App wandelt Sprache in Text um.

Nächste Schritte

• Logo prüfen
• Intune einrichten"""

    @Test fun mdToPlain() = assertEquals(plain, TextFormat.toPlain(md))
    @Test fun plainToMd() = assertEquals(md.replace("**Intune**", "Intune"), TextFormat.toMarkdown(plain))
    @Test fun roundTrip() = assertEquals(plain, TextFormat.toPlain(TextFormat.toMarkdown(plain)))
    @Test fun detect() { assertTrue(TextFormat.isMarkdown(md)); assertFalse(TextFormat.isMarkdown(plain)) }

    @Test fun greetingNotHeading() {
        val msg = "Hallo Peter\n\nwir treffen uns morgen um acht.\n\nViele Grüße\nOliver"
        assertEquals(msg, TextFormat.toMarkdown(msg))
    }

    @Test fun sentenceNotHeading() {
        val t = "Das ist ein Satz.\n\nNoch einer."
        assertEquals(t, TextFormat.toMarkdown(t))
    }
}
