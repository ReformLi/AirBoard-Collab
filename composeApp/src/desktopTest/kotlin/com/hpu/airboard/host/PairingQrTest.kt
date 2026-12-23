package com.hpu.airboard.host

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 配对二维码内容生成与首页可见性状态机（commonMain 纯函数）。 */
class PairingQrTest {

    @Test
    fun qrContentUsesHttpIpPortAndSixDigitCode() {
        assertEquals(
            "http://192.168.31.242:8080/?code=246810",
            pairingQrContent("192.168.31.242", 8080, "246810"),
        )
    }

    @Test
    fun qrContentUsesActualPortNotDefault() {
        val content = pairingQrContent("10.0.0.8", 8093, "000001")
        assertTrue(content.contains(":8093/?code=000001"), content)
        assertEquals(1, content.count { it == '?' })
    }

    @Test
    fun onlySharingCanToggleAndShowQr() {
        assertTrue(canTogglePairingQr(isSharing = true))
        assertFalse(canTogglePairingQr(isSharing = false))
        assertEquals(
            PairingQrUiState(available = true, visible = true),
            pairingQrUiState(isSharing = true, visible = true),
        )
        assertEquals(
            PairingQrUiState(available = true, visible = false),
            pairingQrUiState(isSharing = true, visible = false),
        )
    }

    @Test
    fun notSharingForcesHiddenQr() {
        assertEquals(
            PairingQrUiState(available = false, visible = false),
            pairingQrUiState(isSharing = false, visible = true),
        )
    }
}
