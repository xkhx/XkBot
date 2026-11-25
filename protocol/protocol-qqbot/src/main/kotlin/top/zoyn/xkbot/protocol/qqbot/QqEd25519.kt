package top.zoyn.xkbot.protocol.qqbot

import java.math.BigInteger
import java.security.MessageDigest

/**
 * Ed25519（RFC 8032）的最小实现，用于 QQ 官方 Bot 的 Webhook 回调验签与回调地址校验。
 *
 * JDK 自带的 `Ed25519` KeyFactory 只能从 seed 生成私钥、无法从 seed 推导公钥，而官方要求：
 * 1. 用 `Bot Secret` 反复翻倍后截取前 32 字节作为 ed25519 seed；
 * 2. 用该 seed 派生密钥对，对 `event_ts + plain_token` 签名（op 13 回调地址验证）；
 * 3. 用同一公钥验证平台推送的 `X-Signature-Ed25519`。
 *
 * 因此这里直接实现曲线运算（BigInteger，性能足够：单次签名/验签在毫秒级），不引入额外依赖。
 */
public object QqEd25519 {

    private val P: BigInteger = BigInteger.ONE.shiftLeft(255).subtract(BigInteger.valueOf(19))
    private val L: BigInteger = BigInteger.ONE.shiftLeft(252)
        .add(BigInteger("27742317777372353535851937790883648493"))
    private val D: BigInteger = BigInteger.valueOf(-121665)
        .multiply(BigInteger.valueOf(121666).modInverse(P))
        .mod(P)
    private val SQRT_M1: BigInteger = BigInteger.TWO.modPow(P.subtract(BigInteger.ONE).shiftRight(2), P)
    private val ZERO: BigInteger = BigInteger.ZERO
    private val ONE: BigInteger = BigInteger.ONE
    private val TWO: BigInteger = BigInteger.TWO

    /** 基点 B 的标准编码（y = 4/5，x 为偶）。 */
    private const val BASE_POINT_HEX: String =
        "5866666666666666666666666666666666666666666666666666666666666666"

    private val BASE: Point = decode(unhex(BASE_POINT_HEX))
        ?: error("ed25519 基点解码失败")

    /** 一条 ed25519 密钥对；[publicKey] 为 32 字节压缩点。 */
    public class KeyPair(
        /** 32 字节 seed（即官方派生的 seed）。 */
        public val seed: ByteArray,
        /** 32 字节公钥。 */
        public val publicKey: ByteArray,
    ) {
        private val clampedScalar: BigInteger = clampScalar(seed)
        private val prefix: ByteArray = sha512(seed).copyOfRange(32, 64)

        override fun equals(other: Any?): Boolean =
            other is KeyPair && seed.contentEquals(other.seed) && publicKey.contentEquals(other.publicKey)

        override fun hashCode(): Int = seed.contentHashCode() * 31 + publicKey.contentHashCode()

        override fun toString(): String = "QqEd25519.KeyPair(publicKey=${toHex(publicKey)})"

        /**
         * 对消息签名。
         *
         * @return 64 字节签名（R || S）
         */
        public fun sign(message: ByteArray): ByteArray {
            val r = reduce(sha512(prefix + message))
            val encodedR = encode(multiply(r, BASE))
            val k = reduce(sha512(encodedR + publicKey + message))
            val s = r.add(k.multiply(clampedScalar)).mod(L)
            return encodedR + toLittleEndian(s, 32)
        }

        /** 验签，使用自身公钥。 */
        public fun verify(message: ByteArray, signature: ByteArray): Boolean =
            verify(publicKey, message, signature)
    }

    /**
     * 按官方规则从 Bot Secret 派生 seed。
     *
     * 官方 Go 示例：`seed = secret; while len(seed) < 32 { seed = strings.Repeat(seed, 2) }; seed = seed[:32]`。
     *
     * 例：`naOC0ocQE3shWLAfffVLB1rhYPG7` → `naOC0ocQE3shWLAfffVLB1rhYPG7naOC`。
     */
    public fun deriveSeed(secret: String): ByteArray {
        require(secret.isNotEmpty()) { "Bot Secret 不能为空" }
        var seed = secret.toByteArray(Charsets.UTF_8)
        while (seed.size < 32) {
            seed = seed + seed
        }
        return seed.copyOfRange(0, 32)
    }

    /** 由 seed 生成密钥对（同 seed 恒定得到同一密钥对）。 */
    public fun keyPair(seed: ByteArray): KeyPair {
        require(seed.size == 32) { "ed25519 seed 必须是 32 字节，实际 ${seed.size}" }
        val clamped = clampScalar(seed)
        val publicKey = encode(multiply(clamped, BASE))
        return KeyPair(seed.copyOf(), publicKey)
    }

    /** 便捷方法：直接由 Bot Secret 得到密钥对。 */
    public fun keyPairFromSecret(secret: String): KeyPair = keyPair(deriveSeed(secret))

    /** 用 32 字节公钥验证签名。 */
    public fun verify(publicKey: ByteArray, message: ByteArray, signature: ByteArray): Boolean {
        if (publicKey.size != 32 || signature.size != 64) return false
        val a = decode(publicKey) ?: return false
        val r = decode(signature.copyOfRange(0, 32)) ?: return false
        val s = fromLittleEndian(signature.copyOfRange(32, 64))
        if (s >= L) return false
        val k = reduce(sha512(signature.copyOfRange(0, 32) + publicKey + message))
        val left = multiply(s, BASE)
        val right = add(r, multiply(k, a))
        return encode(left).contentEquals(encode(right))
    }

    // ------------------------------------------------------------------
    // 曲线运算（扩展坐标）
    // ------------------------------------------------------------------

    /** 扩展坐标点 (X : Y : Z : T)，满足 x = X/Z, y = Y/Z, xy = T/Z。 */
    private class Point(val x: BigInteger, val y: BigInteger, val z: BigInteger, val t: BigInteger)

    private val IDENTITY: Point = Point(ZERO, ONE, ONE, ZERO)

    private fun add(p: Point, q: Point): Point {
        val a = p.y.subtract(p.x).multiply(q.y.subtract(q.x)).mod(P)
        val b = p.y.add(p.x).multiply(q.y.add(q.x)).mod(P)
        val c = p.t.multiply(TWO).multiply(D).mod(P).multiply(q.t).mod(P)
        val d = p.z.multiply(TWO).multiply(q.z).mod(P)
        val e = b.subtract(a).mod(P)
        val f = d.subtract(c).mod(P)
        val g = d.add(c).mod(P)
        val h = b.add(a).mod(P)
        return Point(e.multiply(f).mod(P), g.multiply(h).mod(P), f.multiply(g).mod(P), e.multiply(h).mod(P))
    }

    private fun double(p: Point): Point {
        val a = p.x.multiply(p.x).mod(P)
        val b = p.y.multiply(p.y).mod(P)
        val c = p.z.multiply(p.z).mod(P).multiply(TWO).mod(P)
        val h = a.add(b).mod(P)
        val e = h.subtract(p.x.add(p.y).multiply(p.x.add(p.y)).mod(P)).mod(P)
        val g = a.subtract(b).mod(P)
        val f = c.add(g).mod(P)
        return Point(e.multiply(f).mod(P), g.multiply(h).mod(P), f.multiply(g).mod(P), e.multiply(h).mod(P))
    }

    private fun multiply(scalar: BigInteger, point: Point): Point {
        var result = IDENTITY
        var addend = point
        var k = scalar
        while (k > ZERO) {
            if (k.testBit(0)) result = add(result, addend)
            addend = double(addend)
            k = k.shiftRight(1)
        }
        return result
    }

    private fun encode(point: Point): ByteArray {
        val zInv = point.z.modInverse(P)
        val x = point.x.multiply(zInv).mod(P)
        val y = point.y.multiply(zInv).mod(P)
        val out = toLittleEndian(y, 32)
        if (x.testBit(0)) out[31] = (out[31].toInt() or 0x80).toByte()
        return out
    }

    private fun decode(encoded: ByteArray): Point? {
        if (encoded.size != 32) return null
        val copy = encoded.copyOf()
        val signX = (copy[31].toInt() and 0x80) != 0
        copy[31] = (copy[31].toInt() and 0x7F).toByte()
        val y = fromLittleEndian(copy)
        if (y >= P) return null
        val y2 = y.multiply(y).mod(P)
        val u = y2.subtract(ONE).mod(P)
        val v = D.multiply(y2).add(ONE).mod(P)
        var x = recoverX(u, v) ?: return null
        if (x.testBit(0) != signX) {
            x = P.subtract(x)
            if (x.testBit(0) != signX) return null
        }
        if (x == ZERO && signX) return null
        return Point(x, y, ONE, x.multiply(y).mod(P))
    }

    /** 解方程 x² = u/v，返回非负根；无解返回 null。 */
    private fun recoverX(u: BigInteger, v: BigInteger): BigInteger? {
        val v3 = v.multiply(v).multiply(v).mod(P)
        val v7 = v3.multiply(v3).multiply(v).mod(P)
        var x = u.multiply(v3).mod(P)
            .multiply(u.multiply(v7).mod(P).modPow(P.subtract(BigInteger.valueOf(5)).shiftRight(3), P))
            .mod(P)
        val vxx = v.multiply(x).multiply(x).mod(P)
        if (vxx == u) return x
        if (vxx == P.subtract(u)) {
            x = x.multiply(SQRT_M1).mod(P)
            return x
        }
        return null
    }

    // ------------------------------------------------------------------
    // 编解码与哈希
    // ------------------------------------------------------------------

    private fun clampScalar(seed: ByteArray): BigInteger {
        val h = sha512(seed)
        h[0] = (h[0].toInt() and 248).toByte()
        h[31] = (h[31].toInt() and 127).toByte()
        h[31] = (h[31].toInt() or 64).toByte()
        return fromLittleEndian(h.copyOfRange(0, 32))
    }

    private fun reduce(hash: ByteArray): BigInteger = fromLittleEndian(hash).mod(L)

    private fun sha512(vararg chunks: ByteArray): ByteArray {
        val digest = MessageDigest.getInstance("SHA-512")
        for (chunk in chunks) digest.update(chunk)
        return digest.digest()
    }

    private fun toLittleEndian(value: BigInteger, size: Int): ByteArray {
        val big = value.toByteArray() // 大端、带符号位
        val out = ByteArray(size)
        for (i in 0 until size) {
            val srcIndex = big.size - 1 - i
            out[i] = if (srcIndex >= 0) big[srcIndex] else 0
        }
        return out
    }

    private fun fromLittleEndian(bytes: ByteArray): BigInteger {
        val reversed = ByteArray(bytes.size + 1)
        for (i in bytes.indices) {
            reversed[bytes.size - i] = bytes[i]
        }
        reversed[0] = 0
        return BigInteger(reversed)
    }

    private fun unhex(hex: String): ByteArray {
        val out = ByteArray(hex.length / 2)
        for (i in out.indices) {
            out[i] = hex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
        return out
    }

    /** 字节数组转小写十六进制，供日志与协议字段使用。 */
    public fun toHex(bytes: ByteArray): String {
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            sb.append(HEX[(b.toInt() shr 4) and 0x0F]).append(HEX[b.toInt() and 0x0F])
        }
        return sb.toString()
    }

    /** 十六进制字符串转字节数组，非法输入返回 null。 */
    public fun fromHex(hex: String): ByteArray? {
        if (hex.length % 2 != 0) return null
        val out = ByteArray(hex.length / 2)
        for (i in out.indices) {
            val hi = Character.digit(hex[i * 2], 16)
            val lo = Character.digit(hex[i * 2 + 1], 16)
            if (hi < 0 || lo < 0) return null
            out[i] = ((hi shl 4) or lo).toByte()
        }
        return out
    }

    private val HEX: CharArray = "0123456789abcdef".toCharArray()
}
