package com.hpu.airboard.platform

import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.util.Collections

/** 返回本机非回环的局域网 IPv4 地址；站点本地地址优先，结果去重。 */
internal fun enumerateDesktopLanIpv4(): List<String> = runCatching {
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

class DesktopLocalNetworkInfo : LocalNetworkInfo {
    override fun localIpv4Addresses(): List<String> = enumerateDesktopLanIpv4()

    override fun deviceName(): String {
        val hostName = runCatching { InetAddress.getLocalHost().hostName }.getOrNull()
        return hostName?.takeIf { it.isNotBlank() }
            ?: System.getenv("COMPUTERNAME")?.takeIf { it.isNotBlank() }
            ?: "Desktop"
    }
}

actual fun createLocalNetworkInfo(): LocalNetworkInfo = DesktopLocalNetworkInfo()

actual val platformName: String = "Desktop JVM"
