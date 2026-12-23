package com.cozyting.app.capture

import com.cozyting.app.capture.CaptureScopeMode.*
import org.junit.Assert.*
import org.junit.Test

class ProjectionScopeTest {
    @Test fun projectionIsAlwaysGlobalAndDoesNotNeedPairing() {
        for (sdk in listOf(29, 32, 33, 36)) for (raw in listOf(null, SINGLE_APP.id, GLOBAL_MEDIA.id)) {
            val scope = CaptureScopeMode.forEngine(CaptureEngineMode.STANDARD, raw)
            assertEquals(GLOBAL_MEDIA, scope)
            val result = CaptureEngineCapabilities.forSdkInt(sdk).validate(
                CaptureEngineMode.STANDARD, scope, hasPairedCertificate = false, keepLocalOutput = false
            ) as CaptureEngineCapabilities.ValidationResult.Allowed
            assertEquals(scope, result.effectiveScope)
            assertFalse(result.usesTrueSingleAppMute)
        }
    }

    @Test fun noSilentWideningAndWirelessRemainsIndependent() {
        assertTrue(CaptureEngineCapabilities.forSdkInt(36).validate(
            CaptureEngineMode.STANDARD, SINGLE_APP, false, false
        ) is CaptureEngineCapabilities.ValidationResult.Rejected)
        for (scope in listOf(SINGLE_APP, GLOBAL_MEDIA))
            assertEquals(scope, CaptureScopeMode.forEngine(CaptureEngineMode.WIRELESS_DEBUG, scope.id))
        assertEquals(SINGLE_APP, CaptureScopeMode.forEngine(CaptureEngineMode.WIRELESS_DEBUG, null))
        assertFalse(AudioCaptureBackend.CaptureRequest(SINGLE_APP, 10001, false).isGlobalProjection())
        assertFalse(AudioCaptureBackend.CaptureRequest(GLOBAL_MEDIA, 10001, false).isGlobalProjection())
        assertTrue(AudioCaptureBackend.CaptureRequest(GLOBAL_MEDIA, -1, false).isGlobalProjection())
        assertTrue(AudioCaptureBackend.CaptureRequest(GLOBAL_MEDIA, -1, true).isGlobalProjection())
    }

    @Test fun onlyExplicitGlobalUsesAnUnrestrictedUidList() {
        val global = CaptureConfigSpec.forPlayback(GLOBAL_MEDIA, -1)
        assertTrue(global.matchingUids.isEmpty())
        assertFalse(global.isStrictAppFilter)
        assertEquals(setOf(0, 1, 14), global.matchingUsages.toSet())
        val single = CaptureConfigSpec.forPlayback(SINGLE_APP, 10001)
        assertEquals(listOf(10001), single.matchingUids)
        assertTrue(single.isStrictAppFilter)
        assertEquals(global.matchingUsages, single.matchingUsages)
    }

    @Test fun invalidInputNeverExpandsScope() {
        for (raw in listOf(null, "", "other")) {
            val scope = CaptureScopeMode.fromId(raw)
            assertEquals(SINGLE_APP, scope)
            assertTrue(runCatching { CaptureConfigSpec.forPlayback(scope, -1) }.isFailure)
        }
        assertTrue(runCatching { CaptureConfigSpec.forPlayback(GLOBAL_MEDIA, 10001) }.isFailure)
    }
}
