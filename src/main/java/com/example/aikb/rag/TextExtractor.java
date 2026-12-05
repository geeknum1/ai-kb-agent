package com.example.aikb.rag;

import com.example.aikb.common.BizException;
import com.example.aikb.config.AiProperties;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.hwpf.HWPFDocument;
import org.apache.poi.hwpf.extractor.WordExtractor;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.xwpf.usermodel.IBodyElement;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;
import org.springframework.stereotype.Component;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

/**
 * 文本抽取：文本/PDF/Office 直接解析，图片与扫描 PDF 走 OCR。
 */
@Component
public class TextExtractor {

    private final OcrClient ocrClient;
    private final AiProperties aiProperties;

    public TextExtractor(OcrClient ocrClient, AiProperties aiProperties) {
        this.ocrClient = ocrClient;
        this.aiProperties = aiProperties;
    }

    public String extract(String fileName, byte[] bytes) {
        String extension = extensionOf(fileName);
        String text;
        switch (extension) {
            case "txt", "md", "markdown" -> text = decodePlainText(bytes);
            case "pdf" -> text = decodePdf(bytes);
            case "docx" -> text = decodeDocx(bytes);
            case "doc" -> text = decodeDoc(bytes);
            case "xlsx" -> text = decodeXlsx(bytes);
            case "png", "jpg", "jpeg", "bmp", "webp" -> text = decodeImage(bytes, fileName);
            default -> throw new BizException(400, "暂不支持的文件类型：" + extension);
        }
        return sanitize(text);
    }

    public static String extensionOf(String fileName) {
        if (fileName == null) {
            return "";
        }
        int idx = fileName.lastIndexOf('.');
        return idx < 0 ? "" : fileName.substring(idx + 1).toLowerCase();
    }

    private String decodePlainText(byte[] bytes) {
        String utf8 = new String(bytes, StandardCharsets.UTF_8);
        if (utf8.indexOf('\uFFFD') >= 0) {
            String gbk = new String(bytes, Charset.forName("GB18030"));
            if (gbk.indexOf('\uFFFD') < 0) {
                return gbk;
            }
        }
        return utf8;
    }

    private String decodePdf(byte[] bytes) {
        try (PDDocument document = Loader.loadPDF(bytes)) {
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setSortByPosition(true);
            String text = stripper.getText(document);
            if (text.trim().length() >= aiProperties.getOcr().getPdfMinTextLength() || !ocrClient.enabled()) {
                return text;
            }
            return ocrPdf(document);
        } catch (IOException e) {
            throw new BizException(400, "PDF 解析失败：" + e.getMessage());
        }
    }

    private String ocrPdf(PDDocument document) throws IOException {
        AiProperties.Ocr config = aiProperties.getOcr();
        PDFRenderer renderer = new PDFRenderer(document);
        int total = document.getNumberOfPages();
        int pages = Math.min(total, Math.max(1, config.getPdfMaxPages()));
        StringBuilder builder = new StringBuilder();
        for (int index = 0; index < pages; index++) {
            BufferedImage image = renderer.renderImageWithDPI(index, config.getPdfRenderDpi(), ImageType.RGB);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ImageIO.write(image, "png", out);
            String pageText = ocrClient.recognize(out.toByteArray(), "page-" + (index + 1) + ".png");
            if (pageText != null && !pageText.isBlank()) {
                builder.append("## 第 ").append(index + 1).append(" 页\n")
                        .append(pageText.trim()).append("\n\n");
            }
        }
        if (total > pages) {
            builder.append("（文档共 ").append(total).append(" 页，仅识别前 ").append(pages).append(" 页）\n");
        }
        return builder.toString();
    }

    private String decodeImage(byte[] bytes, String fileName) {
        if (!ocrClient.enabled()) {
            throw new BizException(400, "图片解析需要 OCR，当前未启用 ai.ocr.enabled");
        }
        return ocrClient.recognize(bytes, fileName);
    }

    private String decodeDoc(byte[] bytes) {
        try (HWPFDocument document = new HWPFDocument(new ByteArrayInputStream(bytes))) {
            String text = new WordExtractor(document).getText();
            // HWPF 表格单元格以制表符分隔，转为空格便于切片与检索
            return text.replace('\u0007', '\n').replace('\t', ' ');
        } catch (Exception e) {
            throw new BizException(400, "DOC 解析失败：" + e.getMessage());
        }
    }

    private String decodeDocx(byte[] bytes) {
        try (XWPFDocument document = new XWPFDocument(new ByteArrayInputStream(bytes))) {
            StringBuilder builder = new StringBuilder();
            for (IBodyElement element : document.getBodyElements()) {
                if (element instanceof XWPFParagraph paragraph) {
                    String text = paragraph.getText();
                    if (text != null && !text.isBlank()) {
                        builder.append(text.trim()).append('\n');
                    }
                } else if (element instanceof XWPFTable table) {
                    appendTable(builder, table);
                }
            }
            return builder.toString();
        } catch (Exception e) {
            throw new BizException(400, "DOCX 解析失败：" + e.getMessage());
        }
    }

    private void appendTable(StringBuilder builder, XWPFTable table) {
        for (XWPFTableRow row : table.getRows()) {
            StringBuilder line = new StringBuilder();
            for (XWPFTableCell cell : row.getTableCells()) {
                String value = cell.getText();
                if (value == null || value.isBlank()) {
                    continue;
                }
                if (line.length() > 0) {
                    line.append(" | ");
                }
                line.append(value.replaceAll("\\s+", " ").trim());
            }
            if (line.length() > 0) {
                builder.append(line).append('\n');
            }
        }
        builder.append('\n');
    }

    private String decodeXlsx(byte[] bytes) {
        DataFormatter formatter = new DataFormatter();
        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            StringBuilder builder = new StringBuilder();
            for (int index = 0; index < workbook.getNumberOfSheets(); index++) {
                Sheet sheet = workbook.getSheetAt(index);
                builder.append("## ").append(sheet.getSheetName()).append('\n');
                boolean hasContent = false;
                for (Row row : sheet) {
                    StringBuilder line = new StringBuilder();
                    for (Cell cell : row) {
                        String value = formatter.formatCellValue(cell);
                        if (value == null || value.isBlank()) {
                            continue;
                        }
                        if (line.length() > 0) {
                            line.append(" | ");
                        }
                        line.append(value.replaceAll("\\s+", " ").trim());
                    }
                    if (line.length() > 0) {
                        builder.append(line).append('\n');
                        hasContent = true;
                    }
                }
                if (hasContent) {
                    builder.append('\n');
                }
            }
            return builder.toString();
        } catch (Exception e) {
            throw new BizException(400, "XLSX 解析失败：" + e.getMessage());
        }
    }

    private String sanitize(String text) {
        if (text == null) {
            return "";
        }
        String cleaned = text.replace("\u0000", "")
                .replace("\r\n", "\n")
                .replace('\r', '\n');
        cleaned = cleaned.replaceAll("[ \\t]+\\n", "\n");
        cleaned = cleaned.replaceAll("\\n{3,}", "\n\n");
        return cleaned.trim();
    }
}
