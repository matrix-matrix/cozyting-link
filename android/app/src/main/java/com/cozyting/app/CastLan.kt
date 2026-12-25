package com.cozyting.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.LinkProperties
import android.net.wifi.WifiManager
import android.os.Handler
import com.cozyting.app.cast.CastRouteSelection
import java.net.Inet4Address

/** A mobile default network, or a Wi-Fi radio without an address, cannot carry LAN casting. */
internal class CastLan(context: Context, private val handler: Handler, private val onChange: () -> Unit) {
    private val cm = context.getSystemService(ConnectivityManager::class.java)
    private val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
    private var callback: ConnectivityManager.NetworkCallback? = null
    @Volatile var address: String? = null
        private set

    @Suppress("DEPRECATION")
    private fun read():String? = runCatching {
        cm.allNetworks.firstNotNullOfOrNull { net ->
            val caps=cm.getNetworkCapabilities(net) ?: return@firstNotNullOfOrNull null
            if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
                !caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) return@firstNotNullOfOrNull null
            cm.getLinkProperties(net)?.linkAddresses?.map { it.address }
                ?.firstOrNull { it is Inet4Address && !it.isLoopbackAddress && !it.isLinkLocalAddress }?.hostAddress
        }
    }.getOrNull()

    fun refresh() {
        val current=read()
        if(current != address) { address=current; onChange() }
    }
    fun start(){
        stop()
        val cb=object:ConnectivityManager.NetworkCallback(){
            override fun onAvailable(network:Network){ if(callback===this)refresh() }
            override fun onLost(network:Network){ if(callback===this)refresh() }
            override fun onLinkPropertiesChanged(network: Network, lp: LinkProperties){ if(callback===this)refresh() }
        }
        callback=cb
        runCatching { cm.registerNetworkCallback(NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET).build(), cb, handler) }
        address=read()
    }
    fun stop(){
        callback?.let { runCatching { cm.unregisterNetworkCallback(it) } }
        callback=null
        address=null
    }
    fun discover(ip:String):List<CastRouteSelection.Device>{
        val lock=wifi.createMulticastLock("Link-recover")
        return try {
            lock.acquire()
            val response=NativeBridge.discoverJsonEx(ip,2300,"[]",true)
            CastRouteSelection.parseDiscoverJsonResult(response)?.rows.orEmpty()
                .map { it.device }.filter { it.isCastSink && it.castable }
        } finally { if(lock.isHeld)lock.release() }
    }
}
