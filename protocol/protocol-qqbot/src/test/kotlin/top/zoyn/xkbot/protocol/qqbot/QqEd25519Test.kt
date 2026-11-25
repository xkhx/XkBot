package top.zoyn.xkbot.protocol.qqbot

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Ed25519 实现与官方 Seed 派生规则的回归测试。
 *
 * 曲线运算用 RFC 8032 §7.1 的官方测试向量校验（与本项目实现无关的第三方基准），
 * Seed 派生用 QQ 官方文档给出的示例校验。
 */
class QqEd25519Test {

    @Test
    fun `RFC 8032 test vector 1 - empty message`() {
        val seed = QqEd25519.fromHex(
            "9d61b19deffd5a60ba844af492ec2cc44449c5697b326919703bac031cae7f60",
        )!!
        val expectedPublic = "d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a"
        val expectedSig = "e5564300c360ac729086e2cc806e828a84877f1eb8e5d974d873e06522490155" +
            "5fb8821590a33bacc61e39701cf9b46bd25bf5f0595bbe24655141438e7a100b"

        val keyPair = QqEd25519.keyPair(seed)

        assertEquals(expectedPublic, QqEd25519.toHex(keyPair.publicKey))
        assertEquals(expectedSig, QqEd25519.toHex(keyPair.sign(ByteArray(0))))
    }

    @Test
    fun `RFC 8032 test vector 2 - single byte message`() {
        val seed = QqEd25519.fromHex(
            "4ccd089b28ff96da9db6c346ec114e0f5b8a319f35aba624da8cf6ed4fb8a6fb",
        )!!
        val message = byteArrayOf(0x72)
        val expectedPublic = "3d4017c3e843895a92b70aa74d1b7ebc9c982ccf2ec4968cc0cd55f12af4660c"
        val expectedSig = "92a009a9f0d4cab8720e820b5f642540a2b27b5416503f8fb3762223ebdb69da" +
            "085ac1e43e15996e458f3613d0f11d8c387b2eaeb4302aeeb00d291612bb0c00"

        val keyPair = QqEd25519.keyPair(seed)

        assertEquals(expectedPublic, QqEd25519.toHex(keyPair.publicKey))
        assertEquals(expectedSig, QqEd25519.toHex(keyPair.sign(message)))
    }

    @Test
    fun `签名可通过自身公钥验证 且改动消息后验证失败`() {
        val keyPair = QqEd25519.keyPairFromSecret("naOC0ocQE3shWLAfffVLB1rhYPG7")
        val message = "1725000000Arq0BTP1EZ7WvNmXmHfY".toByteArray()

        val signature = keyPair.sign(message)

        assertTrue(QqEd25519.verify(keyPair.publicKey, message, signature))
        assertFalse(QqEd25519.verify(keyPair.publicKey, message + byteArrayOf(1), signature))
        assertFalse(QqEd25519.verify(keyPair.publicKey, message, signature.copyOf().also { it[0] = (it[0] + 1).toByte() }))
    }

    @Test
    fun `官方示例 secret 派生出的 seed 为前 32 字节`() {
        val seed = QqEd25519.deriveSeed("naOC0ocQE3shWLAfffVLB1rhYPG7")
        assertEquals("naOC0ocQE3shWLAfffVLB1rhYPG7naOC", String(seed, Charsets.UTF_8))
    }

    @Test
    fun `短 secret 反复翻倍直到不少于 32 字节`() {
        // "abc" → "abcabc" → ... → 长度 48 时截断到 32
        val seed = QqEd25519.deriveSeed("abc")
        assertEquals(32, seed.size)
        assertEquals("abc".repeat(11).take(32), String(seed, Charsets.UTF_8))
    }

    @Test
    fun `同一 seed 恒定得到同一密钥对`() {
        val a = QqEd25519.keyPair(QqEd25519.deriveSeed("secret-secret-secret-1234567890"))
        val b = QqEd25519.keyPair(QqEd25519.deriveSeed("secret-secret-secret-1234567890"))
        assertArrayEquals(a.publicKey, b.publicKey)
    }

    @Test
    fun `十六进制编解码往返`() {
        val bytes = byteArrayOf(0x00, 0x0f, 0x7f, -1, 0x10)
        val hex = QqEd25519.toHex(bytes)
        assertEquals("000f7fff10", hex)
        assertArrayEquals(bytes, QqEd25519.fromHex(hex))
        assertEquals(null, QqEd25519.fromHex("zz"))
        assertEquals(null, QqEd25519.fromHex("abc"))
    }
}
