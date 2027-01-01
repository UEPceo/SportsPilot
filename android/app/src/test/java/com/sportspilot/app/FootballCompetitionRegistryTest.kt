package com.sportspilot.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FootballCompetitionRegistryTest {
    @Test fun registersSixPriorityLeaguesWithDistinctProviderKeys() {
        val leagues = FootballCompetitionRegistry.priority
        assertEquals(6, leagues.size)
        assertEquals(6, leagues.map { it.code }.distinct().size)
        assertEquals(6, leagues.map { it.oddsSportKey }.distinct().size)
        assertEquals("soccer_spain_la_liga", FootballCompetitionRegistry.get("PD").sportId)
        assertEquals("soccer_epl", FootballCompetitionRegistry.get("PL").sportId)
        assertEquals("BL1", FootballCompetitionRegistry.getBySportKey("soccer_germany_bundesliga").code)
    }

    @Test fun rejectsUnknownCompetitionsInsteadOfFallingBackToLaLiga() {
        try {
            FootballCompetitionRegistry.get("MLS")
            throw AssertionError("Expected unsupported competition")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message.orEmpty().contains("no habilitada"))
        }
    }
}
