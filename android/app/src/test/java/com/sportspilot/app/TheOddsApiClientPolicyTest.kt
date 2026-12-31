package com.sportspilot.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TheOddsApiClientPolicyTest {
    @Test
    fun rejectsBlankApiKey() {
        try {
            TheOddsApiClient(" ")
            throw AssertionError("Expected invalid API key")
        } catch (expected: IllegalArgumentException) {
            assertEquals("The Odds API key is required.", expected.message)
        }
    }

    @Test
    fun defaultCreditReserveIsFifty() {
        val client = TheOddsApiClient("test-key")
        assertEquals(50, client.creditReserveForTest())
    }

    @Test
    fun validatesSoccerLeagueKeyBeforeNetwork() {
        val client = TheOddsApiClient("test-key")
        try {
            kotlinx.coroutines.runBlocking { client.getPinnacle1x2("americanfootball_nfl") }
            throw AssertionError("Expected invalid league key")
        } catch (expected: IllegalArgumentException) {
            assertEquals("Invalid soccer sport key.", expected.message)
        }
    }
}