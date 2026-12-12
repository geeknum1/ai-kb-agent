import sys

from docx import Document
from docx.enum.text import WD_ALIGN_PARAGRAPH
from docx.oxml.ns import qn
from docx.shared import Cm, Pt, RGBColor

docx_path = sys.argv[1]
img_path = sys.argv[2]

doc = Document(docx_path)

target = None
for p in doc.paragraphs:
    t = p.text.strip()
    if t.startswith("8. 号源的数据语义"):
        target = p
        break

if target is None:
    raise SystemExit("anchor paragraph not found")

img_p = target.insert_paragraph_before()
img_p.alignment = WD_ALIGN_PARAGRAPH.CENTER
img_p.paragraph_format.space_before = Pt(10)
img_p.paragraph_format.space_after = Pt(4)
img_p.add_run().add_picture(img_path, width=Cm(16.0))

cap_p = target.insert_paragraph_before()
cap_p.alignment = WD_ALIGN_PARAGRAPH.CENTER
cap_p.paragraph_format.space_after = Pt(10)
run = cap_p.add_run("图 1　bookAppointment 工具调用链路与三个工具的输入、关键动作")
run.font.size = Pt(9)
run.font.name = "微软雅黑"
rpr = run._element.get_or_add_rPr()
rfonts = rpr.find(qn("w:rFonts"))
if rfonts is None:
    from docx.oxml import OxmlElement

    rfonts = OxmlElement("w:rFonts")
    rpr.append(rfonts)
rfonts.set(qn("w:eastAsia"), "微软雅黑")
run.font.color.rgb = RGBColor(0x59, 0x59, 0x59)

doc.save(docx_path)
print("inserted before:", target.text[:30])
