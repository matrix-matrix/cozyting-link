package com.cozyting.app.link

import android.content.Context
import android.os.Process
import android.util.Log
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer
import java.util.concurrent.locks.LockSupport
import javax.net.ssl.SSLSocket
import kotlin.concurrent.thread

// Each frame stands on its own. The two TLS streams carry the same sequence
// and capture clock. Silence and dual mono have exact compact representations.
internal object LivePcm {
    const val HEADER = 24
    const val MAGIC = 0x4c504332 // LPC2
    fun frame(src: ByteArray, n: Int, sequence: Long, time: Long): ByteArray {
        require(n in 4..minOf(src.size, 16384) && n % 4 == 0)
        var mono = n % 8 == 0
        var silent = true
        for (i in 0 until n step 4) {
            if (src[i] != src[i+2] || src[i+1] != src[i+3]) {
                mono = false
                silent = false
                break
            }
            if (src[i].toInt() != 0 || src[i+1].toInt() != 0) silent = false
        }
        val kind = if (silent) 2 else if (mono) 1 else 0
        val size = when (kind) { 2 -> 0; 1 -> n/2; else -> n }
        val dst = ByteBuffer.allocate(HEADER + size)
        dst.putInt(MAGIC).putLong(sequence).putLong(time / 1_000_000L)
            .putShort(n.toShort()).putShort(kind.toShort())
        when (kind) {
            0 -> dst.put(src, 0, n)
            1 -> for (i in 0 until n step 4) dst.put(src[i]).put(src[i+1])
        }
        return dst.array()
    }
}

// An optional, independent TLS writer. Never touch the primary socket or
// block the capture thread if this path is unavailable or slow.
internal class AudioLane(
    private val context: Context, private val host: LinkWire.Host,
    private val tx: TransmitQueue, private val ticket: String,
    private val streaming: () -> Boolean
) : Closeable {
    @Volatile private var closed = false
    @Volatile private var socket: SSLSocket? = null
    private val worker = thread(name="cozy-audio-copy") {
        runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO) }
        val pulse = packet("idle").toString().toByteArray()
        while (!closed) {
            try {
                LinkWire.connect(context, host).use { s ->
                    socket = s
                    if (closed) return@use
                    val out = DataOutputStream(BufferedOutputStream(s.outputStream))
                    val input = DataInputStream(BufferedInputStream(s.inputStream))
                    LinkWire.write(out, packet("audioLane", "ticket" to ticket).toString().toByteArray())
                    check(LinkWire.read(input).optString("op") == "laneReady")
                    if (closed) return@use
                    tx.activateCopy(true)
                    var lastWrite = System.nanoTime()
                    while (!closed) {
                        val p = tx.nextCopy()
                        if (closed) break
                        if (p != null) {
                            // Stagger only the spare copy. Never delay the first packet.
                            val wait = p.time + 5_000_000L - System.nanoTime()
                            if (wait > 0) LockSupport.parkNanos(wait)
                            if (closed || !streaming() || !tx.current(p)) continue
                            LinkWire.write(out, p.bytes, true)
                            tx.sent(p, true)
                        } else if (System.nanoTime() - lastWrite >= 1_500_000_000L) {
                            LinkWire.write(out, pulse)
                        } else continue
                        lastWrite = System.nanoTime()
                    }
                }
            } catch (e: Exception) {
                if (!closed) Log.i("CozyLink", "audio copy retry " + e.javaClass.simpleName)
            } finally {
                tx.activateCopy(false)
                socket = null
            }
            if (!closed) try { Thread.sleep(2500) } catch (_: InterruptedException) { break }
        }
    }

    override fun close() {
        closed = true
        worker.interrupt()
        runCatching { socket?.close() }
    }
}
