import os
import urllib.request
import cv2
import numpy as np
import mediapipe as mp
from mediapipe.tasks import python
from mediapipe.tasks.python import vision

# MediaPipe FaceMesh (478 nokta) modelini ilk çalışmada otomatik indir ve belleğe yükle
MODEL_YOLU = os.path.join(os.path.dirname(__file__), "..", "models", "face_landmarker.task")
if not os.path.exists(MODEL_YOLU):
    os.makedirs(os.path.dirname(MODEL_YOLU), exist_ok=True)
    urllib.request.urlretrieve(
        "https://storage.googleapis.com/mediapipe-models/face_landmarker/face_landmarker/float16/1/face_landmarker.task",
        MODEL_YOLU,
    )

with open(MODEL_YOLU, "rb") as model_dosyasi:
    yuz_modeli = vision.FaceLandmarker.create_from_options(
        vision.FaceLandmarkerOptions(
            base_options=python.BaseOptions(model_asset_buffer=model_dosyasi.read()),
            num_faces=1,
        )
    )

# FaceMesh göz (p1..p6) ve iç dudak (p1..p6) nokta indeksleri
SOL_GOZ = [33, 160, 158, 133, 153, 144]
SAG_GOZ = [362, 385, 387, 263, 373, 380]
DUDAK = [78, 81, 311, 308, 402, 178]

EAR_ESIK = 0.20          # Göz kapalılık eşiği
MAR_ESIK = 0.60          # Esneme (ağız açıklığı) eşiği
KAPALI_KARE_LIMITI = 8   # ~3-4 FPS akışta yaklaşık 2-2.5 saniye ardışık kapalılık
kapali_goz_sayaci = 0


def aciklik_orani_hesapla(noktalar, indeksler):
    # Öklid mesafesiyle açıklık oranı: (||p2 - p6|| + ||p3 - p5||) / (2 * ||p1 - p4||)
    p1, p2, p3, p4, p5, p6 = [noktalar[i] for i in indeksler]
    dikey_1 = np.linalg.norm(p2 - p6)
    dikey_2 = np.linalg.norm(p3 - p5)
    yatay = np.linalg.norm(p1 - p4)
    return float((dikey_1 + dikey_2) / (2.0 * yatay + 1e-6))


def yorgunluk_analiz_et(kare, sayaci_sifirla=False):
    global kapali_goz_sayaci
    if sayaci_sifirla:
        kapali_goz_sayaci = 0

    yukseklik, genislik = kare.shape[:2]
    rgb_kare = cv2.cvtColor(kare, cv2.COLOR_BGR2RGB)
    sonuc = yuz_modeli.detect(mp.Image(image_format=mp.ImageFormat.SRGB, data=rgb_kare))

    if not sonuc.face_landmarks:
        cv2.putText(kare, "Yuz Algilanamadi", (20, 38), cv2.FONT_HERSHEY_SIMPLEX, 0.75, (0, 180, 255), 2)
        return "SAFE", 0.0, 0.0, "Yüz algılanamadı, kameraya bakın", kare

    # En-boy oranı bozulmaması için normalize koordinatları piksel uzayına dönüştür
    noktalar = [np.array([n.x * genislik, n.y * yukseklik]) for n in sonuc.face_landmarks[0]]

    ear = round((aciklik_orani_hesapla(noktalar, SOL_GOZ) + aciklik_orani_hesapla(noktalar, SAG_GOZ)) / 2.0, 2)
    mar = round(aciklik_orani_hesapla(noktalar, DUDAK), 2)

    kapali_goz_sayaci = kapali_goz_sayaci + 1 if ear < EAR_ESIK else 0
    yorgun_mu = (kapali_goz_sayaci >= KAPALI_KARE_LIMITI) or (mar > MAR_ESIK)

    durum = "FATIGUE" if yorgun_mu else "SAFE"
    mesaj = "Yorgunluk Algılandı!" if yorgun_mu else "Sürüş Güvenli"
    renk = (0, 60, 255) if yorgun_mu else (118, 230, 0)

    # Göz ve dudak noktaları ile anlık EAR / MAR değerlerini görüntü üzerine çiz
    for i in SOL_GOZ + SAG_GOZ + DUDAK:
        cv2.circle(kare, (int(noktalar[i][0]), int(noktalar[i][1])), 2, renk, -1)
    cv2.putText(kare, f"EAR: {ear:.2f}  MAR: {mar:.2f}", (20, 38), cv2.FONT_HERSHEY_SIMPLEX, 0.75, renk, 2)

    return durum, ear, mar, mesaj, kare
