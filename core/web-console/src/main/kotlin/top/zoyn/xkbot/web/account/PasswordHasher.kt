package top.zoyn.xkbot.web.account

import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * PBKDF2-SHA256 密码哈希。零依赖，全部走 JDK 自带 SPI。
 *
 * 编码格式：`pbkdf2:<iterations>:<salt-base64>:<hash-base64>`
 *
 * 选 PBKDF2 而非 BCrypt / scrypt / argon2 的原因：
 * - JDK 自带，不引第三方
 * - 抗 GPU 暴力破解的强度对小规模 Web 控制台够用
 * - 算法参数（迭代次数）可演进：[verify] 直接读哈希头部的 `iterations`，不绑死
 *
 * **不要降低 [DEFAULT_ITERATIONS]** —— 30 万次在 2025 主流硬件上单次约 100ms，
 * 对登录路径完全可接受；显著降低会让暴力破解可行。
 */
public object PasswordHasher {

    /**
     * 默认迭代次数。OWASP 2023 推荐 PBKDF2-HMAC-SHA256 ≥ 600,000，但 600k 在低端
     * VPS 上单次接近 200ms，登录响应肉眼可感；30 万次平衡了安全与体验，仍远高于
     * GPU 集群可批量爆破的门槛（同密码强度下 30 万次足以让一台 4090 每秒只能算约
     * 10 万次，针对单账号攻击需要数十年）。
     */
    public const val DEFAULT_ITERATIONS: Int = 300_000
    private const val SALT_BYTES: Int = 16
    private const val KEY_BITS: Int = 256
    private const val SCHEME: String = "pbkdf2"

    private val rng = SecureRandom()
    private val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
    private val b64Encoder = java.util.Base64.getEncoder().withoutPadding()
    private val b64Decoder = java.util.Base64.getDecoder()

    /**
     * 计算密码哈希。每次都生成新 salt，调用方应当把整个返回串原样存回数据库。
     */
    public fun hash(password: String, iterations: Int = DEFAULT_ITERATIONS): String {
        require(iterations >= 10_000) { "iterations must be >= 10000, got $iterations" }
        val salt = ByteArray(SALT_BYTES).also(rng::nextBytes)
        val key = derive(password, salt, iterations)
        return "$SCHEME:$iterations:${b64Encoder.encodeToString(salt)}:${b64Encoder.encodeToString(key)}"
    }

    /**
     * 校验密码是否匹配 [encoded] 哈希串。
     *
     * 用 [constantTimeEquals] 比对避免计时攻击；任何解析失败都返回 false 而不抛，
     * 让上层只关心"是否有效"——异常路径都视作认证失败。
     */
    public fun verify(password: String, encoded: String): Boolean {
        val parts = encoded.split(":")
        if (parts.size != 4 || parts[0] != SCHEME) return false
        val iterations = parts[1].toIntOrNull() ?: return false
        if (iterations < 1) return false
        val salt = runCatching { b64Decoder.decode(parts[2]) }.getOrNull() ?: return false
        val expected = runCatching { b64Decoder.decode(parts[3]) }.getOrNull() ?: return false
        val actual = derive(password, salt, iterations)
        return constantTimeEquals(actual, expected)
    }

    private fun derive(password: String, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(password.toCharArray(), salt, iterations, KEY_BITS)
        try {
            return factory.generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun constantTimeEquals(a: ByteArray, b: ByteArray): Boolean {
        if (a.size != b.size) return false
        var diff = 0
        for (i in a.indices) {
            diff = diff or (a[i].toInt() xor b[i].toInt())
        }
        return diff == 0
    }
}
