package de.olidoh.diktat

import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceCommandsTest {
    private fun a(cur: String, seg: String, prev: String? = null, p: Boolean = false) =
        VoiceCommands.apply(cur, seg, prev, p)

    @Test fun append() = assertEquals("Hallo Welt", a("", "hallo Welt"))
    @Test fun appendSecond() = assertEquals("Hallo Welt wie geht's", a("Hallo Welt", "wie geht's"))
    @Test fun capitalAfterPunct() = assertEquals("Hallo. Wie geht's", a("Hallo.", "wie geht's"))
    @Test fun deleteWord() = assertEquals("Wir treffen uns am", a("", "wir treffen uns am Dienstag lösche das letzte Wort"))
    @Test fun deleteWordThenGo() = assertEquals("Wir treffen uns am Mittwoch", a("", "wir treffen uns am Dienstag lösche das letzte Wort Mittwoch"))
    @Test fun deleteSentence() = assertEquals("Erster Satz.", a("Erster Satz. Zweiter Satz", "lösche den letzten Satz"))
    @Test fun strikeInSegment() = assertEquals("Hallo", a("Hallo", "das war falsch streich das"))
    @Test fun strikePrevSegment() = assertEquals("Hallo", a("Hallo falsch", "streich das", prev = "Hallo"))
    @Test fun paragraph() = assertEquals("Zeile eins\n\nZeile zwei", a("", "Zeile eins neuer Absatz Zeile zwei"))
    @Test fun punctOff() = assertEquals("Der Punkt ist", a("", "der Punkt ist"))
    @Test fun punctOn() = assertEquals("Hallo, wie geht's?", a("", "hallo Komma wie geht's Fragezeichen", p = true))
}
