package com.cozyting.app.link

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class BluetoothTransportTest {
    @Test fun autoOnlyForPhoneAudioWithTheSameDevices(){
        val two=setOf("first","second")
        assertTrue(BtRules.eligibleRoute(true,emptySet(),null))
        assertTrue(BtRules.eligibleRoute(false,two,two))
        assertFalse(BtRules.eligibleRoute(false,two,null))
        assertFalse(BtRules.eligibleRoute(false,two,setOf("first")))
        assertFalse(BtRules.eligibleRoute(false,emptySet(),emptySet()))
        assertFalse(BtRules.automatic(true,true,true,true,false,false))
        assertFalse(BtRules.automatic(true,true,true,true,true,true))
    }
    @Test fun manualWifiDoesNotBlockAnotherPlayback(){
        assertTrue(BluetoothHandoff.keepWifi(true,true,true,0,14))
        assertTrue(BluetoothHandoff.keepWifi(true,true,true,14,14))
        assertFalse(BluetoothHandoff.keepWifi(true,true,false,14,14))
        assertFalse(BluetoothHandoff.keepWifi(false,true,true,14,14))
        assertFalse(BluetoothHandoff.keepWifi(true,false,true,14,14))
        assertFalse(BluetoothHandoff.keepWifi(true,true,true,14,15))
    }
    @Test fun exactConsent(){
        for(i in 0..63) {
            fun flag(k:Int)= i and (1 shl k) != 0
            assertEquals(i==31,BtRules.automatic(flag(0),flag(1),flag(2),flag(3),flag(4),flag(5)))
        }
    }
    @Test fun gainDefaultsToMaximumOnlyForTheBoundComputer(){
        for(m in 1..120) for(v in 1 until m){
            assertEquals(m,BtRules.target("pc","pc",v,m,false))
            assertNull(BtRules.target("pc","pc",v,m,true))
        }
        for(other in listOf(null,"","speaker","earbuds","otherPC"))
            assertNull(BtRules.target("pc",other,30,60,false))
        assertNull(BtRules.target("","",30,60,false))
        for(v in listOf(-1,0,60,61))assertNull(BtRules.target("pc","pc",v,60,false))
    }
    @Test fun manualChangeAndOtherDevicesWin(){
        assertTrue(BtRules.restore("PC","PC",30,60,60))
        for(device in listOf(null,"Headset","","Phone"))assertFalse(BtRules.restore("PC",device,30,60,60))
        for(v in 0..59)assertFalse(BtRules.restore("PC","PC",30,60,v))
        assertFalse(BtRules.restore("PC","PC",0,60,60))
    }
    @Test fun roomVolumesSurviveHandoff(){
        val s=JSONObject("""{"master":50,"rooms":[{"id":"one","on":true,"phase":"streaming","volume":50},
            {"id":"two","on":true,"phase":"streaming","volume":30}]}""")
        val ids=setOf("one","two")
        assertEquals(HandoffLevels(50,mapOf("one" to 50,"two" to 30)),HandoffLevels.from(s,ids))
        assertNull(HandoffLevels.from(s,setOf("two")))
        s.getJSONArray("rooms").getJSONObject(1).put("phase","connecting")
        assertEquals(mapOf("one" to 50),HandoffLevels.from(s,ids)?.items)
        assertNull(HandoffLevels.from(s.put("master",-1),ids))
    }
    @Test fun resumeOnlyTheHeldSession(){
        fun valid(age:Long=3000,pc:Boolean=true,local:Boolean=true,track:Boolean=true,
                  held:Long?=6000L,position:Long=6000L,paused:Boolean=true,competing:Boolean=false)=
            BluetoothHandoff.allowed(age,pc,local,track,held,position,paused,competing)
        assertTrue(valid())
        assertFalse(valid(age=15001))
        assertFalse(valid(pc=false))
        assertFalse(valid(local=false))
        assertFalse(valid(track=false))
        assertFalse(valid(held=null))
        assertFalse(valid(position=8000))
        assertFalse(valid(paused=false))
        assertFalse(valid(competing=true))
    }
    @Test fun destinationsStayDistinct(){
        assertEquals(setOf("Phone","Both","Computer","Local"),OutputChoice.entries.map(BtRules::key).toSet())
    }
}
