import os
import time
import urllib.request
import cv2
import numpy as np
import mediapipe as mp
from mediapipe.tasks import python
from mediapipe.tasks.python import vision

MODEL_YOLU = os.path.join(os.path.dirname(__file__), "..", "models", "face_landmarker.task")
MODEL_URL = "https://storage.googleapis.com/mediapipe-models/face_landmarker/face_landmarker/float16/1/face_landmarker.task"
yuz_modeli = None


def modeli_hazirla():
    global yuz_modeli
    if yuz_modeli is None:
        if not os.path.exists(MODEL_YOLU):
            os.makedirs(os.path.dirname(MODEL_YOLU), exist_ok=True)
            urllib.request.urlretrieve(MODEL_URL, MODEL_YOLU)
        with open(MODEL_YOLU, "rb") as f:
            secenek = vision.FaceLandmarkerOptions(
                base_options=python.BaseOptions(model_asset_buffer=f.read()), num_faces=1
            )
            yuz_modeli = vision.FaceLandmarker.create_from_options(secenek)
    return yuz_modeli


# FaceMesh göz (p1..p6) ve iç dudak (p1..p6) nokta indeksleri
SOL_GOZ = [33, 160, 158, 133, 153, 144]
SAG_GOZ = [362, 385, 387, 263, 373, 380]
DUDAK = [78, 81, 311, 308, 402, 178]

EAR_KAPALI_ESIK = 0.20     # Göz kapalılık başlangıç eşiği
EAR_ACIK_ESIK = 0.22       # Anlık titreşimde sayacın bozulmaması için histerezis açık eşiği
MAR_ACIK_ESIK = 0.60       # Ağız açıklığı (esneme) başlangıç eşiği
MAR_KAPALI_ESIK = 0.55     # Anlık titreşimde sayacın bozulmaması için histerezis kapalı eşiği

GOZ_KAPALI_SURE_SN = 1.5   # Göz kırpmayı ayırmak için kesintisiz 1.5 sn kapalılık şartı
ESNEME_SURE_SN = 2.0       # Konuşma / su içmeyi ayırmak için kesintisiz 2.0 sn açıklık şartı

goz_kapali_baslangic = None
agiz_acik_baslangic = None


def net_etiket_ciz(kare, metin, konum, renk=(118, 230, 0), olcek=0.72):
    # Yüksek kontrastlı koyu arka plan kutusu ve LINE_AA yumuşatmalı keskin metin çizimi
    x, y = konum
    (gen, yuk), taban = cv2.getTextSize(metin, cv2.FONT_HERSHEY_DUPLEX, olcek, 1)
    cv2.rectangle(kare, (x - 8, y - yuk - 8), (x + gen + 10, y + taban + 6), (30, 16, 8), -1)
    cv2.rectangle(kare, (x - 8, y - yuk - 8), (x + gen + 10, y + taban + 6), renk, 1, cv2.LINE_AA)
    cv2.putText(kare, metin, (x, y), cv2.FONT_HERSHEY_DUPLEX, olcek, renk, 1, cv2.LINE_AA)


def aciklik_orani_hesapla(noktalar, indeksler):
    # Öklid mesafesiyle açıklık oranı: (||p2 - p6|| + ||p3 - p5||) / (2 * ||p1 - p4||)
    p1, p2, p3, p4, p5, p6 = [noktalar[i] for i in indeksler]
    dikey_1 = np.linalg.norm(p2 - p6)
    dikey_2 = np.linalg.norm(p3 - p5)
    yatay = np.linalg.norm(p1 - p4)
    return float((dikey_1 + dikey_2) / (2.0 * yatay + 1e-6))


def yorgunluk_analiz_et(kare, sayaci_sifirla=False):
    global goz_kapali_baslangic, agiz_acik_baslangic
    if sayaci_sifirla:
        goz_kapali_baslangic = None
        agiz_acik_baslangic = None

    yukseklik, genislik = kare.shape[:2]
    rgb_kare = cv2.cvtColor(kare, cv2.COLOR_BGR2RGB)
    sonuc = modeli_hazirla().detect(mp.Image(image_format=mp.ImageFormat.SRGB, data=rgb_kare))

    if not sonuc.face_landmarks:
        goz_kapali_baslangic = None
        agiz_acik_baslangic = None
        net_etiket_ciz(kare, "Yuz Algilanamadi", (20, 42), (0, 180, 255))
        return "SAFE", 0.0, 0.0, "Yüz algılanamadı, kameraya bakın", kare

    noktalar = [np.array([n.x * genislik, n.y * yukseklik]) for n in sonuc.face_landmarks[0]]
    ear = round((aciklik_orani_hesapla(noktalar, SOL_GOZ) + aciklik_orani_hesapla(noktalar, SAG_GOZ)) / 2.0, 2)
    mar = round(aciklik_orani_hesapla(noktalar, DUDAK), 2)
    simdi = time.monotonic()

    if ear < EAR_KAPALI_ESIK or (goz_kapali_baslangic is not None and ear < EAR_ACIK_ESIK):
        if goz_kapali_baslangic is None:
            goz_kapali_baslangic = simdi
        goz_sure = simdi - goz_kapali_baslangic
    else:
        goz_kapali_baslangic = None
        goz_sure = 0.0

    if mar > MAR_ACIK_ESIK or (agiz_acik_baslangic is not None and mar > MAR_KAPALI_ESIK):
        if agiz_acik_baslangic is None:
            agiz_acik_baslangic = simdi
        agiz_sure = simdi - agiz_acik_baslangic
    else:
        agiz_acik_baslangic = None
        agiz_sure = 0.0

    yorgun_mu = (goz_sure >= GOZ_KAPALI_SURE_SN) or (agiz_sure >= ESNEME_SURE_SN)
    if yorgun_mu:
        goz_kapali_baslangic = None
        agiz_acik_baslangic = None

    durum = "FATIGUE" if yorgun_mu else "SAFE"
    mesaj = "Yorgunluk Algılandı!" if yorgun_mu else "Sürüş Güvenli"
    renk = (80, 60, 255) if yorgun_mu else (118, 230, 0)

    for i in SOL_GOZ + SAG_GOZ + DUDAK:
        merkez = (int(noktalar[i][0]), int(noktalar[i][1]))
        cv2.circle(kare, merkez, 4, (0, 0, 0), -1, cv2.LINE_AA)
        cv2.circle(kare, merkez, 3, renk, -1, cv2.LINE_AA)

    net_etiket_ciz(kare, f"EAR: {ear:.2f} | MAR: {mar:.2f}", (20, 42), renk, 0.72)

    satir_y = 86
    if goz_sure > 0.15:
        net_etiket_ciz(kare, f"Goz Kapali: {goz_sure:.1f} / 1.5 sn", (20, satir_y), (0, 190, 255), 0.65)
        satir_y += 42
    if agiz_sure > 0.15:
        net_etiket_ciz(kare, f"Agiz Acik: {agiz_sure:.1f} / 2.0 sn", (20, satir_y), (0, 190, 255), 0.65)

    return durum, ear, mar, mesaj, kare
