package io.github.lazydroidhost.app.service

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface

/**
 * The IPv4 addresses where devices nearby can reach this phone: on Wi-Fi, Ethernet, or its own hotspot.
 * Leaves out mobile data, which has a private address too, but not one that other devices can use.
 */
fun localAddresses(context: Context): List<String> = runCatching {
    val mobile = mobileAddresses(context)
    NetworkInterface.getNetworkInterfaces().toList()
        .filter { it.isUp && !it.isLoopback }
        .flatMap { it.inetAddresses.toList() }
        .filter { it is Inet4Address && it.isSiteLocalAddress && it !in mobile }
        .mapNotNull { it.hostAddress }
}.getOrDefault(emptyList())

@Suppress("DEPRECATION") // Its replacement reports networks one by one, later. This is a single look.
private fun mobileAddresses(context: Context): Set<InetAddress> {
    val manager = context.getSystemService(ConnectivityManager::class.java)
    return manager.allNetworks
        .filter { manager.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true }
        .flatMap { manager.getLinkProperties(it)?.linkAddresses.orEmpty() }
        .map { it.address }
        .toSet()
}
