package io.github.matheusghenriques.thedoor

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

/**
 * The language mapping the Application applies at attach time. The system
 * branch is not asserted (it depends on the JVM's locale); everything else is.
 */
class LocaleControllerTest {

    @Test
    fun `pt maps to Brazilian Portuguese`() {
        assertEquals("pt-BR", localeForCode("pt").toLanguageTag())
    }

    @Test
    fun `en maps to US English`() {
        assertEquals("en-US", localeForCode("en").toLanguageTag())
    }

    @Test
    fun `system and unknown codes follow the device locale`() {
        assertEquals(Locale.getDefault(), localeForCode("system"))
        assertEquals(Locale.getDefault(), localeForCode("fr"))
        assertEquals(Locale.getDefault(), localeForCode(""))
    }

    @Test
    fun `mapping is stable`() {
        assertEquals(localeForCode("pt").toLanguageTag(), localeForCode("pt").toLanguageTag())
    }
}