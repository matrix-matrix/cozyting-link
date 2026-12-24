package com.cozyting.app.link

import org.junit.Assert.*
import org.junit.Test

class PairingPromptTest {
    private val id="A".repeat(24)
    private val challenge="B".repeat(24)
    private val fp="C".repeat(64)
    private val prompt=PairingPrompt{challenge}
    private val knock="CozyTingKnock/1 $id"
    private val show="CozyTingShow/1 $id $challenge $fp"

    @Test fun discoveryDoesNotOpenAndOneRequestIsConsumedOnce(){
        assertNull(prompt.reply("CozyTingFind/1 $id","pc",0))
        assertNull(prompt.accept(show,"pc",1))
        assertEquals("CozyTingReady/1 $id $challenge", prompt.reply(knock,"pc",10))
        assertNull(prompt.accept(show,"other",100))
        assertNull(prompt.accept(show+"0","pc",150))
        assertNull(prompt.accept(show.replace(challenge,id),"pc",180))
        assertEquals(PairingPrompt.Offer(id,fp),prompt.accept(show,"pc",200))
        assertNull(prompt.accept(show,"pc",250))
    }

    @Test fun staleAndInvalidOffersAreIgnored(){
        assertNull(prompt.reply(knock.lowercase(),"pc",10))
        prompt.reply(knock,"pc",100)
        assertNull(prompt.accept(show,"pc",3101))
    }

    @Test fun onlyFocusedUnlockedUnpairedHomeMayOpen(){
        for(mask in 0..15)
            assertEquals(mask==11,PairingPrompt.eligible(mask and 1!=0,mask and 2!=0,mask and 4!=0,mask and 8!=0))
    }

    @Test fun disconnectedRouteKeysNeedNoComputer(){
        for(phone in listOf(true,false)) for(grant in listOf(true,false)) {
            val s=RouteControls.state(phone,false,false,grant,false,false,false,false,false,false)
            assertEquals(listOf(OutputChoice.PHONE, OutputChoice.LOCAL),s.panelKeys.map{it.target})
            assertEquals(listOf(phone,!phone),s.panelKeys.map{it.active})
            assertNull(s.block(OutputChoice.PHONE))
            assertNull(s.block(OutputChoice.LOCAL))
            assertNotNull(s.block(OutputChoice.PC))
            assertNotNull(s.block(OutputChoice.BOTH))
        }
    }
}
