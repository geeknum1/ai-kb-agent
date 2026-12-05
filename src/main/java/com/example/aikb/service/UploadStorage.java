package com.example.aikb.service;

import com.example.aikb.common.BizException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.UUID;

/**
 * 上传文件落盘与定位。
 *
 * 数据库只存文件名（相对 app.upload-dir），同一份数据在本地 IDE 与容器里都能解析；
 * 历史数据存的是宿主机绝对路径，读取时按文件名回落到当前上传目录，保持兼容。
 */
@Slf4j
@Component
public class UploadStorage {

    @Value("${app.upload-dir:./uploads}")
    private String uploadDir;

    public Path dir() {
        return Paths.get(uploadDir).toAbsolutePath().normalize();
    }

    /**
     * 落盘并返回写库用的相对文件名。
     */
    public String store(String extension, byte[] bytes) {
        Path dir = dir();
        String name = UUID.randomUUID().toString().replace("-", "")
                + (extension == null || extension.isBlank() ? "" : "." + extension);
        try {
            Files.createDirectories(dir);
            Files.write(dir.resolve(name), bytes);
            return name;
        } catch (IOException e) {
            throw new BizException(500, "文件保存失败：" + e.getMessage());
        }
    }

    /**
     * 定位磁盘文件：先按存库值找；找不到时（历史绝对路径）再按文件名在当前上传目录找。
     */
    public Path resolve(String storagePath) {
        if (storagePath == null || storagePath.isBlank()) {
            throw new BizException(400, "文档缺少存储路径，请重新上传");
        }
        Path direct = Paths.get(storagePath);
        if (Files.isRegularFile(direct)) {
            return direct;
        }
        String fileName = basename(storagePath);
        Path byName = dir().resolve(fileName);
        if (Files.isRegularFile(byName)) {
            return byName;
        }
        throw new BizException(400, "原始文件已丢失（" + fileName + "），请重新上传该文档");
    }

    /**
     * 取文件名时同时兼容 / 和 \：Linux 容器里反斜杠不是分隔符，
     * 直接 Paths.get() 会把整条 Windows 路径当成一个文件名。
     */
    static String basename(String path) {
        int idx = Math.max(path.lastIndexOf('/'), path.lastIndexOf('\\'));
        return idx >= 0 && idx < path.length() - 1 ? path.substring(idx + 1) : path;
    }

    public void deleteQuietly(String storagePath) {
        if (storagePath == null || storagePath.isBlank()) {
            return;
        }
        try {
            Files.deleteIfExists(resolve(storagePath));
        } catch (IOException | BizException e) {
            log.warn("删除本地文件失败：{}（{}）", storagePath, e.getMessage());
        }
    }
}
