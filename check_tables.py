import re
p="docs/详细设计文档.md"
lines=open(p,encoding="utf-8").read().split("\n")
i=0; issues=[]; blocks=0
while i < len(lines):
    if lines[i].startswith("|") and i+1 < len(lines) and re.match(r"^\|[\s:\-|]+\|$", lines[i+1].strip()):
        blocks+=1
        start=i
        hdr=lines[i].strip().strip("|").split("|")
        n=len(hdr)
        j=i+2
        while j < len(lines) and lines[j].startswith("|"):
            cells=len(lines[j].strip().strip("|").split("|"))
            if cells != n:
                issues.append((j+1, n, cells, lines[j][:80]))
            j+=1
        i=j
    else:
        i+=1
print("表格数:",blocks,"列数不一致行:",len(issues))
for x in issues: print(x)
