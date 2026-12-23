package com.cozyting.app.cast

import com.cozyting.app.cast.VolumeKeyCastSession.Change
import org.junit.Assert.*
import org.junit.Test

class VolumeKeyCastSessionTest {
    private class Switch(var enabled: Boolean? = false) {
        var revision = 0L
        var accept = true
        val writes = mutableListOf<Boolean>()
        fun cast() = VolumeKeyCastSession({ enabled }, { value ->
            writes += value
            if (accept) {
                enabled = value
                Change.WRITTEN
            } else Change.FAILED
        }, { revision })
    }

    @Test fun offToOnToOffWithOnlyOneWritePerTransition() {
        val helper = Switch()
        val cast = helper.cast()
        assertTrue(helper.writes.isEmpty())
        repeat(4) { assertTrue(cast.onStreaming(true)); cast.onSettingChanged() }
        assertEquals(true, helper.enabled)
        assertTrue(cast.finish())
        assertTrue(cast.finish())
        assertEquals(listOf(true,false), helper.writes)
        assertEquals(false, helper.enabled)
    }

    @Test fun initialOnOrUnreadableStatesAreUntouched() {
        for (state in listOf(true, null)) {
            val helper = Switch(state)
            val cast = helper.cast()
            cast.onStreaming(true)
            assertTrue(cast.finish())
            assertTrue(helper.writes.isEmpty())
        }
    }

    @Test fun cancelledStartAndOptOutCannotEnableLater() {
        val helper = Switch()
        val first = helper.cast()
        first.finish()
        first.onStreaming(true)
        val next = helper.cast()
        next.onStreaming(false)
        next.onStreaming(true)
        next.finish()
        assertTrue(helper.writes.isEmpty())
    }

    @Test fun manualChangeDuringHandshakeIsPreserved() {
        val helper = Switch()
        val cast = helper.cast()
        helper.enabled = true
        cast.onStreaming(true)
        cast.finish()
        assertTrue(helper.writes.isEmpty())
        assertEquals(true, helper.enabled)
    }

    @Test fun manualOffAndOnBetweenObserversIsPreserved() {
        val helper = Switch()
        val cast = helper.cast()
        cast.onStreaming(true)
        helper.revision += 2
        cast.onStreaming(true)
        cast.finish()
        assertEquals(listOf(true), helper.writes)
        assertEquals(true, helper.enabled)
    }

    @Test fun externalDisableIsNotReversedOnResumeOrReconnect() {
        val helper = Switch()
        val cast = helper.cast()
        cast.onStreaming(true)
        helper.enabled = false
        cast.onSettingChanged()
        cast.onStreaming(true)
        assertEquals(false, helper.enabled)
        helper.enabled = true
        cast.finish()
        assertEquals(true, helper.enabled)
        assertEquals(listOf(true),helper.writes)
    }

    @Test fun failedEnableDoesNotClaimAnotherPersonsChoice() {
        val helper = Switch()
        helper.accept = false
        val cast = helper.cast()
        assertFalse(cast.onStreaming(true))
        helper.enabled = true
        helper.accept = true
        cast.onStreaming(true)
        assertTrue(cast.finish())
        assertEquals(listOf(true),helper.writes)
    }

    @Test fun failedRestoreIsReportedOnce() {
        val helper = Switch()
        val cast = helper.cast()
        cast.onStreaming(true)
        helper.accept = false
        assertFalse(cast.finish())
        assertTrue(cast.finish())
        assertEquals(listOf(true,false),helper.writes)
    }
}
