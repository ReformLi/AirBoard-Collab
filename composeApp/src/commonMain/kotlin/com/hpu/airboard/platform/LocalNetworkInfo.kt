package com.hpu.airboard.platform

/**
 * 局域网与设备信息抽象（commonMain）。
 * 两个平台（Android / Desktop JVM）均提供真实实现，不抛占位异常。
 */
interface LocalNetworkInfo {
    /** 返回本机非回环的局域网 IPv4 地址列表，站点本地地址（192.168/10/172.16-31）优先。 */
    fun localIpv4Addresses(): List<String>

    /** 首选局域网 IPv4；没有可用地址时返回 null（首页可提示检查 Wi-Fi）。 */
    fun primaryIpv4Address(): String? = localIpv4Addresses().firstOrNull()

    /** 设备显示名：Android 为 Build.MODEL，Desktop 为主机名/COMPUTERNAME。 */
    fun deviceName(): String
}

/** 创建平台默认的局域网信息实现。 */
expect fun createLocalNetworkInfo(): LocalNetworkInfo

/** 当前运行平台名称（"Android" / "Desktop JVM"），用于首页品牌行的平台标签。 */
expect val platformName: String
