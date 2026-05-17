package top.zoyn.xkbot.bootstrap;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DownloaderTest {

    @Test
    void verifyShaSkipsWhenExpectedIsBlank(@org.junit.jupiter.api.io.TempDir Path tmp) throws IOException {
        final Path file = tmp.resolve("empty.bin");
        try (OutputStream out = Files.newOutputStream(file)) {
            out.write(new byte[]{1, 2, 3});
        }
        assertTrue(Downloader.verifySha(file, ""));
        assertTrue(Downloader.verifySha(file, null));
    }

    @Test
    void verifyShaMatchesKnownDigest(@org.junit.jupiter.api.io.TempDir Path tmp) throws IOException {
        final Path file = tmp.resolve("hi.txt");
        Files.writeString(file, "hello");
        // SHA-256 of "hello" = 2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824
        final String expected = "2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824";
        assertTrue(Downloader.verifySha(file, expected));
        assertTrue(Downloader.verifySha(file, expected.toUpperCase()));
        assertFalse(Downloader.verifySha(file, "0".repeat(64)));
    }
}
