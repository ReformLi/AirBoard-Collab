package com.hpu.airboard.platform

import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket

actual fun probeTcpPortAvailable(host: String, port: Int): Boolean {
    if (port !in 1..65535) return false
    return try {
        ServerSocket().use { socket ->
            socket.reuseAddress = false
            socket.bind(InetSocketAddress(host, port))
        }
        true
    } catch (t: Throwable) {
        false
    }
}

actual fun probeTcpConnect(host: String, port: Int, timeoutMs: Int): Boolean {
    if (port !in 1..65535) return false
    return try {
        Socket().use { socket ->
            socket.connect(InetSocketAddress(host, port), timeoutMs.coerceAtLeast(1))
        }
        true
    } catch (t: Throwable) {
        false
    }
}
