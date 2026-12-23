package com.cozyting.app.link

import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test

class RoomSelectionTest {
    @Test fun newerTapsWinOverOldSnapshots(){
        val selection=RoomSelection()
        assertTrue(selection.accept(setOf("a"),0,1))
        assertTrue(selection.edit("b",true,2){it==1})
        assertTrue(selection.edit("a",false,3){it==2})
        assertFalse(selection.accept(setOf("a","b"),1,4))
        assertEquals(setOf("b"),selection.selected)
        assertTrue(selection.accept(setOf("b"),2,5))
        assertFalse(selection.pending)
        assertFalse(selection.accept(setOf("b"),2,6))
        selection.reset()
        assertNull(selection.selected)
    }
    @Test fun timeoutAndFailedDispatchRestoreTheConfirmedRoute(){
        val s=RoomSelection()
        s.accept(emptySet(),0,1)
        assertFalse(s.edit("a",true,1){false})
        assertTrue(s.selected!!.isEmpty())
        s.edit("b",true,2){true}
        s.accept(emptySet(),0,6001)
        assertTrue(s.selected!!.isEmpty())
        assertFalse(s.pending)
    }
    @Test fun rejectUnknownRoomInsteadOfPartiallyReplacingTheActiveGroup(){
        val rows=JSONArray().put(packet("room","id" to "a","on" to true)).put(packet("room","id" to "b","on" to true))
        val state=packet("state","rooms" to rows)
        assertNull(RoomSelection.from(state,setOf("a")))
        assertEquals(setOf("a","b"),RoomSelection.from(state,setOf("a","b")))
        assertNull(RoomSelection.from(state.put("rooms",rows.put(rows.get(0))),setOf("a","b")))
    }
}
