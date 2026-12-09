package io.github.matheusghenriques.thedoor.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The onboarding category selections are persisted on every toggle (so an
 * activity recreation mid-flow never drops them), modeled here as the small
 * pure state they reduce to: three independent booleans plus the "at least one
 * category" rule the category page uses to enable Continue.
 */
class OnboardingCategoriesTest {

    @Test
    fun `canContinue requires at least one category`() {
        assertFalse(SelectionFlags().canContinue)
        assertTrue(SelectionFlags(adult = true).canContinue)
        assertTrue(SelectionFlags(social = true).canContinue)
        assertTrue(SelectionFlags(gambling = true).canContinue)
    }

    @Test
    fun `toggling flips exactly one category`() {
        var flags = SelectionFlags()
        flags = flags.toggleAdult()
        assertTrue(flags.adult)
        assertFalse(flags.social)
        assertFalse(flags.gambling)

        flags = flags.toggleSocial()
        assertTrue(flags.adult)
        assertTrue(flags.social)
        assertFalse(flags.gambling)

        flags = flags.toggleAdult()
        assertFalse(flags.adult)
        assertTrue(flags.social)
    }

    @Test
    fun `double toggle returns to the same selection`() {
        val original = SelectionFlags(social = true)
        val back = original.toggleAdult().toggleAdult()
        assertEquals(original, back)
        assertTrue(back.social)
    }

    private data class SelectionFlags(
        val adult: Boolean = false,
        val social: Boolean = false,
        val gambling: Boolean = false
    ) {
        val canContinue get() = adult || social || gambling

        fun toggleAdult() = copy(adult = !adult)

        fun toggleSocial() = copy(social = !social)

        fun toggleGambling() = copy(gambling = !gambling)
    }
}