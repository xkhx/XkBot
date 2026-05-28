package top.zoyn.xkbot.app

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Test
import top.zoyn.xkbot.config.CooldownOverrideEntry
import top.zoyn.xkbot.config.DatabaseConfig
import top.zoyn.xkbot.config.ForwardWsConfig
import top.zoyn.xkbot.config.OneBotConfig
import top.zoyn.xkbot.config.ProtocolConfig
import top.zoyn.xkbot.config.ReverseWsConfig
import top.zoyn.xkbot.config.WebConsoleConfig
import top.zoyn.xkbot.config.XkBotConfig

class ConfigDtoMapperTest {

    @Test
    fun `mask 空字符串保持为空`() {
        assertEquals("", ConfigDtoMapper.mask(""))
    }

    @Test
    fun `mask change-me 保持原值（提示用户改 token）`() {
        assertEquals("change-me", ConfigDtoMapper.mask("change-me"))
    }

    @Test
    fun `mask 短串 4 位以内整体打码`() {
        assertEquals("****", ConfigDtoMapper.mask("abc"))
        assertEquals("****", ConfigDtoMapper.mask("abcd"))
    }

    @Test
    fun `mask 长串保留首 2 末 2`() {
        assertEquals("ab***yz", ConfigDtoMapper.mask("abcdefghijklmnopqrstuvwxyz"))
        // 边界：5 位
        assertEquals("ab***de", ConfigDtoMapper.mask("abcde"))
    }

    @Test
    fun `toConfigDto 把敏感字段全部打码 非敏感字段透传`() {
        val cfg = XkBotConfig(
            database = DatabaseConfig(
                driver = "h2",
                url = "jdbc:h2:./data/xkbot",
                user = "sa",
                password = "supersecret",
            ),
            protocol = ProtocolConfig(
                onebot = OneBotConfig(
                    forwardWs = ForwardWsConfig(
                        enabled = true,
                        url = "ws://127.0.0.1:6700",
                        accessToken = "forwardTokenAbc",
                    ),
                    reverseWs = ReverseWsConfig(
                        enabled = false,
                        accessToken = "reverseTokenXyz",
                    ),
                ),
            ),
            webConsole = WebConsoleConfig(
                adminToken = "verystrongtoken12345",
            ),
            cooldowns = mapOf(
                "admin-ops" to CooldownOverrideEntry(
                    window = "5s",
                    capacity = 1,
                    persistent = true,
                    strategy = "fixed_window",
                ),
            ),
        )

        val dto = ConfigDtoMapper.toConfigDto(cfg)

        // 敏感字段全部打码 + 与原值不相等
        assertNotEquals("supersecret", dto.database.password)
        assertEquals("su***et", dto.database.password)

        assertNotEquals("forwardTokenAbc", dto.protocol.onebot.forwardWs.accessToken)
        assertEquals("fo***bc", dto.protocol.onebot.forwardWs.accessToken)

        assertNotEquals("reverseTokenXyz", dto.protocol.onebot.reverseWs.accessToken)
        assertEquals("re***yz", dto.protocol.onebot.reverseWs.accessToken)

        assertNotEquals("verystrongtoken12345", dto.webConsole.adminToken)
        assertEquals("ve***45", dto.webConsole.adminToken)

        // 非敏感字段原样透传
        assertEquals("h2", dto.database.driver)
        assertEquals("jdbc:h2:./data/xkbot", dto.database.url)
        assertEquals("sa", dto.database.user)
        assertEquals(true, dto.protocol.onebot.forwardWs.enabled)
        assertEquals("ws://127.0.0.1:6700", dto.protocol.onebot.forwardWs.url)

        // cooldowns map 透传
        val cd = dto.cooldowns["admin-ops"]
        assertEquals("5s", cd?.window)
        assertEquals(1, cd?.capacity)
        assertEquals(true, cd?.persistent)
        assertEquals("fixed_window", cd?.strategy)
    }

    @Test
    fun `toConfigDto 空 token 保持为空`() {
        val cfg = XkBotConfig() // 全部默认；accessToken 默认是空串
        val dto = ConfigDtoMapper.toConfigDto(cfg)
        assertEquals("", dto.protocol.onebot.forwardWs.accessToken)
        assertEquals("", dto.protocol.onebot.reverseWs.accessToken)
        // database.password 默认空
        assertEquals("", dto.database.password)
    }

    @Test
    fun `toConfigDto adminToken 默认 change-me 保持原值`() {
        val cfg = XkBotConfig() // webConsole.adminToken 默认 "change-me"
        val dto = ConfigDtoMapper.toConfigDto(cfg)
        assertEquals("change-me", dto.webConsole.adminToken)
    }
}
