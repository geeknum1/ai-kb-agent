package com.example.aikb.rag;

import com.example.aikb.common.BizException;
import com.example.aikb.config.AiProperties;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;

import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;

/**
 * 通过 HTTP 调用本地 OCR 服务（RapidOCR）。
 * 约定：POST multipart 字段 file，返回 {"text": "识别文本"}。
 */
@Slf4j
public class HttpOcrClient implements OcrClient {

    private final AiProperties.Ocr config;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    public HttpOcrClient(AiProperties.Ocr config, ObjectMapper objectMapper) {
        this.config = config;
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(Math.max(1, config.getConnectTimeoutSeconds())))
                .build();
    }

    @Override
    public boolean enabled() {
        return config.isEnabled();
    }

    @Override
    public String recognize(byte[] imageBytes, String fileName) {
        if (!enabled()) {
            throw new BizException(400, "未启用 OCR（ai.ocr.enabled=false）");
        }
        try {
            String boundary = "----AiKbOcr" + UUID.randomUUID().toString().replace("-", "");
            ByteArrayOutputStream body = new ByteArrayOutputStream();
            String header = "--" + boundary + "\r\n"
                    + "Content-Disposition: form-data; name=\"file\"; filename=\"upload.png\"\r\n"
                    + "Content-Type: application/octet-stream\r\n\r\n";
            body.write(header.getBytes(StandardCharsets.UTF_8));
            body.write(imageBytes);
            body.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));

            HttpRequest request = HttpRequest.newBuilder(URI.create(config.getEndpoint()))
                    .timeout(Duration.ofSeconds(Math.max(5, config.getReadTimeoutSeconds())))
                    .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                    .POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray()))
                    .build();
            HttpResponse<String> response = httpClient.send(request,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() != 200) {
                throw new BizException(503, "OCR 服务返回 HTTP " + response.statusCode());
            }
            JsonNode node = objectMapper.readTree(response.body());
            String text = node.path("text").asText("");
            log.debug("OCR 完成：file={}，字符数={}", fileName, text.length());
            return text;
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            log.warn("OCR 调用失败：file={}，原因={}", fileName, e.getMessage());
            throw new BizException(503, "OCR 服务调用失败，请确认本地 OCR 服务已启动：" + e.getMessage());
        }
    }
}
