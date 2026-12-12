import re
import sys

from docx import Document
from docx.enum.table import WD_TABLE_ALIGNMENT
from docx.enum.text import WD_ALIGN_PARAGRAPH
from docx.oxml import OxmlElement
from docx.oxml.ns import qn
from docx.shared import Pt, RGBColor, Cm

CN_FONT = "微软雅黑"
MONO_FONT = "Consolas"


def set_cn_font(run, name=CN_FONT):
    run.font.name = name
    rpr = run._element.get_or_add_rPr()
    rfonts = rpr.find(qn("w:rFonts"))
    if rfonts is None:
        rfonts = OxmlElement("w:rFonts")
        rpr.append(rfonts)
    rfonts.set(qn("w:eastAsia"), name)


def shade(paragraph, color="F2F2F2"):
    ppr = paragraph._p.get_or_add_pPr()
    shd = OxmlElement("w:shd")
    shd.set(qn("w:val"), "clear")
    shd.set(qn("w:color"), "auto")
    shd.set(qn("w:fill"), color)
    ppr.append(shd)


def add_inline(paragraph, text, base_size=None, bold=False):
    """处理 **加粗** 与 `行内代码`。"""
    tokens = re.split(r"(\*\*.+?\*\*|`[^`]+`)", text)
    for token in tokens:
        if not token:
            continue
        if token.startswith("**") and token.endswith("**"):
            run = paragraph.add_run(token[2:-2])
            run.bold = True
            set_cn_font(run)
        elif token.startswith("`") and token.endswith("`"):
            run = paragraph.add_run(token[1:-1])
            run.font.name = MONO_FONT
            run.font.size = Pt((base_size or 10.5) - 0.5)
            run.font.color.rgb = RGBColor(0xB0, 0x2A, 0x1E)
        else:
            run = paragraph.add_run(token)
            if bold:
                run.bold = True
            set_cn_font(run)
        if base_size and token.startswith("`") is False:
            run.font.size = Pt(base_size)


def parse_table_block(lines, start):
    rows = []
    i = start
    while i < len(lines) and lines[i].strip().startswith("|"):
        raw = lines[i].strip()
        cells = [c.strip() for c in raw.strip("|").split("|")]
        if not all(re.fullmatch(r":?-{2,}:?", c) for c in cells if c):
            rows.append(cells)
        i += 1
    return rows, i


def build(md_path, docx_path, title=None):
    with open(md_path, "r", encoding="utf-8") as f:
        lines = f.read().split("\n")

    doc = Document()
    style = doc.styles["Normal"]
    style.font.size = Pt(10.5)
    style.font.name = CN_FONT
    style.element.rPr.rFonts.set(qn("w:eastAsia"), CN_FONT)

    for s in doc.sections:
        s.left_margin = Cm(2.4)
        s.right_margin = Cm(2.4)
        s.top_margin = Cm(2.2)
        s.bottom_margin = Cm(2.2)

    i = 0
    in_code = False
    code_buf = []
    first_h1_done = False

    while i < len(lines):
        line = lines[i]
        stripped = line.strip()

        if stripped.startswith("```"):
            if in_code:
                p = doc.add_paragraph()
                p.paragraph_format.space_before = Pt(4)
                p.paragraph_format.space_after = Pt(8)
                p.paragraph_format.left_indent = Cm(0.3)
                shade(p)
                run = p.add_run("\n".join(code_buf))
                run.font.name = MONO_FONT
                run.font.size = Pt(9)
                run.font.color.rgb = RGBColor(0x33, 0x33, 0x33)
                code_buf = []
                in_code = False
            else:
                in_code = True
            i += 1
            continue

        if in_code:
            code_buf.append(line)
            i += 1
            continue

        if not stripped:
            i += 1
            continue

        if stripped.startswith("|"):
            rows, ni = parse_table_block(lines, i)
            if rows:
                cols = max(len(r) for r in rows)
                table = doc.add_table(rows=0, cols=cols)
                table.style = "Table Grid"
                table.alignment = WD_TABLE_ALIGNMENT.CENTER
                for ri, row in enumerate(rows):
                    cells = table.add_row().cells
                    for ci in range(cols):
                        text = row[ci] if ci < len(row) else ""
                        cell = cells[ci]
                        cell.text = ""
                        p = cell.paragraphs[0]
                        p.paragraph_format.space_after = Pt(2)
                        add_inline(p, text, base_size=9, bold=(ri == 0))
                doc.add_paragraph()
            i = ni
            continue

        m = re.match(r"^(#{1,4})\s+(.*)$", stripped)
        if m:
            level = len(m.group(1))
            text = m.group(2)
            if level == 1 and not first_h1_done:
                p = doc.add_paragraph()
                p.alignment = WD_ALIGN_PARAGRAPH.CENTER
                run = p.add_run(text)
                run.bold = True
                run.font.size = Pt(20)
                set_cn_font(run)
                p.paragraph_format.space_after = Pt(18)
                first_h1_done = True
            else:
                p = doc.add_paragraph()
                run = p.add_run(text)
                run.bold = True
                size = {1: 17, 2: 14, 3: 12, 4: 11}[level]
                run.font.size = Pt(size)
                set_cn_font(run)
                p.paragraph_format.space_before = Pt(12 if level <= 2 else 8)
                p.paragraph_format.space_after = Pt(6)
                if level <= 2:
                    run.font.color.rgb = RGBColor(0x1A, 0x1A, 0x1A)
            i += 1
            continue

        if stripped.startswith(">"):
            p = doc.add_paragraph()
            p.paragraph_format.left_indent = Cm(0.6)
            p.paragraph_format.space_after = Pt(4)
            add_inline(p, stripped.lstrip("> ").strip(), base_size=9.5)
            for run in p.runs:
                run.font.color.rgb = RGBColor(0x59, 0x59, 0x59)
            i += 1
            continue

        m = re.match(r"^[-*]\s+(.*)$", stripped)
        if m:
            p = doc.add_paragraph(style="List Bullet")
            p.paragraph_format.space_after = Pt(2)
            add_inline(p, m.group(1))
            i += 1
            continue

        m = re.match(r"^(\d+)\.\s+(.*)$", stripped)
        if m:
            p = doc.add_paragraph(style="List Number")
            p.paragraph_format.space_after = Pt(2)
            add_inline(p, m.group(2))
            i += 1
            continue

        p = doc.add_paragraph()
        p.paragraph_format.space_after = Pt(5)
        p.paragraph_format.line_spacing = 1.45
        add_inline(p, stripped)
        i += 1

    doc.save(docx_path)
    print("saved", docx_path)


if __name__ == "__main__":
    build(sys.argv[1], sys.argv[2])
