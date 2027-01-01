package com.sportspilot.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PaperSettlementPolicyTest {
    @Test fun winningReturnIncludesStakeAndProfit() {
        assertEquals(25.0, PaperSettlementPolicy.expectedGrossReturn("won", 10.0, 2.5)!!, 1e-9)
    }

    @Test fun losingReturnIsZero() {
        assertEquals(0.0, PaperSettlementPolicy.expectedGrossReturn("lost", 10.0, 2.5)!!, 1e-9)
    }

    @Test fun voidAndPushReturnStake() {
        assertEquals(10.0, PaperSettlementPolicy.expectedGrossReturn("void", 10.0, 2.5)!!, 1e-9)
        assertEquals(10.0, PaperSettlementPolicy.expectedGrossReturn("push", 10.0, 2.5)!!, 1e-9)
    }

    @Test fun rejectsUnsupportedOutcomeAndInvalidInputs() {
        assertNull(PaperSettlementPolicy.expectedGrossReturn("cashout", 10.0, 2.5))
        assertNull(PaperSettlementPolicy.expectedGrossReturn("won", 0.0, 2.5))
        assertNull(PaperSettlementPolicy.expectedGrossReturn("won", 10.0, 1.0))
        assertNull(PaperSettlementPolicy.expectedGrossReturn("won", Double.NaN, 2.0))
        assertNull(PaperSettlementPolicy.expectedGrossReturn("won", Double.MAX_VALUE, 2.0))
    }
}
