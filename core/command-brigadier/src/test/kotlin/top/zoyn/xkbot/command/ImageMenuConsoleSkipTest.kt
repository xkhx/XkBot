package top.zoyn.xkbot.command

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import top.zoyn.xkbot.api.bot.Bot
import top.zoyn.xkbot.api.bot.BotClient
import top.zoyn.xkbot.api.bot.MessageReceipt
import top.zoyn.xkbot.api.command.CommandSource
import top.zoyn.xkbot.api.command.ConsoleCommandSource
import top.zoyn.xkbot.api.command.CommandTreeEntry
import top.zoyn.xkbot.api.command.MenuEntry
import top.zoyn.xkbot.api.command.MenuFlag
import top.zoyn.xkbot.api.command.MenuRenderer
import top.zoyn.xkbot.api.command.MessageCommandSource
import top.zoyn.xkbot.api.event.PrivateMessageEvent
import top.zoyn.xkbot.api.message.Message
import top.zoyn.xkbot.api.message.MessageSegment
import top.zoyn.xkbot.api.permission.ContextSet
import top.zoyn.xkbot.api.permission.PermissionService
import top.zoyn.xkbot.api.permission.PermissionSubject
import top.zoyn.xkbot.api.permission.UserSubject

/**
 * 验证图片菜单只对消息源（群聊 / 私聊）启用，控制台总是走纯文字。
 *
 * 背景：[ConsoleCommandSource.reply] 通过 [Message.contentToString] 渲染消息段，
 * 图片段会被渲染成 `[图片]` 占位字符串，控制台用户无法实际查看图片，看到 `[图片]`
 * 反而会误以为是 bug。所以即便 `useImageMenu()=true`，控制台也不应走图片菜单。
 */
class ImageMenuConsoleSkipTest {

    /**
     * 控制台 source：即使 useImageMenu()=true，shouldUseImageMenu 必须返回 false。
     */
    @Test
    fun consoleSourceAlwaysSkipsImageMenu() {
        val registry = BrigadierCommandRegistry(
            menuRenderer = NeverCalledRenderer,
            useImageMenu = { true },
        )
        val source = ConsoleCommandSource(output = {})
        assertFalse(registry.shouldUseImageMenu(source))
    }

    /**
     * MessageCommandSource：useImageMenu()=true 时 shouldUseImageMenu 返回 true，
     * 关闭时返回 false。
     */
    @Test
    fun messageSourceFollowsUseImageMenuFlag() {
        val onRegistry = BrigadierCommandRegistry(
            menuRenderer = NeverCalledRenderer,
            useImageMenu = { true },
        )
        val offRegistry = BrigadierCommandRegistry(
            menuRenderer = NeverCalledRenderer,
            useImageMenu = { false },
        )

        val source = newMessageSource()
        assertTrue(onRegistry.shouldUseImageMenu(source))
        assertFalse(offRegistry.shouldUseImageMenu(source))
    }

    /**
     * 即便没注入 menuRenderer，shouldUseImageMenu 对 message 源的判定不受影响——
     * 真实"是否走图片"还要外面 `if (renderer != null && shouldUseImageMenu(source))`
     * 串起来。这里只验证 source 类型这一段语义。
     */
    @Test
    fun missingRendererDoesNotChangeFlagSemantics() {
        val registry = BrigadierCommandRegistry(useImageMenu = { true })
        assertTrue(registry.shouldUseImageMenu(newMessageSource()))
        assertFalse(registry.shouldUseImageMenu(ConsoleCommandSource(output = {})))
    }

    // -----------------------------------------------------------------
    // 测试夹具
    // -----------------------------------------------------------------

    /** 任何方法被调到都视为测试断言失败：本测试只需要触发判定，不应真正渲染。 */
    private object NeverCalledRenderer : MenuRenderer {
        override suspend fun renderOverview(title: String, entries: List<MenuEntry>): MessageSegment.Image? {
            error("renderOverview should not be invoked in this test")
        }

        override suspend fun renderTree(title: String, treeText: String): MessageSegment.Image? {
            error("renderTree should not be invoked in this test")
        }

        override suspend fun renderCommandTree(
            title: String,
            items: List<CommandTreeEntry>,
            subtitle: String?,
            flags: List<MenuFlag>,
        ): MessageSegment.Image? {
            error("renderCommandTree should not be invoked in this test")
        }
    }

    private fun newMessageSource(): MessageCommandSource {
        val bot = FakeBot()
        val event = PrivateMessageEvent(
            bot = bot,
            senderId = 10001L,
            senderNickname = "tester",
            message = Message.text("dummy"),
            messageId = "m-1",
        )
        return MessageCommandSource(
            bot = bot,
            event = event,
            subject = UserSubject(10001L),
            permissionService = AlwaysAllowService,
            segmentRefs = emptyList(),
        )
    }

    private class FakeBot : Bot {
        override val id: Long = 99999L
        override val platform: String = "test"
        override val client: BotClient = NoopClient
    }

    private object NoopClient : BotClient {
        override suspend fun sendPrivateMessage(userId: Long, message: Message): MessageReceipt =
            MessageReceipt(messageId = "x")

        override suspend fun sendGroupMessage(groupId: Long, message: Message): MessageReceipt =
            MessageReceipt(messageId = "x")
    }

    private object AlwaysAllowService : PermissionService {
        override suspend fun hasPermission(subject: PermissionSubject, node: String, ctx: ContextSet): Boolean = true

        override suspend fun setPermission(subject: PermissionSubject, node: String, value: Boolean, ctx: ContextSet) =
            error("not used")

        override suspend fun unsetPermission(subject: PermissionSubject, node: String, ctx: ContextSet) =
            error("not used")
    }
}
