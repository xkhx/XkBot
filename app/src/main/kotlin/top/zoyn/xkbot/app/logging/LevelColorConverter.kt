package top.zoyn.xkbot.app.logging

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.pattern.color.ANSIConstants
import ch.qos.logback.core.pattern.color.ForegroundCompositeConverterBase

/**
 * 自定义 logback level 着色 converter，按 docs/LOGGING-FORMAT-IMPLEMENTATION-TASK.md §2 配色: 
 *
 * - INFO   绿
 * - WARN   黄
 * - ERROR  红
 * - 其它级别（DEBUG / TRACE）用默认前景色，避免压暗其它输出
 *
 * 与 logback 内置 [`%highlight`][ch.qos.logback.classic.PatternLayout] 不同的是，
 * 内置规则把 INFO 留作"无色"且 ERROR 用 boldRed，不符合本项目的"INFO 也要有颜色"诉求；
 * 自定义 converter 让规则与可读性更可控。
 *
 * 在 `logback.xml` 中通过 `<conversionRule>` 注册为 `levelcolor`，pattern 内可直接用
 * `%levelcolor(...)` 包裹要着色的内容。仅作用于真实终端: [ForegroundCompositeConverterBase]
 * 输出 ANSI 序列，文件 appender 不引用本 converter 即可保持纯文本。
 */
public class LevelColorConverter : ForegroundCompositeConverterBase<ILoggingEvent>() {
    override fun getForegroundColorCode(event: ILoggingEvent): String = when (event.level.toInt()) {
        Level.ERROR_INT -> ANSIConstants.RED_FG
        Level.WARN_INT -> ANSIConstants.YELLOW_FG
        Level.INFO_INT -> ANSIConstants.GREEN_FG
        else -> ANSIConstants.DEFAULT_FG
    }
}
