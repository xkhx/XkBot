package top.zoyn.xkbot.bootstrap;

/**
 * Bootstrap 内部极简日志器。
 *
 * 仅用 JDK API。所有输出走 stderr，避免与业务 stdout 混在一起。
 */
final class BootstrapLogger {

    private static final String NAME = "xkbot-bootstrap";

    private BootstrapLogger() {
    }

    static void info(final String fmt, final Object... args) {
        System.err.println("[" + NAME + "] [INFO ] " + format(fmt, args));
    }

    static void warn(final String fmt, final Object... args) {
        System.err.println("[" + NAME + "] [WARN ] " + format(fmt, args));
    }

    static void error(final String fmt, final Object... args) {
        System.err.println("[" + NAME + "] [ERROR] " + format(fmt, args));
    }

    static void error(final String message, final Throwable cause) {
        System.err.println("[" + NAME + "] [ERROR] " + message);
        cause.printStackTrace(System.err);
    }

    private static String format(final String fmt, final Object... args) {
        if (args == null || args.length == 0) {
            return fmt;
        }
        // 极简的 {} 占位符替换，避免引入 SLF4J
        final StringBuilder sb = new StringBuilder(fmt.length() + 32);
        int argIndex = 0;
        for (int i = 0; i < fmt.length(); i++) {
            final char c = fmt.charAt(i);
            if (c == '{' && i + 1 < fmt.length() && fmt.charAt(i + 1) == '}' && argIndex < args.length) {
                sb.append(args[argIndex++]);
                i++;
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }
}
