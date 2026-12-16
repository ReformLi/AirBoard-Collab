package com.hpu.airboard.core

import java.security.SecureRandom

/** Android actual：使用 java.security.SecureRandom 生成密码学安全随机数。 */
private val secureRandom: SecureRandom by lazy { SecureRandom() }

actual fun secureRandomInt(bound: Int): Int {
    require(bound > 0) { "bound 必须大于 0" }
    return secureRandom.nextInt(bound)
}
