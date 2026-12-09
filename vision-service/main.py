import base64
import cv2
import numpy as np
from fastapi import FastAPI, File, Form, HTTPException, UploadFile
from fastapi.middleware.cors import CORSMiddleware

from modules.yorgunluk import yorgunluk_analiz_et

app = FastAPI(
    title="Bluetech Akıllı Yolculuk ve Şarj Molası Görüntü İşleme Servisi",
    version="1.0.0",
)

# Yerel ağdaki (Wi-Fi / Hotspot) mobil cihazdan erişim için CORS tüm kaynaklara açık
app.add_middleware(
    CORSMiddleware,
    allow_origins=["*"],
    allow_credentials=True,
    allow_methods=["*"],
    allow_headers=["*"],
)


def gorseli_base64_kodla(kare: np.ndarray) -> str:
    basarili, tampon = cv2.imencode(".jpg", kare, [int(cv2.IMWRITE_JPEG_QUALITY), 80])
    if not basarili:
        return ""
    return base64.b64encode(tampon.tobytes()).decode("utf-8")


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
    tampon = np.frombuffer(icerik, dtype=np.uint8)
    kare = cv2.imdecode(tampon, cv2.IMREAD_COLOR)

    if kare is None:
        raise HTTPException(status_code=400, detail="Geçersiz JPEG görüntü karesi gönderildi.")

    aktif_mod = mode.upper().strip()

    # Performans kuralı: Her istekte yalnızca seçili moda ait MediaPipe modülü çalıştırılır
    if aktif_mod == "DRIVING":
        durum, ear, mar, mesaj, islenmis_kare = yorgunluk_analiz_et(
            kare, sayaci_sifirla=reset_counter
        )
        return {
            "mode": "DRIVING",
            "status": durum,
            "metrics": {
                "ear": ear,
                "mar": mar,
                "gesture": "NONE",
                "angle": 0.0,
                "rep_count": 0,
            },
            "message": mesaj,
            "annotated_image": gorseli_base64_kodla(islenmis_kare),
        }

    # GESTURE ve STRETCH modları Aşama 2'de aktif edilecektir
    return {
        "mode": aktif_mod,
        "status": "WAITING",
        "metrics": {
            "ear": 0.0,
            "mar": 0.0,
            "gesture": "NONE",
            "angle": 0.0,
            "rep_count": 0,
        },
        "message": f"{aktif_mod} modu Aşama 2'de eklenecektir.",
        "annotated_image": gorseli_base64_kodla(kare),
    }


if __name__ == "__main__":
    import uvicorn

    uvicorn.run("main:app", host="0.0.0.0", port=8000, reload=True)
