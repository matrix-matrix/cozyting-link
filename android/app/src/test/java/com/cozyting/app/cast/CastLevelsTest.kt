package com.cozyting.app.cast

import com.cozyting.app.ui.VolumeSafetyGuard
import org.junit.Assert.assertEquals
import org.junit.Test

class CastLevelsTest {
    @Test fun stepAndBoundaries() {
        assertEquals(47,CastLevels.adjust(52,-1))
        assertEquals(52,CastLevels.adjust(47,1))
        assertEquals(0,CastLevels.adjust(3,-1))
        assertEquals(100,CastLevels.adjust(99,1))
        assertEquals(58,CastLevels.adjust(58,0))
    }

    @Test fun hardwareAndAbsoluteVolumeRespectTheSameGuard() {
        val policy=VolumeSafetyGuard.Policy(true,80)
        assertEquals(80,CastLevels.safe(78,listOf(78),83,policy))
        assertEquals(80,CastLevels.safe(80,listOf(80),100,policy))
        assertEquals(85,CastLevels.safe(90,listOf(90),85,policy))
        assertEquals(90,CastLevels.safe(90,listOf(90),95,policy))
        assertEquals(100,CastLevels.safe(95,listOf(95),100,policy.copy(enabled=false)))
    }
}
