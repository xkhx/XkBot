package top.zoyn.xkbot.permission.luckperms.lp

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import net.luckperms.api.util.Tristate
import org.slf4j.LoggerFactory
import java.util.Locale
import java.util.UUID

/**
 * 自家版本的"console sender"载体。
 *
 * 不依赖 LP `me.lucko.luckperms.standalone.app.integration.StandaloneSender`：
 * 它在 `standalone-app` 子模块、未 publishToMavenLocal，无法引用。
 * 这里直接定义自己的 contract，由 [BotSenderFactory] 包装为 LP `Sender`。
 *
 * 阶段 6b-2-B：固定一个全局 console 单例 [INSTANCE]：
 * - `getName` / `getUniqueId` 与 LP standalone 的 `StandaloneUser` 保持类似语义
 * - `hasPermission` 全 true（console 是 LP 内部权限唯一最高入口）
 * - `isConsole` 始终 true
 *
 * M6b-3 起会扩展为按 framework `CommandSource` 包装多实例。
 *
 * **类加载约束**：本类由 lp-CL 加载（`Component` / `Tristate` 在 lp-CL）。
 */
internal class BotConsoleSender private constructor() {

    private val log = LoggerFactory.getLogger("LuckPerms.Console")

    fun getName(): String = "ConsoleUser"

    fun getUniqueId(): UUID = CONSOLE_UUID

    fun sendMessage(component: Component) {
        // LP 把 banner / 命令输出发到 console sender。直接转纯文本走 SLF4J，便于和框架日志统一。
        log.info(PlainTextComponentSerializer.plainText().serialize(component))
    }

    fun getPermissionValue(@Suppress("UNUSED_PARAMETER") permission: String): Tristate = Tristate.TRUE

    fun hasPermission(@Suppress("UNUSED_PARAMETER") permission: String): Boolean = true

    fun isConsole(): Boolean = true

    fun getLocale(): Locale = Locale.getDefault()

    companion object {
        /** 与 LP standalone `StandaloneUser` 一致：用 `(0,0)` 作为 console UUID。 */
        private val CONSOLE_UUID: UUID = UUID(0L, 0L)
        val INSTANCE: BotConsoleSender = BotConsoleSender()
    }
}
