package io.github.matheusghenriques.thedoor.data

import org.junit.Assert.assertEquals
import org.junit.Test

class RecoveryPhraseTest {

    private val redirectPhrase = "Stay focused."

    @Test
    fun `commitment wins when enabled and non-blank`() {
        val recovery = RecoverySettings(
            commitmentText = "I want my evenings back.",
            commitmentDisplayEnabled = true
        )
        assertEquals("I want my evenings back.", resolveOverlayPhrase(redirectPhrase, recovery))
    }

    @Test
    fun `falls back to the redirect phrase when the commitment is disabled`() {
        val recovery = RecoverySettings(
            commitmentText = "I want my evenings back.",
            commitmentDisplayEnabled = false
        )
        assertEquals(redirectPhrase, resolveOverlayPhrase(redirectPhrase, recovery))
    }

    @Test
    fun `blank commitment with display enabled falls back to the redirect phrase`() {
        val recovery = RecoverySettings(commitmentText = "", commitmentDisplayEnabled = true)
        assertEquals(redirectPhrase, resolveOverlayPhrase(redirectPhrase, recovery))
    }

    @Test
    fun `blank commitment with display disabled falls back to the redirect phrase`() {
        val recovery = RecoverySettings(commitmentText = "   ", commitmentDisplayEnabled = false)
        assertEquals(redirectPhrase, resolveOverlayPhrase(redirectPhrase, recovery))
    }

    @Test
    fun `discreet flag does not change phrase resolution`() {
        val recovery = RecoverySettings(
            commitmentText = "I want my evenings back.",
            commitmentDisplayEnabled = true,
        )
        assertEquals("I want my evenings back.", resolveOverlayPhrase(redirectPhrase, recovery))
    }

    @Test
    fun `commitment text is returned verbatim`() {
        val text = "My own words, exactly as written."
        val recovery = RecoverySettings(commitmentText = text, commitmentDisplayEnabled = true)
        assertEquals(text, resolveOverlayPhrase(redirectPhrase, recovery))
    }

    @Test
    fun `default settings fall back to the redirect phrase`() {
        assertEquals(redirectPhrase, resolveOverlayPhrase(redirectPhrase, RecoverySettings()))
    }
}