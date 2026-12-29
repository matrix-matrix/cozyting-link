package com.cozyting.app.link

/** Monotonic per-second buckets. Store only timing and counts, never sample contents. */
internal class RelayTiming {
    enum class Lane { CAPTURE, PRIMARY, REPAIR }
    private val marks = LongArray(30) { -1 }
    private val peaks = Array(3) { IntArray(30) }
    private val last = LongArray(3)
    private val drops = IntArray(30)

    private fun bucket(now: Long): Int {
        val sec = now / 1_000_000_000L
        val i = (sec % marks.size).toInt()
        if (marks[i] != sec) {
            marks[i] = sec
            for (row in peaks) row[i] = 0
            drops[i] = 0
        }
        return i
    }
    @Synchronized fun record(lane: Lane, now: Long) {
        val k=lane.ordinal
        if(now<=last[k]) return
        val i=bucket(now)
        if(last[k]>0L) peaks[k][i]=maxOf(peaks[k][i],((now-last[k])/1_000_000L).coerceAtMost(9999).toInt())
        last[k]=now
    }
    @Synchronized fun miss(now:Long) { drops[bucket(now)]++ }
    @Synchronized fun recent(now: Long=System.nanoTime()):IntArray {
        val sec=now/1_000_000_000L
        val out=IntArray(4)
        for (i in marks.indices) if(marks[i]>=0 && sec-marks[i] in 0L..29L) {
            for(k in peaks.indices) out[k]=maxOf(out[k],peaks[k][i])
            out[3]+=drops[i]
        }
        return out
    }
    @Synchronized fun reset() { marks.fill(-1);last.fill(0) }
}

/** Reserve part of the receiver's deadline for Wi-Fi traversal. Unknown peers keep the old bound. */
internal data class SendLimit(val ms:Int, val slots:Int) {
    companion object {
        val LEGACY=SendLimit(100,7)
        fun fromDeadline(ms:Int):SendLimit {
            if(ms !in 80..600) return LEGACY
            val usable=(ms-18).coerceIn(72,368)
            return SendLimit(usable,((usable*48+1023)/1024+1).coerceIn(5,19))
        }
    }
}
