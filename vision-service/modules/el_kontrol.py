import os
import urllib.request
import cv2
import numpy as np
import mediapipe as mp
from mediapipe.tasks import python
from mediapipe.tasks.python import vision

MODEL_YOLU = os.path.join(os.path.dirname(__file__), "..", "models", "hand_landmarker.task")
MODEL_URL = "https://storage.googleapis.com/mediapipe-models/hand_landmarker/hand_landmarker/float16/1/hand_landmarker.task"
el_modeli = None

son_aday_hareket = "NONE"
aday_tekrar_sayisi = 0


def modeli_hazirla():
    global el_modeli
    if el_modeli is None:
        if not os.path.exists(MODEL_YOLU):
            os.makedirs(os.path.dirname(MODEL_YOLU), exist_ok=True)
            urllib.request.urlretrieve(MODEL_URL, MODEL_YOLU)
        with open(MODEL_YOLU, "rb") as f:
            secenek = vision.HandLandmarkerOptions(
                base_options=python.BaseOptions(model_asset_buffer=f.read()), num_hands=1
            )
            el_modeli = vision.HandLandmarker.create_from_options(secenek)
    return el_modeli


EL_BAGLANTILARI = [
    (0, 1), (1, 2), (2, 3), (3, 4), (0, 5), (5, 6), (6, 7), (7, 8),
    (5, 9), (9, 10), (10, 11), (11, 12), (9, 13), (13, 14), (14, 15), (15, 16),
    (13, 17), (17, 18), (18, 19), (19, 20), (0, 17),
]


def net_etiket_ciz(kare, metin, konum, renk=(232, 168, 0), olcek=0.74):
    x, y = konum
    (gen, yuk), taban = cv2.getTextSize(metin, cv2.FONT_HERSHEY_DUPLEX, olcek, 1)
    cv2.rectangle(kare, (x - 8, y - yuk - 8), (x + gen + 10, y + taban + 6), (30, 16, 8), -1)
    cv2.rectangle(kare, (x - 8, y - yuk - 8), (x + gen + 10, y + taban + 6), renk, 1, cv2.LINE_AA)
    cv2.putText(kare, metin, (x, y), cv2.FONT_HERSHEY_DUPLEX, olcek, renk, 1, cv2.LINE_AA)


def el_kontrol_analiz_et(kare, sayaci_sifirla=False):
    global son_aday_hareket, aday_tekrar_sayisi
    if sayaci_sifirla:
        son_aday_hareket = "NONE"
        aday_tekrar_sayisi = 0

    yukseklik, genislik = kare.shape[:2]
    rgb_kare = cv2.cvtColor(kare, cv2.COLOR_BGR2RGB)
    sonuc = modeli_hazirla().detect(mp.Image(image_format=mp.ImageFormat.SRGB, data=rgb_kare))

    if not sonuc.hand_landmarks:
        son_aday_hareket = "NONE"
        aday_tekrar_sayisi = 0
        net_etiket_ciz(kare, "El Hareketi Bekleniyor", (20, 42), (0, 190, 255))
        return "WAITING", "NONE", "El hareketi bekleniyor...", kare

    noktalar = [np.array([n.x * genislik, n.y * yukseklik]) for n in sonuc.hand_landmarks[0]]
    bilek = noktalar[0]

    parmak_ciftleri = [(8, 6), (12, 10), (16, 14), (20, 18)]
    acik_parmak_sayisi = sum(
        np.linalg.norm(noktalar[uc] - bilek) > np.linalg.norm(noktalar[eklem] - bilek) * 1.18
        for uc, eklem in parmak_ciftleri
    )
    basparmak_yukari = noktalar[4][1] < noktalar[3][1] < noktalar[2][1] and noktalar[4][1] < noktalar[5][1]
    basparmak_acik = (
        np.linalg.norm(noktalar[4] - noktalar[17]) > np.linalg.norm(noktalar[3] - noktalar[17])
        or np.linalg.norm(noktalar[4] - bilek) > np.linalg.norm(noktalar[2] - bilek) * 1.12
    )

    if basparmak_yukari and acik_parmak_sayisi == 0:
        aday = "THUMBS_UP"
    elif acik_parmak_sayisi == 4 and basparmak_acik:
        aday = "OPEN_PALM"
    else:
        aday = "NONE"

    if aday != "NONE" and aday == son_aday_hareket:
        aday_tekrar_sayisi += 1
    else:
        son_aday_hareket = aday
        aday_tekrar_sayisi = 1 if aday != "NONE" else 0

    if aday == "THUMBS_UP" and aday_tekrar_sayisi >= 2:
        durum, hareket, mesaj, renk = "APPROVED", "THUMBS_UP", "Rezervasyon Onaylandı", (118, 230, 0)
    elif aday == "OPEN_PALM" and aday_tekrar_sayisi >= 2:
        durum, hareket, mesaj, renk = "DISMISSED", "OPEN_PALM", "Uyarı Ertelendi", (0, 180, 255)
    else:
        durum, hareket, mesaj, renk = "WAITING", aday, "El hareketi doğrulanıyor...", (232, 168, 0)

    for a, b in EL_BAGLANTILARI:
        cv2.line(kare, tuple(noktalar[a].astype(int)), tuple(noktalar[b].astype(int)), renk, 2, cv2.LINE_AA)
    for n in noktalar:
        merkez = tuple(n.astype(int))
        cv2.circle(kare, merkez, 5, (0, 0, 0), -1, cv2.LINE_AA)
        cv2.circle(kare, merkez, 3, (255, 255, 255), -1, cv2.LINE_AA)

    net_etiket_ciz(kare, f"Komut: {hareket}", (20, 42), renk)

    return durum, hareket, mesaj, kare
