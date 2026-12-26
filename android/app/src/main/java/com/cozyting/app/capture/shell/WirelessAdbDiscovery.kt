package com.cozyting.app.capture.shell

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import com.cozyting.app.diag.AppLog
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * 通过 Android 原生 `NsdManager` 发现本机无线调试的配对端口（`_adb-tls-pairing._tcp.`）
 * 与连接端口（`_adb-tls-connect._tcp.`），并优先过滤为本机 IP 地址，防止误连同局域网其他手机。
 */
class WirelessAdbDiscovery(context: Context) {
    companion object {
        private const val TAG = "MiPlayWirelessAdb"
        const val SERVICE_PAIRING = "_adb-tls-pairing._tcp."
        const val SERVICE_CONNECT = "_adb-tls-connect._tcp."

        fun collectLocalIpv4Addresses(): Set<String> {
            val result = linkedSetOf("127.0.0.1")
            runCatching {
                val ifaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching
                while (ifaces.hasMoreElements()) {
                    val nif = ifaces.nextElement()
                    val addrs = nif.inetAddresses
                    while (addrs.hasMoreElements()) {
                        val addr = addrs.nextElement()
                        if (addr is Inet4Address) {
                            addr.hostAddress?.let { result.add(it) }
                        }
                    }
                }
            }
            return result
        }
    }

    data class Endpoint(val host: String, val port: Int, val serviceName: String)

    private val nsd = context.applicationContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private val active = AtomicBoolean(false)
    @Volatile private var activeListener: NsdManager.DiscoveryListener? = null
    private val latestEndpoint = AtomicReference<Endpoint?>(null)

    fun currentEndpoint(): Endpoint? = latestEndpoint.get()

    fun startWatching(serviceType: String, onFound: (Endpoint) -> Unit) {
        stopWatching()
        latestEndpoint.set(null)
        val mgr = nsd ?: return
        val localIps = collectLocalIpv4Addresses()
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {
                AppLog.i(TAG, "NSD startWatching: $regType")
            }

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                val watch = this
                if (activeListener !== watch) return
                @Suppress("DEPRECATION")
                runCatching {
                    mgr.resolveService(
                        serviceInfo,
                        object : NsdManager.ResolveListener {
                            override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                                AppLog.w(TAG, "NSD resolve failed ($serviceType): code=$errorCode")
                            }

                            override fun onServiceResolved(info: NsdServiceInfo) {
                                if (activeListener !== watch || !active.get()) return
                                val host = info.host?.hostAddress ?: return
                                val port = info.port
                                if (port !in 1..65535) return
                                // 仅接受本机地址，避免同 Wi-Fi 下其他开启无线调试的设备干扰
                                if (host !in localIps) {
                                    AppLog.i(TAG, "NSD skip non-local $serviceType at $host:$port")
                                    return
                                }
                                val ep = Endpoint("127.0.0.1", port, info.serviceName.orEmpty())
                                latestEndpoint.set(ep)
                                AppLog.i(TAG, "NSD resolved local $serviceType -> 127.0.0.1:$port")
                                onFound(ep)
                            }
                        },
                    )
                }
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                if (activeListener !== this) return
                val cur = latestEndpoint.get()
                if (cur != null && cur.serviceName == serviceInfo.serviceName) {
                    latestEndpoint.set(null)
                }
            }

            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                if (activeListener === this) active.set(false)
                AppLog.w(TAG, "NSD start failed ($serviceType): code=$errorCode")
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                if (activeListener === this) active.set(false)
            }
        }
        activeListener = listener
        active.set(true)
        runCatching {
            mgr.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, listener)
        }.onFailure {
            active.set(false)
            activeListener = null
        }
    }

    fun stopWatching() {
        val listener = activeListener
        activeListener = null
        if (active.getAndSet(false) && listener != null) {
            runCatching { nsd?.stopServiceDiscovery(listener) }
        }
    }

    /** After Wi-Fi reconnects NSD may still publish the old port first. Wait
     * for a live, locally advertised endpoint, only on our own loopback.
     * All socket work runs on the existing cast startup worker. */
    fun waitForLocalConnection(
        timeoutMs: Long, retiredPort: Int? = null, valid: () -> Boolean = { true },
    ): Endpoint? = LocalAdbWindow.find(timeoutMs, android.os.SystemClock::elapsedRealtime, {
        !Thread.currentThread().isInterrupted && valid()
    }) { window -> awaitAnnouncement(window, retiredPort, valid) }

    private fun awaitAnnouncement(timeoutMs: Long, retiredPort: Int?, valid: () -> Boolean): Endpoint? {
        val advertised = LinkedBlockingQueue<Endpoint>(16)
        val deadline = android.os.SystemClock.elapsedRealtime() + timeoutMs
        startWatching(SERVICE_CONNECT) { ep -> advertised.offer(ep) }
        try {
            while (true) {
                val left = deadline - android.os.SystemClock.elapsedRealtime()
                if (left <= 0 || !valid()) return null
                val ep = advertised.poll(minOf(left,250L), TimeUnit.MILLISECONDS) ?: continue
                if (ep.host != "127.0.0.1" || ep.port == retiredPort) continue
                val ready = runCatching {
                    Socket().use { it.connect(InetSocketAddress("127.0.0.1", ep.port), minOf(250L,left).toInt()) }
                }.isSuccess
                if (ready) return ep
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            return null
        } finally {
            stopWatching()
        }
    }

    /** 一次性阻塞等待本机指定服务端口就绪（用于投送点火或「测试连接」）。 */
    fun discoverOnce(serviceType: String, timeoutMs: Long = 3_500L): Endpoint? {
        val latch = CountDownLatch(1)
        val found = AtomicReference<Endpoint?>(null)
        startWatching(serviceType) { ep ->
            if (found.compareAndSet(null, ep)) {
                latch.countDown()
            }
        }
        return try {
            latch.await(timeoutMs, TimeUnit.MILLISECONDS)
            found.get() ?: latestEndpoint.get()
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            null
        } finally {
            stopWatching()
        }
    }
}
