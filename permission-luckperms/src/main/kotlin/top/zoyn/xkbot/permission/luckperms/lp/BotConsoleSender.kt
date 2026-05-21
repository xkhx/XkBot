package top.zoyn.xkbot.permission.luckperms.lp

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer
import net.luckperms.api.util.Tristate
import org.slf4j.LoggerFactory
import java.util.Locale
import java.util.UUID

/**
 * XkBot 适配器侧的 LP `Sender` 内部载体。
 *
 * 不依赖 LP `me.lucko.luckperms.standalone.app.integration.StandaloneSender`：
 * 它在 `standalone-app` 子模块、未 publishToMavenLocal，无法引用。
 * 这里直接定义自己的 contract，由 [top.zoyn.xkbot.permission.luckperms.lp.lpstub.BotSenderFactory]
 * 包装为 LP 内部 `Sender`。
 *
 * 角色（C-3 起）：
 * - **console**：全局单例 [INSTANCE]，hasPermission 永真，sendMessage 走 SLF4J，isConsole=true。
 * - **framework 命令源 wrapper**：[wrap] 工厂构造每个命令源的实例，所有外部行为通过 lambda
 *   注入（lambda 跨 CL 共享，`String` / `UUID` 也跨 CL 共享）。M6b-4 `/lp` 命令路径会用到。
 *
 * **类加载约束**：本类由 lp-CL 加载（`Component` / `Tristate` 在 lp-CL）。
 *
 * **颜色输出**：[sendMessage] 使用 [LegacyComponentSerializer.legacySection] 把 Adventure
 * Component 序列化为 `§x` legacy color code 字符串（与 LP standalone / Bukkit 一致）。
 * framework 侧 [top.zoyn.xkbot.permission.luckperms.LpCommandHandler] 负责把 `§x` 转成
 * ANSI 转义码（控制台）或 strip（群聊/私聊）。
 */
internal class BotConsoleSender private constructor(
    private val name: String,
    private val uniqueId: UUID,
    private val isConsoleFlag: Boolean,
    private val replySink: (String) -> Unit,
    private val permissionCheckSink: (String) -> String, // "TRUE"/"FALSE"/"UNDEFINED"
) {

    fun getName(): String = name

    fun getUniqueId(): UUID = uniqueId

    fun sendMessage(component: Component) {
        // 用 legacy section (§) 序列化，保留颜色信息。
        val legacy = LegacyComponentSerializer.legacySection().serialize(component)
        // 控制台 INSTANCE 的 replySink 走 SLF4J，需要把 §x 转成 ANSI 让 logback 控制台输出有颜色。
        // framework 命令源 wrapper 的 replySink 由 LpCommandHandler 在 reply 前自行处理。
        replySink(if (isConsoleFlag) translateLegacyToAnsi(legacy) else legacy)
    }

    fun getPermissionValue(permission: String): Tristate =
        when (permissionCheckSink(permission)) {
            "TRUE" -> Tristate.TRUE
            "FALSE" -> Tristate.FALSE
            else -> Tristate.UNDEFINED
        }

    fun hasPermission(permission: String): Boolean = getPermissionValue(permission) == Tristate.TRUE

    fun isConsole(): Boolean = isConsoleFlag

    fun getLocale(): Locale = Locale.getDefault()

    companion object {
        /** 与 LP standalone `StandaloneUser` 一致：用 `(0,0)` 作为 console UUID。 */
        private val CONSOLE_UUID: UUID = UUID(0L, 0L)

        private val consoleLog = LoggerFactory.getLogger("LuckPerms.Console")

        // ---- legacy §x → ANSI 转换（内联在 lp-CL，不依赖 framework-CL 的 LegacyColorTranslator） ----
        private const val ESC = "\u001b"
        private const val ANSI_RESET = "$ESC[0m"
        private val LEGACY_REGEX = Regex("\u00A7[0-9a-fk-or]", RegexOption.IGNORE_CASE)
        private val ANSI_MAP: Map<Char, String> = mapOf(
            '0' to "$ESC[30m", '1' to "$ESC[34m", '2' to "$ESC[32m", '3' to "$ESC[36m",
            '4' to "$ESC[31m", '5' to "$ESC[35m", '6' to "$ESC[33m", '7' to "$ESC[37m",
            '8' to "$ESC[90m", '9' to "$ESC[94m", 'a' to "$ESC[92m", 'b' to "$ESC[96m",
            'c' to "$ESC[91m", 'd' to "$ESC[95m", 'e' to "$ESC[93m", 'f' to "$ESC[97m",
            'k' to "$ESC[5m", 'l' to "$ESC[1m", 'm' to "$ESC[9m",
            'n' to "$ESC[4m", 'o' to "$ESC[3m", 'r' to ANSI_RESET,
        )

        private fun translateLegacyToAnsi(input: String): String {
            if (!input.contains('\u00A7')) return input
            return LEGACY_REGEX.replace(input) { match ->
                ANSI_MAP[match.value[1].lowercaseChar()] ?: ""
            } + ANSI_RESET
        }

        /** Console 单例：sendMessage 走 SLF4J INFO，hasPermission 永真。 */
        val INSTANCE: BotConsoleSender = BotConsoleSender(
            name = "ConsoleUser",
            uniqueId = CONSOLE_UUID,
            isConsoleFlag = true,
            replySink = { line -> consoleLog.info(line) },
            permissionCheckSink = { _ -> "TRUE" },
        )

        /**
         * 给 framework 命令源构造一个 wrapper。
         *
         * @param uniqueId 由 [top.zoyn.xkbot.permission.luckperms.LuckPermsSubjectMapper.uuidOf] 派生
         * @param name 显示名（昵称 / "QQ-User-<id>" 等）
         * @param isConsole 是否为控制台来源
         * @param replySink LP `sendMessage(Component)` → 把渲染后 legacy color string 送回 framework
         * @param permissionCheckSink LP `hasPermission(node)` → 走 framework `PermissionService`
         */
        fun wrap(
            uniqueId: UUID,
            name: String,
            isConsole: Boolean,
            replySink: (String) -> Unit,
            permissionCheckSink: (String) -> String,
        ): BotConsoleSender = BotConsoleSender(
            name = name,
            uniqueId = uniqueId,
            isConsoleFlag = isConsole,
            replySink = replySink,
            permissionCheckSink = permissionCheckSink,
        )
    }
}
