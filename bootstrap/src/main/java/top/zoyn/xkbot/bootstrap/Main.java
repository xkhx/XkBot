package top.zoyn.xkbot.bootstrap;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

/**
 * Bootstrap 启动入口。
 *
 * <p>流程：
 * <ol>
 *   <li>解析参数。</li>
 *   <li>读取 {@code META-INF/xkbot/libs.json}（外部 {@code ./libs.json} 优先）。</li>
 *   <li>解析依赖到 {@code libs/<group>/<artifact>/<version>/<artifact>-<version>.jar}。</li>
 *   <li>缺失或 {@code --update} 触发下载，按仓库顺序 fallback；下载完做 SHA-256 校验。</li>
 *   <li>扫描 {@code framework/} 目录，把所有 jar（框架自身模块产物）追加到 ClassLoader。</li>
 *   <li>用 {@link IsolatedClassLoader}（parent-last）加载所有 jar。</li>
 *   <li>反射调用 {@code mainClass.start(String[])}/{@code stop()}。</li>
 * </ol>
 */
public final class Main {

    private static final String EMBEDDED_MANIFEST = "META-INF/xkbot/libs.json";

    private static final AtomicReference<Class<?>> APP_MAIN_CLASS = new AtomicReference<>();
    private static final AtomicReference<IsolatedClassLoader> APP_LOADER = new AtomicReference<>();

    public static void main(final String[] rawArgs) {
        final Args args;
        try {
            args = Args.parse(rawArgs);
        } catch (final IllegalArgumentException ex) {
            BootstrapLogger.error("参数错误: {}", ex.getMessage());
            System.err.println(Args.usage());
            System.exit(2);
            return;
        }
        if (args.help()) {
            System.out.println(Args.usage());
            return;
        }

        final int exit;
        try {
            exit = run(args);
        } catch (final Exception ex) {
            BootstrapLogger.error("Bootstrap 启动失败", ex);
            System.exit(1);
            return;
        }
        System.exit(exit);
    }

    private static int run(final Args args) throws IOException, ReflectiveOperationException {
        final LibManifest manifest = loadManifest();
        BootstrapLogger.info(
            "XkBot bootstrap 启动 frameworkVersion={} javaTarget={}",
            manifest.frameworkVersion(),
            manifest.javaTarget()
        );

        final Path libsDir = args.libsDir().toAbsolutePath();
        Files.createDirectories(libsDir);

        final Downloader downloader = new Downloader(args.offline());
        final List<URL> urls = new ArrayList<>();
        for (final LibManifest.Dependency dep : manifest.dependencies()) {
            if (dep.optional()) {
                // 第一版：可选依赖（如 luckperms-common）只在文件已存在时加载，不主动下载。
                final Path target = libsDir.resolve(dep.relativePath());
                if (Files.exists(target)) {
                    urls.add(target.toUri().toURL());
                } else {
                    BootstrapLogger.info("跳过可选依赖 {}（未启用或未提供）", dep.coords());
                }
                continue;
            }
            final Path target = libsDir.resolve(dep.relativePath());
            if (args.update()) {
                Files.deleteIfExists(target);
            }
            downloader.ensure(dep, target, manifest.repositories());
            urls.add(target.toUri().toURL());
        }

        // 框架自身模块的 jar 没有发布到 Maven，开发期通过 framework/ 目录注入
        final Path frameworkDir = args.frameworkDir().toAbsolutePath();
        final List<URL> frameworkUrls = collectFrameworkJars(frameworkDir);
        if (frameworkUrls.isEmpty()) {
            BootstrapLogger.error(
                "未在 {} 找到任何框架 jar；请先运行 `gradlew :bootstrap:assembleRuntime`，"
                    + "或通过 --framework-dir 指定包含框架 jar 的目录",
                frameworkDir
            );
            return 3;
        }
        BootstrapLogger.info("从 {} 加载 {} 个框架 jar", frameworkDir, frameworkUrls.size());
        urls.addAll(frameworkUrls);

        final IsolatedClassLoader loader = new IsolatedClassLoader(
            urls.toArray(new URL[0]),
            ClassLoader.getPlatformClassLoader()
        );
        APP_LOADER.set(loader);

        final String entryClass = manifest.mainClass();
        BootstrapLogger.info("加载入口类 {}", entryClass);
        final Class<?> appMain = Class.forName(entryClass, true, loader);
        APP_MAIN_CLASS.set(appMain);

        Runtime.getRuntime().addShutdownHook(new Thread(Main::shutdown, "xkbot-shutdown"));

        // 切换线程上下文 ClassLoader 到 IsolatedClassLoader，让框架内部基于 ServiceLoader / TCCL 的
        // 第三方库（Hoplite Decoder、SLF4J ServiceProvider、kotlinx.serialization 反射等）能找到自己的实现。
        final Thread current = Thread.currentThread();
        final ClassLoader previousTccl = current.getContextClassLoader();
        current.setContextClassLoader(loader);
        final Method start = appMain.getMethod("start", String[].class);
        final Object result;
        try {
            result = start.invoke(null, (Object) args.toAppArgs());
        } finally {
            current.setContextClassLoader(previousTccl);
        }
        if (result instanceof Integer exit) {
            return exit;
        }
        return 0;
    }

    private static void shutdown() {
        final Class<?> appMain = APP_MAIN_CLASS.getAndSet(null);
        if (appMain == null) return;
        try {
            final Method stop = appMain.getMethod("stop");
            stop.invoke(null);
        } catch (final NoSuchMethodException ignored) {
            // app 可不实现 stop
        } catch (final ReflectiveOperationException ex) {
            final Throwable cause = ex instanceof InvocationTargetException ite ? ite.getTargetException() : ex;
            BootstrapLogger.error("调用 app stop 失败", cause);
        }
        final IsolatedClassLoader loader = APP_LOADER.getAndSet(null);
        if (loader != null) {
            try {
                loader.close();
            } catch (final IOException ignored) {
                // ignore
            }
        }
    }

    private static LibManifest loadManifest() throws IOException {        // 优先用工作目录下的 ./libs.json 覆盖
        final Path external = Path.of("libs.json");
        if (Files.isRegularFile(external)) {
            BootstrapLogger.info("使用外部 libs.json: {}", external.toAbsolutePath());
            return LibManifest.fromJson(Files.readString(external, StandardCharsets.UTF_8));
        }
        try (InputStream in = Main.class.getClassLoader().getResourceAsStream(EMBEDDED_MANIFEST)) {
            if (in == null) {
                throw new IOException("Bootstrap jar 内未包含 " + EMBEDDED_MANIFEST);
            }
            return LibManifest.fromJson(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    /**
     * 扫描指定目录下所有 {@code *.jar}（不递归），按文件名稳定排序。
     *
     * <p>用于把框架自身模块（如 {@code xkbot-app}、{@code xkbot-core-impl}）的产物
     * 注入到 {@link IsolatedClassLoader}。当 {@code dir} 不存在时返回空列表。</p>
     */
    static List<URL> collectFrameworkJars(final Path dir) throws IOException {
        if (!Files.isDirectory(dir)) {
            return List.of();
        }
        final List<URL> urls = new ArrayList<>();
        try (Stream<Path> stream = Files.list(dir)) {
            final List<Path> jars = stream
                .filter(Files::isRegularFile)
                .filter(p -> {
                    final String name = p.getFileName().toString().toLowerCase();
                    return name.endsWith(".jar");
                })
                .sorted(Comparator.comparing(p -> p.getFileName().toString()))
                .toList();
            for (final Path jar : jars) {
                urls.add(jar.toUri().toURL());
            }
        }
        return urls;
    }
}
