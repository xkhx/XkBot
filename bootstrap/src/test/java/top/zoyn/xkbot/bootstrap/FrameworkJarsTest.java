package top.zoyn.xkbot.bootstrap;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link Main#collectFrameworkJars(Path)} 单元测试。
 */
class FrameworkJarsTest {

    @Test
    void missingDirectoryReturnsEmpty(@TempDir final Path tmp) throws Exception {
        final Path notExist = tmp.resolve("framework");
        assertEquals(List.of(), Main.collectFrameworkJars(notExist));
    }

    @Test
    void onlyJarsAreCollectedAndSorted(@TempDir final Path framework) throws Exception {
        // 创建几个文件：3 个 jar、1 个非 jar、1 个子目录（应被忽略）
        Files.createFile(framework.resolve("zeta.jar"));
        Files.createFile(framework.resolve("alpha.jar"));
        Files.createFile(framework.resolve("middle.jar"));
        Files.createFile(framework.resolve("readme.txt"));
        Files.createDirectory(framework.resolve("nested"));
        Files.createFile(framework.resolve("nested").resolve("ignored.jar"));

        final List<URL> urls = Main.collectFrameworkJars(framework);
        assertEquals(3, urls.size(), "只有顶层 *.jar 应被收集");

        // 应按文件名稳定排序（按 String 自然顺序：alpha < middle < zeta）
        assertTrue(urls.get(0).toString().endsWith("alpha.jar"));
        assertTrue(urls.get(1).toString().endsWith("middle.jar"));
        assertTrue(urls.get(2).toString().endsWith("zeta.jar"));
    }

    @Test
    void emptyDirectoryReturnsEmpty(@TempDir final Path framework) throws Exception {
        assertEquals(List.of(), Main.collectFrameworkJars(framework));
    }
}
