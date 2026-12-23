package com.cozyting.app.cast

import com.cozyting.app.ui.VolumeSafetyGuard
import org.junit.Assert.*
import org.junit.Test

class RoomBalanceTest {
    private val start=mapOf("left" to 30,"right" to 50)
    private fun RoomBalance.Plan.move(target:Int)=RoomBalance.plan(volume,levels,target,origin)
    @Test fun incrementalMasterUsesOriginalMinimumAndPersistsMerge(){
        var p=RoomBalance.plan(50,start,55,null)
        assertEquals(mapOf("left" to 35,"right" to 55),p.levels)
        for(v in 54 downTo 30)p=p.move(v)
        assertEquals(listOf(10,30),p.levels.values.toList())
        assertEquals(listOf(29,29),p.move(29).levels.values.toList())
        p=p.move(25)
        assertEquals(listOf(25,25),p.levels.values.toList())
        assertEquals(listOf(55,55),p.move(55).levels.values.toList())
    }
    @Test fun independentEditOrNewRoomRebases(){
        val p=RoomBalance.plan(50,start,55,null)
        val edited=p.levels+("left" to 45)
        assertEquals(listOf(44,54),RoomBalance.plan(55,edited,54,p.origin).levels.values.toList())
        assertEquals(11,RoomBalance.plan(55,edited+("third" to 10),56,p.origin).levels["third"])
    }
    @Test fun guardChecksEachDestinationAndUpperClippingIsReversible(){
        val rooms=mapOf("left" to 58,"right" to 20)
        assertEquals(52,RoomBalance.safe(50,rooms,55,VolumeSafetyGuard.Policy(),null).volume)
        val full=RoomBalance.plan(50,rooms,100,null)
        assertEquals(100,full.levels["left"])
        assertEquals(rooms,full.move(50).levels)
        assertTrue(full.move(0).move(15).levels.values.all{it==15})
    }
    @Test fun fastReverseDragsKeepRoomOffsets(){
        var p=RoomBalance.plan(50,start,50,null)
        repeat(50){
            for(v in listOf(45,54,48,51,50))p=p.move(v)
            assertEquals(start,p.levels)
        }
    }
    @Test fun oldSnapshotsCantUndoLaterEditsAndLossIsBounded(){
        val edits=VolumeEdits()
        repeat(50){i->assertTrue(edits.send(i.toLong()){it==i+1})}
        assertTrue(edits.pending(49,1000))
        assertFalse(edits.pending(50,1001))
        assertFalse(edits.send(1200){false})
        assertTrue(edits.send(1201){it==51})
        assertTrue(edits.pending(50,1202))
        assertFalse(edits.pending(50,4600))
        edits.reset()
        assertTrue(edits.send(4601){it==1})
    }
}
