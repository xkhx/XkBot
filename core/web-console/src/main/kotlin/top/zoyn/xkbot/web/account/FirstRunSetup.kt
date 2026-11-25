package top.zoyn.xkbot.web.account

import java.security.MessageDigest
import java.security.SecureRandom

/**
 * 首次初始化：账号表为空时，用一次性安装码保护「创建第一个超级管理员」。
 *
 * - 构造时若 [AccountStore.needsSetup] 为 true，生成安装码（只存内存，每次启动重新生成），
 *   由 [top.zoyn.xkbot.web.WebConsoleServer] 打印到启动日志；初始化页要求填写它。
 *   这样即使控制台启动时已经能从外网访问，拿不到服务器日志的人也无法抢先注册管理员。
 * - [complete] 校验安装码后调用 [AccountStore.createFirstSuperadmin]；成功后安装码作废。
 * - 账号表一旦非空（初始化完成，或 `admin-token` 非默认时已自动建号），[required] 恒为 false。
 *
 * 安装码 16 位，取自去掉 0 / O / 1 / I 的 32 字符表（约 80 bit），按 4 位分组显示；
 * 比对时忽略大小写、横线和空白，常量时间比较。
 */
public class FirstRunSetup(
    private val accountStore: AccountStore,
    private val rng: SecureRandom = SecureRandom(),
) {

    @Volatile
    private var code: String? = if (accountStore.needsSetup()) generateCode(rng) else null

    /** 是否仍需初始化（有待用的安装码且账号表仍为空）。 */
    public val required: Boolean
        get() = code != null && accountStore.needsSetup()

    /** 待用的安装码（`XXXX-XXXX-XXXX-XXXX`）；不需要初始化时为 null。仅用于启动日志。 */
    public val pendingCode: String?
        get() = if (required) code else null

    /**
     * 校验安装码并创建第一个超级管理员。安装码错误时不检查用户名 / 密码，避免泄露规则以外的信息。
     */
    @Synchronized
    public fun complete(code: String, username: String, password: String): Result {
        val expected = this.code
        if (expected == null || !accountStore.needsSetup()) return Result.NotRequired
        if (!matches(code, expected)) return Result.BadCode
        val account = try {
            accountStore.createFirstSuperadmin(username, password)
        } catch (e: IllegalArgumentException) {
            return Result.Invalid(e.message ?: "用户名或密码不符合要求")
        } ?: return Result.NotRequired
        this.code = null
        return Result.Success(account)
    }

    /**
     * 重置：重新生成安装码并置为待用（用于 `/web reset confirm` 清空账号后回到初始化流程）。
     *
     * @return 新的安装码（`XXXX-XXXX-XXXX-XXXX`）
     */
    @Synchronized
    public fun reset(): String {
        val fresh = generateCode(rng)
        code = fresh
        return fresh
    }

    public sealed interface Result {
        public data class Success(public val account: Account) : Result
        /** 已初始化（账号表非空），不能再用安装码建号。 */
        public data object NotRequired : Result
        public data object BadCode : Result
        /** 安装码正确，但用户名 / 密码不符合规则；[message] 可直接展示。 */
        public data class Invalid(public val message: String) : Result
    }

    public companion object {
        private const val ALPHABET: String = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        private const val CODE_LENGTH: Int = 16
        private const val GROUP: Int = 4

        internal fun generateCode(rng: SecureRandom): String =
            (1..CODE_LENGTH)
                .map { ALPHABET[rng.nextInt(ALPHABET.length)] }
                .chunked(GROUP)
                .joinToString("-") { it.joinToString("") }

        /** 去掉横线 / 空白并转大写。 */
        internal fun normalize(raw: String): String =
            raw.filterNot { it == '-' || it.isWhitespace() }.uppercase()

        private fun matches(input: String, expected: String): Boolean =
            MessageDigest.isEqual(
                normalize(input).toByteArray(Charsets.UTF_8),
                normalize(expected).toByteArray(Charsets.UTF_8),
            )
    }
}
