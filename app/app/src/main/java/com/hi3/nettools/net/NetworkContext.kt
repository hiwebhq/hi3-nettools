package com.hi3.nettools.net

import android.content.Context
import android.net.ConnectivityManager
import java.net.Inet4Address

/**
 * Reads the device's current network so the UI can offer one-tap fills (this
 * subnet, the gateway, this device's IP) on fields that take a CIDR or host.
 * Pure read of the active link; no permission beyond ACCESS_NETWORK_STATE, which
 * the app already holds.
 */
object NetworkContext {

    data class Suggestions(
        val subnet: String? = null,   // e.g. 192.168.1.0/24
        val gateway: String? = null,  // e.g. 192.168.1.1
        val localIp: String? = null,  // e.g. 192.168.1.37
    ) {
        val isEmpty: Boolean get() = subnet == null && gateway == null && localIp == null
    }

    fun current(context: Context): Suggestions {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return Suggestions()
        val net = cm.activeNetwork ?: return Suggestions()
        val lp = cm.getLinkProperties(net) ?: return Suggestions()

        var subnet: String? = null
        var localIp: String? = null
        lp.linkAddresses.firstOrNull {
            it.address is Inet4Address && !it.address.isLoopbackAddress
        }?.let { la ->
            val addr = la.address as Inet4Address
            localIp = addr.hostAddress
            subnet = networkCidr(addr, la.prefixLength)
        }

        val gateway = lp.routes.firstOrNull {
            it.isDefaultRoute && it.gateway is Inet4Address
        }?.gateway?.hostAddress

        return Suggestions(subnet = subnet, gateway = gateway, localIp = localIp)
    }

    /** Network address + prefix for an IPv4 address, e.g. (192.168.1.37, 24) -> 192.168.1.0/24. */
    private fun networkCidr(addr: Inet4Address, prefix: Int): String {
        val b = addr.address
        val ip = ((b[0].toInt() and 0xff) shl 24) or ((b[1].toInt() and 0xff) shl 16) or
            ((b[2].toInt() and 0xff) shl 8) or (b[3].toInt() and 0xff)
        val mask = if (prefix <= 0) 0 else (-1 shl (32 - prefix))
        val n = ip and mask
        return "${(n ushr 24) and 0xff}.${(n ushr 16) and 0xff}." +
            "${(n ushr 8) and 0xff}.${n and 0xff}/$prefix"
    }
}
