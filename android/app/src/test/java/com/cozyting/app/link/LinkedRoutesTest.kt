package com.cozyting.app.link

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LinkedRoutesTest {
    private val ready = RouteControls(true, OutputChoice.LOCAL, false, true, true, false, false)
    private fun read(from: String, to: String, op: String = "choosePhone", id: Int = 3) =
        LinkedChoice.parse(packet(op, "request" to id, "from" to from, "to" to to))

    @Test fun onlyExplicitRouteRequestsCanStartCapture() {
        for (op in listOf("ask", "invite", "askPhone", "state", "release", "media", "start", ""))
            assertNull(read("Local", "Both", op))
        assertNull(read("Local", "Both", id = 0))
        assertNull(read("Both", "Phone"))
        assertNull(read("Phone", "Phone"))
        assertNull(read("Computer", "Local"))
        assertNull(read("Local", "Computer"))
        assertNull(read("unknown", "Both"))
    }

    @Test fun requiresCurrentRouteAndBothRemotePermissions() {
        val choice = requireNotNull(read("Local", "Phone"))
        assertEquals("control", choice.check(ready, false))
        assertEquals("control", choice.check(ready.copy(linked = false), true))
        assertEquals("changed", choice.check(ready.copy(selected = OutputChoice.PC), true))
        assertEquals("changed", choice.check(ready.copy(busy = true), true))
        assertNull(choice.check(ready.copy(mixAllowed = false), true))
    }

    @Test fun existingPhoneSessionCanOnlyJoinWhenMixIsAvailable() {
        val choice = requireNotNull(read("Phone", "Both"))
        val direct = ready.copy(selected = OutputChoice.PHONE)
        assertEquals("mix", choice.check(direct.copy(mixAllowed = false), true))
        assertEquals("paused", choice.check(direct.copy(paused = true), true))
        assertNull(choice.check(direct, true))
        for (goal in listOf("Phone", "Both"))
            assertNull(requireNotNull(read("Computer", goal)).check(ready.copy(selected = OutputChoice.PC), true))
    }
}
