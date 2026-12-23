package com.cozyting.app

import org.junit.Assert.assertEquals
import org.junit.Test

class RelayRecoveryTest {
    @Test fun noCompetingSenderWhileTheLinkIsMissing() {
        for (time in listOf(0L,4000L,10000L,14999L))
            assertEquals(RelayRecovery.WAIT,RelayRecovery.next(time,"a",false,false,"",false))
        assertEquals(RelayRecovery.END,RelayRecovery.next(15000L,"a",false,false,"",false))
    }

    @Test fun reconnectNeedsAConfirmedMatchingMix() {
        assertEquals(RelayRecovery.END,RelayRecovery.next(1000L,"a",true,false,"b",false))
        assertEquals(RelayRecovery.END,RelayRecovery.next(1000L,"",true,false,"",false))
        assertEquals(RelayRecovery.REJOIN,RelayRecovery.next(6000L,"a",true,false,"a",false))
        assertEquals(RelayRecovery.WAIT,RelayRecovery.next(7000L,"a",true,false,"a",true))
        assertEquals(RelayRecovery.DONE,RelayRecovery.next(8000L,"a",true,true,"a",true))
    }
}
