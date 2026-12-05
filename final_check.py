p="docs/详细设计文档.md"
t=open(p,encoding="utf-8").read()
lines=t.split("\n")
fences=[i for i,l in enumerate(lines) if l.strip().startswith("```")]
print("代码块围栏数:",len(fences),"（应为偶数）")
print("mermaid 图:",t.count("```mermaid"))
print("表格数:",sum(1 for l in lines if l.startswith("|")))
print("字符数:",len(t),"行数:",len(lines))
import re
bad=[ (i+1,l) for i,l in enumerate(lines) if l.count("|")>0 and l.startswith("|") and l.rstrip().endswith("|")==False ]
print("疑似未闭合表格行:",bad[:5])
