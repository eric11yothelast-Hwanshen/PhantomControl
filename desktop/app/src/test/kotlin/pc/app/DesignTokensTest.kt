package pc.app

import kotlin.test.Test
import kotlin.test.assertEquals

class DesignTokensTest {

    @Test
    fun designTokensMatchSpecification() {
        assertEquals(16, PhantomDesignTokens.CARD_CORNER_DP)
        assertEquals(12, PhantomDesignTokens.SECTION_SPACING_DP)
        assertEquals(12, PhantomDesignTokens.BUTTON_CORNER_DP)
        assertEquals(0.98f, PhantomDesignTokens.PRESS_SCALE)
        assertEquals(0.85f, PhantomDesignTokens.SPRING_DAMPING_RATIO)
    }
}
