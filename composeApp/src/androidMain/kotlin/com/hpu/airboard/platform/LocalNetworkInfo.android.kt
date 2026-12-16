package com.hpu.airboard.platform

import android.os.Build
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.util.Collections

/** 返回本机非回环的局域网 IPv4 地址；站点本地地址优先，结果去重。 */
internal fun enumerateAndroidLanIpv4(): List<String> = runCatching {
    val interfaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching emptyList()
    Collections.list(interfaces)
        .filter { iface ->
            runCatching { iface.isUp && !iface.isLoopback }.getOrDefault(false)
        }
        .flatMap { iface -> Collections.list<InetAddress>(iface.inetAddresses) }
        .filterIsInstance<Inet4Address>()
        .filter { addr ->
            !addr.isLoopbackAddress && !addr.isLinkLocalAddress && !addr.isAnyLocalAddress
        }
        .sortedWith(
            compareByDescending<Inet4Address> { it.isSiteLocalAddress }
                .thenBy { it.hostAddress ?: "" },
        )
        .mapNotNull { it.hostAddress }
        .distinct()
}.getOrDefault(emptyList())

class AndroidLocalNetworkInfo : LocalNetworkInfo {
    override fun localIpv4Addresses(): List<String> = enumerateAndroidLanIpv4()

    override fun deviceName(): String = Build.MODEL?.takeIf { it.isNotBlank() } ?: "Android"
}

actual fun createLocalNetworkInfo(): LocalNetworkInfo = AndroidLocalNetworkInfo()

actual val platformName: String = "Android"
