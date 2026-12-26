package com.cozyting.app.link

import org.junit.Assert.*
import org.junit.Test

class LiveLevelTransferTest {
    private val ids=setOf("A","B")
    private val saved=mapOf("A" to 60,"B" to 30)
    private val report="""{"receivers":[
        {"ip":"B","phase":"streaming","volume_now":30},
        {"ip":"A","phase":"streaming","volume_now":61},
        {"ip":"unselected","phase":"streaming","volume_now":73}]}"""

    @Test fun phoneHandsOffActualVolumesByIdNotCacheOrGroup() {
        val original=HandoffLevels.direct(ids,50,saved,report,false)
        assertEquals(HandoffLevels(50,mapOf("A" to 61,"B" to 30)),original)
        for (v in 0..100)
            assertEquals(v,HandoffLevels.direct(ids,50,saved,report.replace("61",v.toString()),false).items["A"])
    }

    @Test fun newerManualEditBeatsAReceiverSample() {
        assertEquals(saved,HandoffLevels.direct(ids,50,saved,report,true).items)
    }

    @Test fun offlineAndInvalidSamplesPreserveIndependentFallbacks() {
        for (s in listOf("{}", "invalid",report.replace("61","119"), report.replace("streaming","reconnecting")))
            assertEquals(saved,HandoffLevels.direct(ids,50,saved,s,false).items)
        assertEquals(50,HandoffLevels.direct(ids,50,emptyMap(),"",false).items["A"])
    }
}
