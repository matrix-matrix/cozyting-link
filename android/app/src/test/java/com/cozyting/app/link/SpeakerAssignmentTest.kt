package com.cozyting.app.link

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SpeakerAssignmentTest {
    private val devices=setOf("a","b")
    private fun state()=JSONObject("""{"assignmentV":1,"control":true,"roomReady":true,"rooms":[{"id":"a","sources":2},{"id":"b","sources":1}]}""")
    @Test fun splitAndMixed(){
        val s=state()
        val m=SpeakerAssignment.read(s,devices)!!
        assertEquals(setOf("b"),m.assigned(1))
        assertEquals(setOf("a"),m.assigned(2))
        assertTrue(m.separate)
        assertTrue(m.changesLastLive("a",2,false,3))
        assertFalse(m.changesLastLive("a",2,false,1))
        assertNull(m.directTargets(setOf("a")))
        assertEquals(setOf("b"),m.directTargets(devices))
        s.getJSONArray("rooms").getJSONObject(0).put("sources",3)
        assertEquals(devices,SpeakerAssignment.read(s,devices)!!.assigned(1))
    }
    @Test fun refusesUnknownOrAmbiguousReceiver(){
        assertNull(SpeakerAssignment.read(state(),setOf("b")))
        assertNull(SpeakerAssignment.read(state().put("control",false),devices))
        val msg=state()
        msg.getJSONArray("rooms").getJSONObject(0).put("sources",7)
        assertNull(SpeakerAssignment.read(msg,devices))
        msg.getJSONArray("rooms").getJSONObject(0).put("sources",1).put("id","b")
        assertNull(SpeakerAssignment.read(msg,devices))
    }
    @Test fun bootRequiresAllThree(){
        for (n in 0..7) assertEquals(n==7,LinkBootReceiver.allowed(n and 1!=0,n and 2!=0,n and 4!=0))
    }
}
