package com.example.aikb.service;

import com.example.aikb.common.BizException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 存储路径兼容性：新数据只存文件名，历史数据存宿主机绝对路径，两者都要能定位到文件。
 */
class UploadStorageTest {

    @TempDir
    Path tempDir;

    private UploadStorage storage;

    @BeforeEach
    void setUp() throws Exception {
        storage = new UploadStorage();
        Field field = UploadStorage.class.getDeclaredField("uploadDir");
        field.setAccessible(true);
        field.set(storage, tempDir.toString());
    }

    @AfterEach
    void tearDown() {
        storage = null;
    }

    @Test
    void storeReturnsRelativeFileNameOnly() throws IOException {
        String name = storage.store("md", "# 标题\n正文".getBytes(StandardCharsets.UTF_8));

        assertFalse(name.contains("/"));
        assertFalse(name.contains("\\"));
        assertTrue(name.endsWith(".md"));
        assertTrue(Files.isRegularFile(tempDir.resolve(name)));
    }

    @Test
    void resolveReadsRelativeName() throws IOException {
        Files.writeString(tempDir.resolve("a1b2.md"), "内容");

        assertEquals(tempDir.resolve("a1b2.md"), storage.resolve("a1b2.md"));
    }

    @Test
    void resolveFallsBackToUploadDirForLegacyAbsolutePath() throws IOException {
        Files.writeString(tempDir.resolve("legacy.pdf"), "内容");

        Path resolved = storage.resolve("D:\\project\\ai-kb-agent\\uploads\\legacy.pdf");

        assertEquals(tempDir.resolve("legacy.pdf"), resolved);
    }

    @Test
    void resolveThrowsWhenFileMissing() {
        BizException error = assertThrows(BizException.class,
                () -> storage.resolve("D:\\nowhere\\uploads\\missing.pdf"));

        assertTrue(error.getMessage().contains("missing.pdf"));
    }

    @Test
    void basenameWorksForBothSeparators() {
        assertEquals("x.pdf", UploadStorage.basename("D:\\project\\uploads\\x.pdf"));
        assertEquals("x.pdf", UploadStorage.basename("/app/uploads/x.pdf"));
        assertEquals("x.pdf", UploadStorage.basename("x.pdf"));
    }

    @Test
    void deleteQuietlyIgnoresMissingFile() {
        storage.deleteQuietly("D:\\nowhere\\uploads\\missing.pdf");
        storage.deleteQuietly(null);
    }

    @Test
    void deleteQuietlyRemovesExistingFile() throws IOException {
        Files.writeString(tempDir.resolve("gone.md"), "内容");

        storage.deleteQuietly("gone.md");

        assertFalse(Files.exists(tempDir.resolve("gone.md")));
    }
}
