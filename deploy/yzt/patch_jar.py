import os
import zipfile

SRC = "/opt/yidaotong/app.jar"
TMP = "/opt/yidaotong/app.jar.new"
REPL = {"北京协和医院": "正和医院"}
TARGETS = {
    "BOOT-INF/classes/xiaozhi-prompt-template.txt",
    "BOOT-INF/classes/knowledge/医院信息.md",
    "BOOT-INF/classes/knowledge/科室信息.md",
}

changed = []
zin = zipfile.ZipFile(SRC, "r")
zout = zipfile.ZipFile(TMP, "w")
for info in zin.infolist():
    data = zin.read(info.filename)
    if info.filename in TARGETS:
        text = data.decode("utf-8")
        for old, new in REPL.items():
            text = text.replace(old, new)
        data = text.encode("utf-8")
        changed.append(info.filename)
    zout.writestr(info, data)
zout.close()
zin.close()
os.replace(TMP, SRC)
print("patched:", changed)
