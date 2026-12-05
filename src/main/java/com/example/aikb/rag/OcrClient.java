package com.example.aikb.rag;

/**
 * OCR 抽象：图片与扫描 PDF 的文本识别。
 */
public interface OcrClient {

    boolean enabled();

    /**
     * 识别图片中的文字。
     *
     * @param imageBytes 图片字节（png/jpg 等）
     * @param fileName   文件名，仅用于服务端日志
     * @return 识别出的纯文本，可能为空
     */
    String recognize(byte[] imageBytes, String fileName);
}
