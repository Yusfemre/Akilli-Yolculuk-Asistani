import asyncio
import base64
import cv2
import numpy as np
from fastapi import FastAPI, File, Form, HTTPException, UploadFile
from fastapi.middleware.cors import CORSMiddleware

from modules.yorgunluk import yorgunluk_analiz_et
from modules.el_kontrol import el_kontrol_analiz_et
from modules.esneme import esneme_analiz_et

app = FastAPI(
    title="Bluetech Akıllı Yolculuk ve Şarj Molası Görüntü İşleme Servisi",
    version="1.0.0",
)

app.add_middleware(
    CORSMiddleware,
    allow_origins=["*"],
    allow_credentials=True,
    allow_methods=["*"],
    allow_headers=["*"],
)

# MediaPipe modellerinin eşzamanlı kare çakışmasında takılmaması için sıralı kilit
analiz_kilidi = asyncio.Lock()


def gorseli_base64_kodla(kare: np.ndarray) -> str:
    # Metin ve çizim kenarlarında JPEG sıkıştırma bulanıklığı oluşmaması için yüksek kalite (90)
    basarili, tampon = cv2.imencode(".jpg", kare, [int(cv2.IMWRITE_JPEG_QUALITY), 90])
    if not basarili:
        return ""
    return base64.b64encode(tampon.tobytes()).decode("utf-8")


def senkron_kare_isle(icerik: bytes, aktif_mod: str, reset_counter: bool):
    tampon = np.frombuffer(icerik, dtype=np.uint8)
    kare = cv2.imdecode(tampon, cv2.IMREAD_COLOR)
    if kare is None:
        return None

    # Performans kuralı: Her istekte yalnızca seçili moda ait MediaPipe modülü çalıştırılır
    if aktif_mod == "DRIVING":
        durum, ear, mar, mesaj, islenmis = yorgunluk_analiz_et(kare, sayaci_sifirla=reset_counter)
        metrikler = {"ear": ear, "mar": mar, "gesture": "NONE", "angle": 0.0, "rep_count": 0}
    elif aktif_mod == "GESTURE":
        durum, hareket, mesaj, islenmis = el_kontrol_analiz_et(kare, sayaci_sifirla=reset_counter)
        metrikler = {"ear": 0.0, "mar": 0.0, "gesture": hareket, "angle": 0.0, "rep_count": 0}
    elif aktif_mod == "STRETCH":
        durum, aci, tekrar, mesaj, islenmis = esneme_analiz_et(kare, sayaci_sifirla=reset_counter)
        metrikler = {"ear": 0.0, "mar": 0.0, "gesture": "NONE", "angle": aci, "rep_count": tekrar}
    else:
        return "INVALID_MODE"

    return {
        "mode": aktif_mod,
        "status": durum,
        "metrics": metrikler,
        "message": mesaj,
        "annotated_image": gorseli_base64_kodla(islenmis),
    }


@app.get("/health")
def saglik_kontrolu():
    return {"status": "ok"}


@app.post("/analyze")
async def goruntu_analiz_et(
    file: UploadFile = File(...),
    mode: str = Form("DRIVING"),
    reset_counter: bool = Form(False),
):
    icerik = await file.read()
    aktif_mod = mode.upper().strip()

    async with analiz_kilidi:
        sonuc = await asyncio.to_thread(senkron_kare_isle, icerik, aktif_mod, reset_counter)

    if sonuc is None:
        raise HTTPException(status_code=400, detail="Geçersiz JPEG görüntü karesi gönderildi.")
    if sonuc == "INVALID_MODE":
        raise HTTPException(status_code=400, detail=f"Geçersiz mod: {aktif_mod}")
    return sonuc


if __name__ == "__main__":
    import uvicorn

    uvicorn.run("main:app", host="0.0.0.0", port=8000, reload=True)
