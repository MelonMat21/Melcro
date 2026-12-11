package com.example.melcro

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CardsTest {
    @Test
    fun misreadNamesAreStillRecognised() {
        assertEquals("Giant Slayer", matchName("Giant Stayer", DEFAULT_CARDS))
        assertEquals("Killer Instinct", matchName("Kitter Instinct", DEFAULT_CARDS))
        assertEquals("Second Wind", matchName("SECOND  WlND", DEFAULT_CARDS))
        assertEquals("Mend", matchName("Mend.", DEFAULT_CARDS))
    }

    @Test
    fun similarNamesAreKeptApart() {
        for (card in DEFAULT_CARDS) assertEquals(card, matchName(card, DEFAULT_CARDS))
    }

    @Test
    fun otherTextIsNotACard() {
        for (text in listOf("", "x", "Curse King", "UNLOCK THE SUMMON", "Section")) assertNull(matchName(text, DEFAULT_CARDS))
        assertNull(matchName("Overxxxx", DEFAULT_CARDS))
    }
}
