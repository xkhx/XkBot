package top.zoyn.xkbot.bootstrap;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;

/**
 * 依赖下载器。
 *
 * <p>使用 JDK {@link HttpClient} 串行尝试每个仓库；下载完成后做 SHA-256 校验，失败则删除并重试一次。</p>
 */
public final class Downloader {

    private final HttpClient client;
    private final boolean offline;

    public Downloader(final boolean offline) {
        this.offline = offline;
        this.client = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NORMAL)
            .connectTimeout(Duration.ofSeconds(30))
            .build();
    }

    /**
     * 下载依赖。如果文件已存在且 SHA 匹配则跳过；离线模式下缺失文件会抛错。
     */
    public void ensure(final LibManifest.Dependency dep, final Path target, final List<String> repositories) throws IOException {
        if (Files.exists(target)) {
            if (verifySha(target, dep.sha256())) {
                return;
            }
            BootstrapLogger.warn("依赖 {} 已存在但 SHA-256 不匹配，删除后重新下载", dep.coords());
            Files.deleteIfExists(target);
        }
        if (offline) {
            throw new IOException("离线模式下缺失依赖: " + dep.coords() + " (期望路径: " + target + ")");
        }
        Files.createDirectories(target.getParent());

        IOException lastFailure = null;
        for (final String repo : repositories) {
            final String url = joinUrl(repo, dep.relativePath());
            try {
                downloadOnce(url, target);
                if (!verifySha(target, dep.sha256())) {
                    Files.deleteIfExists(target);
                    BootstrapLogger.warn("依赖 {} 来自 {} 的 SHA-256 不匹配，尝试下一仓库", dep.coords(), repo);
                    lastFailure = new IOException("SHA-256 不匹配: " + dep.coords());
                    continue;
                }
                BootstrapLogger.info("已下载 {} 来自 {}", dep.coords(), repo);
                return;
            } catch (final IOException ex) {
                BootstrapLogger.warn("从 {} 下载 {} 失败: {}", repo, dep.coords(), ex.getMessage());
                lastFailure = ex;
            } catch (final InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new IOException("下载被中断", ex);
            }
        }
        if (lastFailure != null) {
            throw new IOException("所有仓库都无法获取依赖 " + dep.coords(), lastFailure);
        }
        throw new IOException("没有可用仓库用于下载 " + dep.coords());
    }

    private void downloadOnce(final String url, final Path target) throws IOException, InterruptedException {
        final HttpRequest request = HttpRequest.newBuilder()
            .uri(URI.create(url))
            .timeout(Duration.ofMinutes(2))
            .GET()
            .build();
        final Path tmp = target.resolveSibling(target.getFileName() + ".part");
        Files.deleteIfExists(tmp);

        final HttpResponse<InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
        if (response.statusCode() / 100 != 2) {
            response.body().close();
            throw new IOException("HTTP " + response.statusCode() + " 来自 " + url);
        }
        try (InputStream in = response.body();
             OutputStream out = Files.newOutputStream(tmp)) {
            in.transferTo(out);
        }
        Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    /**
     * 校验 SHA-256。期望值为空时不校验，返回 true。
     */
    public static boolean verifySha(final Path file, final String expected) throws IOException {
        if (expected == null || expected.isBlank()) {
            return true;
        }
        try {
            final MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (InputStream in = Files.newInputStream(file)) {
                final byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) {
                    digest.update(buf, 0, n);
                }
            }
            final String actual = HexFormat.of().formatHex(digest.digest());
            return actual.equalsIgnoreCase(expected.trim());
        } catch (final NoSuchAlgorithmException ex) {
            throw new IOException("SHA-256 算法不可用", ex);
        }
    }

    private static String joinUrl(final String base, final String rel) {
        if (base.endsWith("/")) {
            return base + rel;
        }
        return base + "/" + rel;
    }
}
