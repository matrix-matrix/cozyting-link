package com.cozyting.app.cast

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VolumeKeyServiceControlTest {
    private val longName = "com.example/com.example.cast.VolumeKeys"
    private val shortName = "com.example/.cast.VolumeKeys"
    private val entries = ServiceEntries(longName, shortName)
    private val others = "com.example/.PairingHelper:com.other/.Reader"

    @Test fun emptyListRoundTrip() {
        assertFalse(entries.contains(""))
        assertEquals(longName, entries.update("", true))
        assertEquals("", entries.update(longName, false))
    }

    @Test fun keepsUnrelatedServicesIncludingPairing() {
        val result = entries.update(others, true)
        assertEquals("$others:$longName", result)
        assertEquals(others, entries.update(result, false))
    }

    @Test fun shortAndFullNamesReferToSameService() {
        assertTrue(entries.contains(shortName))
        assertEquals("$shortName:$others", entries.update("$shortName:$others", true))
        assertEquals(others, entries.update("$shortName:$others:$longName", false))
    }

    @Test fun matchingIsNotASubstringCheck() {
        val unrelated = "$longName.extra:$shortName-2:com.other/.cast.VolumeKeys"
        assertFalse(entries.contains(unrelated))
        assertEquals(unrelated, entries.update(unrelated, false))
    }

    @Test fun repeatedRequestsDoNotDuplicateEntries() {
        val once = entries.update(others, true)
        assertEquals(once, entries.update(once, true))
        assertEquals(others, entries.update(others, false))
    }

    @Test fun anUnboundServiceIsNotReportedAsReady() {
        assertFalse(VolumeKeyServiceControl.State(true, false, true).settled(true))
        assertFalse(VolumeKeyServiceControl.State(false, true, true).settled(false))
        assertFalse(VolumeKeyServiceControl.State(null, false, false).settled(false))
        assertTrue(VolumeKeyServiceControl.State(true, true, false).settled(true))
        assertTrue(VolumeKeyServiceControl.State(false, false, false).settled(false))
    }
}
