package com.padoru.controller

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiInfo
import android.os.Build
import com.padoru.core.NetworkPrint
import com.padoru.core.NetworkPrint.Security
import java.net.Inet4Address
import java.net.Inet6Address
import java.util.concurrent.ConcurrentHashMap

/**
 * The networks that this phone joined, as far as Android says without the location permission. Android tells it by itself, as
 * asking would hold up the input.
 *
 * @param onChange Something about them changed. Called on another thread.
 */
class PhoneNetworks(context: Context, private val onChange: () -> Unit) {
    /**
     * @property name Stands for this stay on it.
     * @property adapter What the phone calls the adapter, such as wlan0.
     * @property print Null while it isn't known yet.
     * @property isLocal Whether PCs can be there: not for mobile data and VPNs.
     */
    data class Link(val name: String, val adapter: String?, val print: NetworkPrint?, val isLocal: Boolean)

    private val manager = context.getSystemService(ConnectivityManager::class.java)
    private val properties = ConcurrentHashMap<Network, LinkProperties>()
    private val capabilities = ConcurrentHashMap<Network, NetworkCapabilities>()
    private var isStarted = false

    @Volatile
    var all: List<Link> = emptyList()
        private set

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onLinkPropertiesChanged(network: Network, new: LinkProperties) {
            properties[network] = new
            update()
        }

        override fun onCapabilitiesChanged(network: Network, new: NetworkCapabilities) {
            capabilities[network] = new
            update()
        }

        override fun onLost(network: Network) {
            properties -= network
            capabilities -= network
            update()
        }
    }

    fun start() {
        if (isStarted) return
        isStarted = true
        val every = NetworkRequest.Builder()
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_TRUSTED)
            .build()
        manager?.registerNetworkCallback(every, callback)
    }

    fun stop() {
        if (!isStarted) return
        isStarted = false
        manager?.unregisterNetworkCallback(callback)
        properties.clear()
        capabilities.clear()
        all = emptyList()
    }

    /** Called all the time, as the signal's strength is a change too. */
    private fun update() {
        val new = properties.entries.map { (network, its) -> linkOf(network, its, capabilities[network]) }.sortedBy { it.name }
        if (new == all) return
        all = new
        onChange()
    }

    private fun linkOf(network: Network, its: LinkProperties, can: NetworkCapabilities?): Link {
        val isLocal = can != null && !can.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
            (can.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || can.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))
        return Link("${its.interfaceName}#$network", its.interfaceName, if (isLocal) printOf(its, can) else null, isLocal)
    }

    private fun printOf(its: LinkProperties, can: NetworkCapabilities?): NetworkPrint? {
        val own = its.linkAddresses.firstOrNull { it.address is Inet4Address && !it.address.isLinkLocalAddress } ?: return null
        val gateways = its.routes.filter { it.isDefaultRoute }.mapNotNull { it.gateway }.filter { !it.isAnyLocalAddress }
        // Without a router, the network's own address says the most.
        val router = gateways.firstOrNull { it is Inet4Address }?.hostAddress ?: "none-" + its.routes.firstOrNull { !it.isDefaultRoute && it.matches(own.address) }?.destination
        val routers = gateways.filter { it is Inet6Address }.mapNotNull { it.hostAddress?.substringBefore('%') }.toSet()
        return NetworkPrint("$router/${own.prefixLength}", routers, securityOf(can))
    }

    private fun securityOf(can: NetworkCapabilities?): Security {
        if (Build.VERSION.SDK_INT < 31) return Security.UNKNOWN
        return when ((can?.transportInfo as? WifiInfo)?.currentSecurityType) {
            null, WifiInfo.SECURITY_TYPE_UNKNOWN -> Security.UNKNOWN
            WifiInfo.SECURITY_TYPE_OPEN, WifiInfo.SECURITY_TYPE_OWE -> Security.OPEN
            else -> Security.CLOSED
        }
    }
}
