package com.sportspilot.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OddsReferenceIdentityTest {
    @Test
    fun normalizesAccentsAndPunctuationWithoutFuzzyMatching() {
        assertEquals(
            OddsReferenceIdentity.normalized("Atlético-Madrid"),
            OddsReferenceIdentity.normalized("Atletico Madrid")
        )
        assertNull(OddsReferenceIdentity.selection("Madrid FC", "Atlético Madrid", "Real Madrid"))
    }

    @Test
    fun mapsOnlyKnownOneXTwoOutcomes() {
        assertEquals("home", OddsReferenceIdentity.selection("Atlético Madrid", "Atletico Madrid", "Real Madrid"))
        assertEquals("draw", OddsReferenceIdentity.selection("Empate", "Atletico Madrid", "Real Madrid"))
        assertEquals("away", OddsReferenceIdentity.selection("Real Madrid", "Atletico Madrid", "Real Madrid"))
        assertNull(OddsReferenceIdentity.selection("Both teams to score", "Atletico Madrid", "Real Madrid"))
    }
}
