package com.hpu.airboard.platform

/**
 * 探测本地 TCP 端口当前是否可绑定（用于本地服务启动前的端口避让判断）。
 * 注意：探测与真正绑定之间存在极小的竞态窗口，服务启动失败时仍会按异常继续尝试下一个端口。
 */
expect fun probeTcpPortAvailable(host: String, port: Int): Boolean

/**
 * 尝试与本地 host:port 建立一次短连接，用于确认 Ktor 引擎已完成端口绑定并开始监听。
 */
expect fun probeTcpConnect(host: String, port: Int, timeoutMs: Int): Boolean
