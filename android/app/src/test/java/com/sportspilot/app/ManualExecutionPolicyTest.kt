package com.sportspilot.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ManualExecutionPolicyTest {
    @Test fun rejectsAcceptedOddsBelowMinimum() {
        assertEquals(
            "accepted_price_below_minimum",
            ManualExecutionPolicy.evaluate(0.55, 2.0, 1.95, 1.90, 10.0, 10.0, 0.0)
        )
    }

    @Test fun rejectsMinimumOddsBelowRequiredEdgeFloor() {
        assertEquals(
            "minimum_price_below_edge_floor",
            ManualExecutionPolicy.evaluate(0.55, 2.0, 1.80, 2.0, 10.0, 10.0, 0.0)
        )
    }

    @Test fun rejectsStakeAboveRiskAuthorization() {
        assertEquals(
            "accepted_stake_exceeds_risk_authorization",
            ManualExecutionPolicy.evaluate(0.55, 2.0, 1.95, 2.0, 10.0, 10.01, 0.0)
        )
    }

    @Test fun derivesMinimumOddsFromConservativeProbabilityAndEdgeFloor() {
        assertEquals(1.8545454545, ManualExecutionPolicy.minimumOdds(0.55), 1e-9)
    }

    @Test fun computesNetEvAtAcceptedPrice() {
        assertEquals(0.10, ManualExecutionPolicy.netEv(0.55, 2.0, 0.0), 1e-12)
        assertEquals(0.045, ManualExecutionPolicy.netEv(0.55, 2.0, 0.1), 1e-12)
    }

    @Test fun acceptsValidExecution() {
        assertNull(ManualExecutionPolicy.evaluate(0.55, 2.0, 1.95, 2.05, 8.0, 7.5, 0.0))
    }

    @Test fun settlementReturnsAreCorrect() {
        assertEquals(20.5, ManualExecutionPolicy.grossReturn("won", 10.0, 2.05)!!, 1e-12)
        assertEquals(0.0, ManualExecutionPolicy.grossReturn("lost", 10.0, 2.05)!!, 1e-12)
        assertEquals(10.0, ManualExecutionPolicy.grossReturn("void", 10.0, 2.05)!!, 1e-12)
        assertEquals(19.45, ManualExecutionPolicy.grossReturn("won", 10.0, 2.05, 0.1)!!, 1e-12)
    }
}
