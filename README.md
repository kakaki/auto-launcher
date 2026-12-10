# Auto Launcher

Lekki launcher na Androida do samochodowych boksów CarPlay/Android Auto
(testowany na Ottocast Play2Video Pro, Android 12, ekran 1920×720).

## Funkcje

- zegar, data, skróty (Sklep Play, Wi-Fi, Bluetooth, Ustawienia), stan RAM / dysku / CPU / Wi-Fi
- siatka aplikacji z ukrywaniem
- panel widżetów: widżety Androida oraz kafelki Home Assistant
  - stan na żywo (REST API, odświeżanie co 5 s), przełączanie dotknięciem
  - przytrzymanie 3 s dla bram i zamków
  - najpierw sieć domowa, potem zdalnie (np. Nabu Casa)
  - edycja na ekranie (ołówek): dodawanie z listy encji, nazwa, usuwanie,
    kolejność ◀ ▶, rozmiar duży / średni (dwa średnie w jednej kolumnie)

Adresy Home Assistant (w domu i zdalny), token oraz opcjonalne webhooki ustawia się
na urządzeniu: tryb edycji → „Połączenie HA”. Zostają tylko w jego pamięci —
w kodzie nie ma żadnych adresów ani kluczy.

## Budowanie

Bez Gradle, wystarczy Android SDK (build-tools 36, platforma 37) i JDK z Android Studio:

```bash
./build.sh
adb install -r build/AutoLauncher.apk
```

Przy pierwszym buildzie skrypt tworzy `keys/launcher.jks` — testowy klucz podpisu
(poza gitem).

## Uwaga o widżetach Home Assistant

Na boksach z Allwinner AWBMS (`blockBroadcast: true`) oficjalne widżety aplikacji HA
nie działają — system blokuje im broadcasty. Dlatego launcher ma własne kafelki HA.
