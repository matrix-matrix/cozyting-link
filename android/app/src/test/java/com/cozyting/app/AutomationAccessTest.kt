package com.cozyting.app

import com.cozyting.app.AutomationAccess.Step
import org.junit.Assert.*
import org.junit.Test

class AutomationAccessTest {
    private fun step(grant: Boolean = true, granted: Boolean = false, paired: Boolean = true,
                     wifi: Boolean = true, active: Boolean = false, busy: Boolean = false) =
        AutomationAccess.step(grant, granted, paired, wifi, active, busy)

    @Test fun noGrantWithoutPairOrDebugging() {
        assertEquals(Step.PAIR,step(paired=false))
        assertEquals(Step.ENABLE,step(wifi=false))
        assertEquals(Step.CONFIRM,step())
        assertEquals(Step.ALREADY,step(granted=true))
    }
    @Test fun noRevokeDuringActiveSession() {
        assertEquals(Step.STOP_FIRST,step(grant=false,granted=true,active=true))
        assertEquals(Step.ENABLE,step(grant=false,granted=true,wifi=false))
        assertEquals(Step.CONFIRM,step(grant=false,granted=true))
        assertEquals(Step.ALREADY,step(grant=false))
    }
    @Test fun duplicateTapsAreIgnored() {
        assertEquals(Step.BUSY,step(busy=true))
        assertEquals(Step.BUSY,step(grant=false,granted=true,busy=true))
    }
    @Test fun onlyTheInstalledLinkPackageIsEligible() {
        for (name in listOf("", "com.cozyting.app", "io.github.matrixmatrix.cozyting.link.acceptance",
                            "io.github.matrixmatrix.cozyting.link other")) {
            assertNull(AutomationAccess.operation(name, true))
            assertNull(AutomationAccess.operation(name, false))
        }
        val id = "io.github.matrixmatrix.cozyting.link"
        if (!BuildConfig.IS_ACCEPTANCE) {
            assertEquals("pm grant --user current $id android.permission.WRITE_SECURE_SETTINGS", AutomationAccess.operation(id,true))
            assertEquals("pm revoke --user current $id android.permission.WRITE_SECURE_SETTINGS", AutomationAccess.operation(id,false))
        }
    }
}
