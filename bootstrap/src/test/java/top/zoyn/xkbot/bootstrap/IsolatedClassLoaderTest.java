package top.zoyn.xkbot.bootstrap;

import org.junit.jupiter.api.Test;

import java.net.URL;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

class IsolatedClassLoaderTest {

    @Test
    void whitelistedClassesGoToPlatform() throws Exception {
        try (IsolatedClassLoader cl = new IsolatedClassLoader(new URL[0], ClassLoader.getPlatformClassLoader())) {
            // 白名单类应能从 platform classloader 解析回 JDK 自带类
            assertSame(String.class, cl.loadClass("java.lang.String"));
            assertSame(java.util.HashMap.class, cl.loadClass("java.util.HashMap"));
        }
    }

    @Test
    void unknownClassThrows() throws Exception {
        try (IsolatedClassLoader cl = new IsolatedClassLoader(new URL[0], ClassLoader.getPlatformClassLoader())) {
            assertThrows(ClassNotFoundException.class, () -> cl.loadClass("does.not.Exist"));
        }
    }

    @Test
    void parentLastFallsBackToParentForNonWhitelisted() throws Exception {
        // 没有任何 URL 时，非白名单类应 fallback 给父加载器，再抛 CNFE。
        try (IsolatedClassLoader cl = new IsolatedClassLoader(new URL[0], ClassLoader.getPlatformClassLoader())) {
            assertThrows(ClassNotFoundException.class, () -> cl.loadClass("top.zoyn.xkbot.app.NotExisting"));
        }
    }
}
