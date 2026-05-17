package top.zoyn.xkbot.bootstrap;

import java.net.URL;
import java.net.URLClassLoader;

/**
 * Parent-last 隔离 ClassLoader。
 *
 * <p>除了 {@code java.*}、{@code javax.*}、{@code sun.*}、{@code jdk.*}、{@code org.w3c.*}、
 * {@code org.xml.*} 等白名单之外，所有类先从自身 URL 中查找；找不到才委托父加载器，
 * 避免框架运行时类被父级 application classloader 上的同名 jar 污染。</p>
 */
public final class IsolatedClassLoader extends URLClassLoader {

    static {
        ClassLoader.registerAsParallelCapable();
    }

    private static final String[] WHITELIST_PREFIXES = new String[]{
        "java.",
        "javax.",
        "jdk.",
        "sun.",
        "com.sun.",
        "org.w3c.",
        "org.xml.",
        "org.ietf.jgss.",
    };

    public IsolatedClassLoader(final URL[] urls, final ClassLoader parent) {
        super("xkbot-isolated", urls, parent);
    }

    @Override
    protected Class<?> loadClass(final String name, final boolean resolve) throws ClassNotFoundException {
        synchronized (getClassLoadingLock(name)) {
            Class<?> loaded = findLoadedClass(name);
            if (loaded != null) {
                if (resolve) resolveClass(loaded);
                return loaded;
            }
            if (isWhitelisted(name)) {
                try {
                    loaded = getParent().loadClass(name);
                    if (resolve) resolveClass(loaded);
                    return loaded;
                } catch (final ClassNotFoundException ignored) {
                    // 继续尝试 self
                }
            }
            try {
                loaded = findClass(name);
                if (resolve) resolveClass(loaded);
                return loaded;
            } catch (final ClassNotFoundException primary) {
                // self 找不到再委托父加载器
                try {
                    loaded = super.loadClass(name, resolve);
                    return loaded;
                } catch (final ClassNotFoundException secondary) {
                    throw primary;
                }
            }
        }
    }

    private static boolean isWhitelisted(final String name) {
        for (final String prefix : WHITELIST_PREFIXES) {
            if (name.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }
}
