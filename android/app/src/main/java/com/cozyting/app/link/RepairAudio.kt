package com.cozyting.app.link

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

/**
 * An independently decodable repair block. Keep the LPC2 header and the original
 * duration. Use a fresh IMA predictor and step index per channel in every block.
 * Silence has no payload. Max length at 1024 stereo samples is 1056 bytes.
 */
internal object RepairAudio {
    private val steps = intArrayOf(7,8,9,10,11,12,13,14,16,17,19,21,23,25,28,31,34,37,41,45,50,55,60,66,73,80,88,97,107,118,130,143,157,173,190,209,230,253,279,307,337,371,408,449,494,544,598,658,724,796,876,963,1060,1166,1282,1411,1552,1707,1878,2066,2272,2499,2749,3024,3327,3660,4026,4428,4871,5358,5894,6484,7132,7845,8630,9493,10442,11487,12635,13899,15289,16818,18500,20350,22385,24623,27086,29794,32767)
    private val change = intArrayOf(-1,-1,-1,-1,2,4,6,8)

    fun encode(frame:ByteArray):ByteArray {
        val header=ByteBuffer.wrap(frame)
        val samples=(header.getShort(20).toInt() and 65535)/4
        val kind=header.getShort(22).toInt()
        require(samples in 1..1024 && kind in 0..2)
        if(kind==2)return frame.copyOf(LivePcm.HEADER)
        val channels=2-kind
        require(frame.size==LivePcm.HEADER+samples*channels*2)
        val stride=4+samples/2
        val b=ByteBuffer.allocate(LivePcm.HEADER+stride*channels)
        b.put(frame,0,LivePcm.HEADER)
        b.putShort(22,(3+kind).toShort())
        val input=header.order(ByteOrder.LITTLE_ENDIAN)
        for(channel in 0 until channels) {
            val start=LivePcm.HEADER+channel*2
            var predictor=input.getShort(start).toInt()
            val distance=if(samples==1)0 else abs(input.getShort(start+2*channels).toInt()-predictor)
            var index=0
            while(index<88 && steps[index]<distance)index++
            b.putShort(predictor.toShort()).put(index.toByte()).put(0)
            var packed=0
            for(i in 1 until samples) {
                val diff=input.getShort(start+2*i*channels).toInt()-predictor
                var error=abs(diff)
                var code=if(diff<0)8 else 0
                val step=steps[index]
                var v=step shr 3
                for(k in 0..2) {
                    val threshold=step shr k
                    if(error>=threshold){
                        error-=threshold
                        v+=threshold
                        code=code or (4 shr k)
                    }
                }
                predictor=(predictor + if(diff<0)-v else v).coerceIn(-32768,32767)
                index=(index+change[code and 7]).coerceIn(0,88)
                if(i and 1==1) packed=code else b.put((packed or (code shl 4)).toByte())
            }
            if(samples and 1==0)b.put(packed.toByte())
        }
        return b.array()
    }
}
