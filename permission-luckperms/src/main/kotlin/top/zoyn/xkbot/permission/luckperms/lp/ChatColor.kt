package top.zoyn.xkbot.permission.luckperms.lp

import java.util.regex.Pattern

/**
 * Minecraft legacy color codes（§x 格式）。
 *
 * 移植自 LuckPerms-Mirai (io.github.karlatemp.luckperms.mirai.util.ChatColor)，
 * 仅保留颜色/格式枚举与 strip / translate 工具方法。
 */
internal enum class ChatColor(val code: Char, val intCode: Int, val isFormat: Boolean = false) {
    BLACK('0', 0x00),
    DARK_BLUE('1', 0x01),
    DARK_GREEN('2', 0x02),
    DARK_AQUA('3', 0x03),
    DARK_RED('4', 0x04),
    DARK_PURPLE('5', 0x05),
    GOLD('6', 0x06),
    GRAY('7', 0x07),
    DARK_GRAY('8', 0x08),
    BLUE('9', 0x09),
    GREEN('a', 0x0A),
    AQUA('b', 0x0B),
    RED('c', 0x0C),
    LIGHT_PURPLE('d', 0x0D),
    YELLOW('e', 0x0E),
    WHITE('f', 0x0F),
    MAGIC('k', 0x10, true),
    BOLD('l', 0x11, true),
    STRIKETHROUGH('m', 0x12, true),
    UNDERLINE('n', 0x13, true),
    ITALIC('o', 0x14, true),
    RESET('r', 0x15);

    val isColor: Boolean get() = !isFormat && this != RESET

    private val asString: String = String(charArrayOf('\u00A7', code))
    override fun toString(): String = asString

    companion object {
        const val COLOR_CHAR: Char = '\u00A7'
        private val STRIP_COLOR_PATTERN: Pattern = Pattern.compile("(?i)$COLOR_CHAR[0-9A-FK-ORX]")
        private val BY_CHAR: Map<Char, ChatColor> = entries.associateBy { it.code }

        fun getByChar(code: Char): ChatColor? = BY_CHAR[code]

        fun stripColor(input: String): String =
            STRIP_COLOR_PATTERN.matcher(input).replaceAll("")
    }
}
