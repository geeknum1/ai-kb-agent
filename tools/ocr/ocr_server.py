"""RapidOCR 本地服务：接收图片文件，返回识别文本。

启动：
    python -m uvicorn ocr_server:app --host 127.0.0.1 --port 8089

依赖：
    pip install rapidocr_onnxruntime fastapi uvicorn python-multipart
"""

from fastapi import FastAPI, File, UploadFile
from fastapi.responses import JSONResponse
from rapidocr_onnxruntime import RapidOCR
import cv2
import numpy as np

app = FastAPI(title="ai-kb-agent OCR")
engine = RapidOCR()


@app.get("/health")
def health():
    return {"status": "ok"}


@app.post("/ocr")
async def ocr(file: UploadFile = File(...)):
    data = await file.read()
    if not data:
        return JSONResponse({"text": "", "error": "empty file"}, status_code=400)
    image = cv2.imdecode(np.frombuffer(data, np.uint8), cv2.IMREAD_COLOR)
    if image is None:
        return JSONResponse({"text": "", "error": "unsupported image"}, status_code=400)
    result, _ = engine(image)
    lines = [item[1] for item in result] if result else []
    return {"text": "\n".join(lines)}
