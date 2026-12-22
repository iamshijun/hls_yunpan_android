package xyz.asitanokibou.player.core

import org.junit.Assert.assertEquals
import org.junit.Test
import xyz.asitanokibou.player.progress.PlayProgress

class FanCodeTest {

    @Test
    fun `trims surrounding whitespace and slashes`() {
        assertEquals("ABC-123", normalizeFanCodeInput("  /ABC-123/  "))
        assertEquals("ABC-123", normalizeFanCodeInput("///ABC-123///"))
    }

    @Test
    fun `converts fullwidth letters digits and punctuation to halfwidth`() {
        assertEquals("ABC-123", normalizeFanCodeInput("ＡＢＣ－１２３"))
        assertEquals("ABC_123", normalizeFanCodeInput("ＡＢＣ＿１２３"))
    }

    @Test
    fun `fullwidth spaces and slashes are normalized and trimmed`() {
        assertEquals("ABC-123", normalizeFanCodeInput("　/ＡＢＣ－１２３/　"))
    }

    @Test
    fun `keeps case and inner characters untouched`() {
        assertEquals("abc 123", normalizeFanCodeInput("  abc 123  "))
        assertEquals("AbC-123", normalizeFanCodeInput("AbC-123"))
    }

    @Test
    fun `recent fan codes take first six entries in given order`() {
        val entries = (1..8).map {
            PlayProgress(fanCode = "CODE-$it", positionMs = 0L, durationMs = 0L, updatedAt = 100L - it)
        }
        assertEquals(
            listOf("CODE-1", "CODE-2", "CODE-3", "CODE-4", "CODE-5", "CODE-6"),
            recentFanCodes(entries),
        )
        assertEquals(emptyList<String>(), recentFanCodes(emptyList()))
    }
}
