package com.cozyting.app.link

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class TransferStateTest {
    private val ids=setOf("living","bedroom")
    private fun snapshot()=JSONObject("""{"master":55,"delay":400,"castMuted":true,"baseMaster":50,
        "rooms":[{"id":"bedroom","volume":35,"basis":30,"trim":20},
        {"id":"living","volume":55,"basis":50,"trim":-20}]}""")

    @Test fun oneSnapshotKeepsVolumeMuteTimingAndOriginByIdentity(){
        val state=DirectSnapshot.read(snapshot(),ids)!!
        assertEquals(55,state.master)
        assertEquals(mapOf("living" to 55,"bedroom" to 35),state.levels)
        assertEquals(mapOf("living" to -20,"bedroom" to 20),state.trims)
        assertTrue(state.muted)
        assertEquals(400,state.delay)
        assertTrue(state.origin!!.fits(55,state.levels))
    }
    @Test fun lateChangeWinsAndIncompatibleOriginIsDiscarded(){
        val msg=snapshot()
        msg.getJSONArray("rooms").getJSONObject(0).put("volume",31)
        val state=DirectSnapshot.read(msg,ids)!!
        assertEquals(31,state.levels["bedroom"])
        assertEquals(55,state.levels["living"])
        assertNull(state.origin)
    }
    @Test fun incompleteDuplicateAndInvalidValuesCannotReleaseTheSender(){
        assertNull(DirectSnapshot.read(snapshot(),setOf("living")))
        assertNull(DirectSnapshot.read(snapshot().put("delay",0),ids))
        assertNull(DirectSnapshot.read(snapshot().put("master",101),ids))
        for((field,value) in listOf("id" to "living","volume" to -1,"volume" to 101,"trim" to -600)){
            val msg=snapshot()
            msg.getJSONArray("rooms").getJSONObject(0).put(field,value)
            assertNull(DirectSnapshot.read(msg,ids))
        }
    }
    @Test fun rejectDifferentOwnerLateReplyAndChangedGroup(){
        val ref="1".repeat(32)
        val t=TransferState(ref,17L,ids,"original",true,2000)
        assertTrue(t.accepts(ref,17L,ids,"original",2300))
        assertFalse(t.accepts(ref,17L,ids,"original",14001))
        assertFalse(t.accepts(ref,17L,ids,"next",2300))
        assertFalse(t.accepts(ref,18L,ids,"original",2300))
        assertFalse(t.accepts(ref,17L,setOf("bedroom"),"original",2300))
        assertFalse(t.accepts("2".repeat(32),17L,ids,"original",2300))
    }
}
