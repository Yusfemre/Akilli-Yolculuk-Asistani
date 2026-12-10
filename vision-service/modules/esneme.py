import os
import urllib.request
import cv2
import numpy as np
import mediapipe as mp
from mediapipe.tasks import python
from mediapipe.tasks.python import vision

MODEL_YOLU = os.path.join(os.path.dirname(__file__), "..", "models", "pose_landmarker_lite.task")
MODEL_URL = "https://storage.googleapis.com/mediapipe-models/pose_landmarker/pose_landmarker_lite/float16/1/pose_landmarker_lite.task"
poz_modeli = None


def modeli_hazirla():
    global poz_modeli
    if poz_modeli is None:
        if not os.path.exists(MODEL_YOLU):
            os.makedirs(os.path.dirname(MODEL_YOLU), exist_ok=True)
            urllib.request.urlretrieve(MODEL_URL, MODEL_YOLU)
        with open(MODEL_YOLU, "rb") as f:
            secenek = vision.PoseLandmarkerOptions(
                base_options=python.BaseOptions(model_asset_buffer=f.read()), num_poses=1
            )
            poz_modeli = vision.PoseLandmarker.create_from_options(secenek)
    return poz_modeli


HEDEF_TEKRAR = 5
tekrar_sayisi = 0
kol_durumu = "DOWN"


def net_etiket_ciz(kare, metin, konum, renk=(232, 168, 0), olcek=0.72):
    x, y = konum
    (gen, yuk), taban = cv2.getTextSize(metin, cv2.FONT_HERSHEY_DUPLEX, olcek, 1)
    cv2.rectangle(kare, (x - 8, y - yuk - 8), (x + gen + 10, y + taban + 6), (30, 16, 8), -1)
    cv2.rectangle(kare, (x - 8, y - yuk - 8), (x + gen + 10, y + taban + 6), renk, 1, cv2.LINE_AA)
    cv2.putText(kare, metin, (x, y), cv2.FONT_HERSHEY_DUPLEX, olcek, renk, 1, cv2.LINE_AA)


def kol_acisi_hesapla(omuz, dirsek, bilek):
    # Omuz (A) - Dirsek (B) - Bilek (C) açısını np.arctan2 ile derece cinsinden hesapla
    radyan = np.arctan2(bilek[1] - dirsek[1], bilek[0] - dirsek[0]) - np.arctan2(
        omuz[1] - dirsek[1], omuz[0] - dirsek[0]
    )
    aci = np.abs(np.degrees(radyan))
    return float(360.0 - aci if aci > 180.0 else aci)


def esneme_analiz_et(kare, sayaci_sifirla=False):
    global tekrar_sayisi, kol_durumu
    if sayaci_sifirla:
        tekrar_sayisi = 0
        kol_durumu = "DOWN"

    yukseklik, genislik = kare.shape[:2]
    rgb_kare = cv2.cvtColor(kare, cv2.COLOR_BGR2RGB)
    sonuc = modeli_hazirla().detect(mp.Image(image_format=mp.ImageFormat.SRGB, data=rgb_kare))

    if not sonuc.pose_landmarks:
        net_etiket_ciz(kare, "Vucut Algilanamadi", (20, 42), (0, 190, 255))
        return "IN_PROGRESS", 0.0, tekrar_sayisi, "Kameraya tam görünün", kare

    n = [np.array([p.x * genislik, p.y * yukseklik]) for p in sonuc.pose_landmarks[0]]
    sol_aci = kol_acisi_hesapla(n[11], n[13], n[15])
    sag_aci = kol_acisi_hesapla(n[12], n[14], n[16])
    ortalama_aci = round((sol_aci + sag_aci) / 2.0, 1)

    bilekler_ustte = n[15][1] < n[11][1] and n[16][1] < n[12][1]
    bilekler_altta = n[15][1] > n[11][1] and n[16][1] > n[12][1]

    if ortalama_aci < 70.0 or bilekler_altta:
        kol_durumu = "DOWN"
    elif ortalama_aci > 150.0 and bilekler_ustte and kol_durumu == "DOWN":
        kol_durumu = "UP"
        tekrar_sayisi = min(HEDEF_TEKRAR, tekrar_sayisi + 1)

    tamamlandi = tekrar_sayisi >= HEDEF_TEKRAR
    durum = "COMPLETED" if tamamlandi else "IN_PROGRESS"
    mesaj = "Egzersiz Tamamlandı! +2.0 kWh Bonus" if tamamlandi else f"Tekrar: {tekrar_sayisi} / {HEDEF_TEKRAR}"
    renk = (118, 230, 0) if tamamlandi else (232, 168, 0)

    for a, b, c in [(11, 13, 15), (12, 14, 16)]:
        cv2.line(kare, tuple(n[a].astype(int)), tuple(n[b].astype(int)), renk, 3, cv2.LINE_AA)
        cv2.line(kare, tuple(n[b].astype(int)), tuple(n[c].astype(int)), renk, 3, cv2.LINE_AA)
        for idx in (a, b, c):
            merkez = tuple(n[idx].astype(int))
            cv2.circle(kare, merkez, 6, (0, 0, 0), -1, cv2.LINE_AA)
            cv2.circle(kare, merkez, 4, (255, 255, 255), -1, cv2.LINE_AA)

    net_etiket_ciz(kare, f"Aci: {ortalama_aci:.0f} deg | Tekrar: {tekrar_sayisi}/5", (20, 42), renk)

    return durum, ortalama_aci, tekrar_sayisi, mesaj, kare
