package top.zoyn.xkbot.permission.luckperms

/**
 * 把 Minecraft legacy color code（`§x` 格式）转成 ANSI 转义码，用于控制台彩色输出。
 *
 * 参考 LuckPerms-Mirai 的 `ansi.kt`，但不依赖 Jansi API（直接写 ANSI 字面量），
 * 因为 Jansi 在 framework-CL 侧已经 `AnsiConsole.systemInstall()` 过了，终端已经
 * 能正确解释 ANSI 转义码。
 *
 * 用法: 
 * - [translateToAnsi]: 把 `§a`, `§c` 等替换成 ANSI 颜色，末尾追加 RESET。
 * - [stripLegacyColor]: 把 `§x` 全部去掉，输出纯文本。
 */
internal object LegacyColorTranslator {

    private const val SECTION = '\u00A7'
    private const val ESC = "\u001b"
    private const val RESET = "$ESC[0m"

    // Minecraft legacy color code → ANSI 转义码映射
    // 参考 https://minecraft.wiki/w/Formatting_codes + LP-Mirai ansi.kt
    private val REPLACEMENTS: Map<Char, String> = buildMap {
        put('0', "$ESC[30m")       // BLACK
        put('1', "$ESC[34m")       // DARK_BLUE
        put('2', "$ESC[32m")       // DARK_GREEN
        put('3', "$ESC[36m")       // DARK_AQUA
        put('4', "$ESC[31m")       // DARK_RED
        put('5', "$ESC[35m")       // DARK_PURPLE
        put('6', "$ESC[33m")       // GOLD
        put('7', "$ESC[37m")       // GRAY
        put('8', "$ESC[90m")       // DARK_GRAY
        put('9', "$ESC[94m")       // BLUE
        put('a', "$ESC[92m")       // GREEN
        put('b', "$ESC[96m")       // AQUA
        put('c', "$ESC[91m")       // RED
        put('d', "$ESC[95m")       // LIGHT_PURPLE
        put('e', "$ESC[93m")       // YELLOW
        put('f', "$ESC[97m")       // WHITE
        put('k', "$ESC[5m")        // MAGIC (blink)
        put('l', "$ESC[1m")        // BOLD
        put('m', "$ESC[9m")        // STRIKETHROUGH
        put('n', "$ESC[4m")        // UNDERLINE
        put('o', "$ESC[3m")        // ITALIC
        put('r', RESET)            // RESET
    }

    private val LEGACY_PATTERN = Regex("$SECTION[0-9a-fk-or]", RegexOption.IGNORE_CASE)

    /**
     * 把 legacy `§x` color code 替换成 ANSI 转义码，末尾追加 RESET 保证终端状态干净。
     */
    fun translateToAnsi(input: String): String {
        if (!input.contains(SECTION)) return input
        val result = LEGACY_PATTERN.replace(input) { match ->
            val code = match.value[1].lowercaseChar()
            REPLACEMENTS[code] ?: ""
        }
        return result + RESET
    }

    /**
     * 去掉所有 legacy `§x` color code，输出纯文本。
     */
    fun stripLegacyColor(input: String): String {
        if (!input.contains(SECTION)) return input
        return LEGACY_PATTERN.replace(input, "")
    }
}
