package com.gachalog.app.game.hoyo

import java.security.KeyFactory
import java.security.MessageDigest
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import javax.crypto.Cipher
import kotlin.random.Random

/**
 * 米哈游 / 米游社鉴权加密与动态签名（DS1 / DS2 / RSA / x-rpc-aigis）工具
 */
object HoyoCryptoAndDs {

    const val MIYOUSHE_APP_ID = "bll8iq97cem8"
    const val MIYOUSHE_APP_VERSION = "2.71.1"
    const val MIYOUSHE_SDK_VERSION = "2.31.0"

    // 开源社区验证过的国服盐值
    const val SALT_4X = "xV8v4Qu54lUKrEYFZkJhB8cuOh9Asafs"
    const val SALT_CN_SIGNIN = "LyD1rXqMv2GJhnwdvCBjFOKGiKuLY3aO"
    const val SALT_CN_PASSPORT = "JwYDpKvLj6MrMqqYU6jTKF17KNO2PXoS"
    const val SALT_APP_LOGIN = "IZPgfb0dRPtBeLuFkdDznSZ6f4wWt6y2"

    /** 国服米哈游通行证 RSA-1024 公钥（用于加密手机号/区号，绝不落库） */
    private const val CN_PASSPORT_RSA_PUBLIC_KEY_B64 =
        "MIGfMA0GCSqGSIb3DQEBAQUAA4GNADCBiQKBgQDDvekdPMHN3AYhm/vktJT+YJr7" +
            "cI5DcsNKqdsx5DZX0gDuWFuIjzdwButrIYPNmRJ1G8ybDIF7oDW2eEpm5sMbL9zs" +
            "9ExXCdvqrn51qELbqj0XxtMTIpaCHFSI50PfPpTFV9Xt/hmyVwokoOXFlAEgCn+Q" +
            "CgGs52bFoYMtyi+xEQIDAQAB"

    private const val ALPHANUMERIC = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789"

    /**
     * DS1 签名：salt={salt}&t={t}&r={6位随机字母数字}
     */
    fun generateDs1(
        salt: String,
        timestampSec: Long = System.currentTimeMillis() / 1000L,
        randomStr: String = randomAlphaNumeric(6)
    ): String {
        val raw = "salt=$salt&t=$timestampSec&r=$randomStr"
        return "$timestampSec,$randomStr,${md5Hex(raw)}"
    }

    /**
     * DS2 签名：salt={salt}&t={t}&r={100001..200000}&b={body}&q={sortedQuery}
     */
    fun generateDs2(
        salt: String = SALT_4X,
        body: String = "",
        query: String = "",
        timestampSec: Long = System.currentTimeMillis() / 1000L,
        randomInt: Int = Random.nextInt(100001, 200001)
    ): String {
        val sortedQuery = if (query.isBlank()) {
            ""
        } else {
            query.split("&").filter { it.isNotBlank() }.sorted().joinToString("&")
        }
        val raw = "salt=$salt&t=$timestampSec&r=$randomInt&b=$body&q=$sortedQuery"
        return "$timestampSec,$randomInt,${md5Hex(raw)}"
    }

    /**
     * Passport POST 接口 DS（使用 6 位随机字母 + body）
     */
    fun generatePassportDs(
        body: String,
        salt: String = SALT_CN_PASSPORT,
        timestampSec: Long = System.currentTimeMillis() / 1000L,
        randomStr: String = randomAlphaNumeric(6)
    ): String {
        val raw = "salt=$salt&t=$timestampSec&r=$randomStr&b=$body&q="
        return "$timestampSec,$randomStr,${md5Hex(raw)}"
    }

    /**
     * 使用米哈游国服公钥对手机号/区号执行 RSA/ECB/PKCS1Padding 加密并 Base64 编码
     */
    fun encryptCnPassportField(plainText: String): String {
        val keyBytes = Base64.getDecoder().decode(CN_PASSPORT_RSA_PUBLIC_KEY_B64)
        val keySpec = X509EncodedKeySpec(keyBytes)
        val publicKey = KeyFactory.getInstance("RSA").generatePublic(keySpec)
        val cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding")
        cipher.init(Cipher.ENCRYPT_MODE, publicKey)
        val encrypted = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
        return Base64.getEncoder().encodeToString(encrypted)
    }

    /**
     * 组装米哈游风控滑块验证回传头 x-rpc-aigis: "{sessionId};{base64(mmtResultJson)}"
     */
    fun formatAigisHeader(sessionId: String, mmtResultJson: String): String {
        val encoded = Base64.getEncoder().encodeToString(mmtResultJson.toByteArray(Charsets.UTF_8))
        return "$sessionId;$encoded"
    }

    fun md5Hex(input: String): String {
        val digest = MessageDigest.getInstance("MD5").digest(input.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun randomAlphaNumeric(length: Int): String =
        buildString(length) {
            repeat(length) { append(ALPHANUMERIC[Random.nextInt(ALPHANUMERIC.length)]) }
        }
}
