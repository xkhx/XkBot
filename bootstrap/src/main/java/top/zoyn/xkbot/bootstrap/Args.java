package top.zoyn.xkbot.bootstrap;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Bootstrap 命令行参数。
 *
 * <p>支持的参数：
 * <ul>
 *   <li>{@code --config <path>}：主配置文件路径，默认 {@code ./config.conf}</li>
 *   <li>{@code --plugins-dir <path>}：插件目录，默认 {@code ./plugins}</li>
 *   <li>{@code --libs-dir <path>}：依赖落地目录，默认 {@code ./libs}</li>
 *   <li>{@code --framework-dir <path>}：框架自身 jar 所在目录，默认 {@code ./framework}；目录下所有 jar 都会加入 ClassLoader</li>
 *   <li>{@code --offline}：离线模式，不进行任何网络下载</li>
 *   <li>{@code --update}：强制重新下载所有依赖</li>
 *   <li>{@code --help}：显示帮助</li>
 * </ul>
 */
public final class Args {

    private final Path configPath;
    private final Path pluginsDir;
    private final Path libsDir;
    private final Path frameworkDir;
    private final boolean offline;
    private final boolean update;
    private final boolean help;
    private final List<String> remaining;

    private Args(
        final Path configPath,
        final Path pluginsDir,
        final Path libsDir,
        final Path frameworkDir,
        final boolean offline,
        final boolean update,
        final boolean help,
        final List<String> remaining
    ) {
        this.configPath = configPath;
        this.pluginsDir = pluginsDir;
        this.libsDir = libsDir;
        this.frameworkDir = frameworkDir;
        this.offline = offline;
        this.update = update;
        this.help = help;
        this.remaining = Collections.unmodifiableList(remaining);
    }

    public static Args parse(final String[] args) {
        Path configPath = Paths.get("config.conf");
        Path pluginsDir = Paths.get("plugins");
        Path libsDir = Paths.get("libs");
        Path frameworkDir = Paths.get("framework");
        boolean offline = false;
        boolean update = false;
        boolean help = false;
        final List<String> remaining = new ArrayList<>();

        for (int i = 0; i < args.length; i++) {
            final String token = args[i];
            switch (token) {
                case "--config":
                    configPath = requireValue(args, ++i, token);
                    break;
                case "--plugins-dir":
                    pluginsDir = requireValue(args, ++i, token);
                    break;
                case "--libs-dir":
                    libsDir = requireValue(args, ++i, token);
                    break;
                case "--framework-dir":
                    frameworkDir = requireValue(args, ++i, token);
                    break;
                case "--offline":
                    offline = true;
                    break;
                case "--update":
                    update = true;
                    break;
                case "--help":
                case "-h":
                    help = true;
                    break;
                default:
                    remaining.add(token);
                    break;
            }
        }
        return new Args(configPath, pluginsDir, libsDir, frameworkDir, offline, update, help, remaining);
    }

    private static Path requireValue(final String[] args, final int index, final String flag) {
        if (index >= args.length) {
            throw new IllegalArgumentException("参数 " + flag + " 缺少取值");
        }
        return Paths.get(args[index]);
    }

    public static String usage() {
        return String.join(
            System.lineSeparator(),
            "用法：java -jar xkbot-bootstrap.jar [选项] [-- 应用参数]",
            "",
            "选项：",
            "  --config <path>        主配置文件路径，默认 ./config.conf",
            "  --plugins-dir <path>   插件目录，默认 ./plugins",
            "  --libs-dir <path>      依赖落地目录，默认 ./libs",
            "  --framework-dir <path> 框架自身 jar 目录，默认 ./framework；目录下全部 jar 都会加入 classpath",
            "  --offline              离线模式，不下载缺失依赖",
            "  --update               强制重新下载所有依赖",
            "  -h, --help             显示帮助"
        );
    }

    public Path configPath() {
        return configPath;
    }

    public Path pluginsDir() {
        return pluginsDir;
    }

    public Path libsDir() {
        return libsDir;
    }

    public Path frameworkDir() {
        return frameworkDir;
    }

    public boolean offline() {
        return offline;
    }

    public boolean update() {
        return update;
    }

    public boolean help() {
        return help;
    }

    public List<String> remaining() {
        return remaining;
    }

    /**
     * 透传给应用层的最终参数列表，把已解析的 bootstrap 参数还原为字符串。
     */
    public String[] toAppArgs() {
        final List<String> tokens = new ArrayList<>();
        tokens.add("--config");
        tokens.add(configPath.toString());
        tokens.add("--plugins-dir");
        tokens.add(pluginsDir.toString());
        tokens.addAll(remaining);
        return tokens.toArray(new String[0]);
    }
}
