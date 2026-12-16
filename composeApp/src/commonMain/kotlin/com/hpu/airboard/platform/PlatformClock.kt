package com.hpu.airboard.platform

/**
 * 当前墙钟时间（Unix 纪元毫秒）。
 *
 * commonMain 没有 JVM 的 System.currentTimeMillis()，而协议中的
 * SessionInfo.startedAtEpochMs、ServerStatus.uptimeMs 以及帧缓存时间戳都需要真实时钟，
 * 因此用 expect/actual 提供最小的平台时钟。
 */
expect fun currentEpochMs(): Long
