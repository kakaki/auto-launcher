# Auto Launcher

[English](README.md) · **Polski** · [Deutsch](README.de.md)

Lekki, szybki launcher na Androida do samochodowych boksów multimedialnych
(CarPlay / Android Auto → Android) i tabletów w aucie — z wbudowanymi kafelkami
**Home Assistant**: otwierasz bramę i garaż prosto z ekranu auta, także spoza domu.

![Aplikacje](docs/screenshots/pl/01-aplikacje.png)

> Projekt niezależny, niezwiązany z Ottocast, Apple, Google ani Home Assistant.
> Nazwy produktów służą wyłącznie do opisu zgodności.

## Gdzie działa

- **Ottocast Play2Video Pro** (Android 12, Allwinner H618, ekran 1920×720) — tu powstał
  i jest używany na co dzień. Instrukcja i skrypt: [docs/ottocast.pl.md](docs/ottocast.pl.md).
- **Tablety i inne urządzenia z Androidem 10+** w poziomie — układ dopasowuje się do ekranu
  (sprawdzone na emulatorze tabletu 2560×1600). Na wysokich ekranach widżety układają się w 2–3 rzędach.

| Tablet: aplikacje | Tablet: widżety w 3 rzędach |
|---|---|
| ![Tablet](docs/screenshots/pl/08-tablet.png) | ![Widżety na tablecie](docs/screenshots/pl/09-tablet-widgets.png) |

## Funkcje

**Ekran główny**
- duży zegar i data, skróty (Sklep Play, Wi-Fi, Bluetooth, Ustawienia)
- RAM, dysk, temperatura CPU, czas pracy, siła sygnału Wi-Fi
- siatka aplikacji: ulubione na początku, ukrywanie, kolejność przez **przeciąganie**
- menu po przytrzymaniu: ulubione, ukryj, informacje, odinstaluj
- **foldery**: przytrzymaj aplikację → *Dodaj do folderu*; folder otwiera się jako małe okno

| Edycja aplikacji | Menu aplikacji |
|---|---|
| ![Edycja](docs/screenshots/pl/04-aplikacje-edycja.png) | ![Menu](docs/screenshots/pl/07-menu.png) |

**Widżety Androida** — panel widżetów przyjmuje zwykłe widżety z dowolnych aplikacji
(zegar, pogoda, muzyka, Home Assistant…), z rozmiarem dużym albo średnim i własną kolejnością.
Na tabletach i większości urządzeń działają normalnie.

**Kafelki Home Assistant (REST API / webhook)**
- stan na żywo (odświeżanie co 5 s): otwarta / zamknięta / w ruchu, włączone / wyłączone
- przełączanie dotknięciem, a dla bram i zamków **przytrzymanie 3 s** (żeby nic nie otworzyć przypadkiem)
- najpierw sieć domowa, a gdy jej nie ma — adres zdalny (np. Nabu Casa), więc działa z hotspotu w telefonie
- kafelki duże albo średnie (dwa jeden pod drugim), w jednym panelu z widżetami Androida
- wszystko ustawiane na ekranie: lista encji z wyszukiwarką, nazwa, rozmiar, kolejność
- także **czujniki** (temperatura, wilgotność, drzwi/okna), **kamery** (podgląd, dotknięcie — pełny ekran),
  **sceny i skrypty** (jedno dotknięcie)

| Widżety | Edycja widżetów |
|---|---|
| ![Widżety](docs/screenshots/pl/02-widzety.png) | ![Edycja widżetów](docs/screenshots/pl/03-widzety-edycja.png) |

**Ostatnie aplikacje** (przycisk z dwoma prostokątami) — przełączanie między ostatnio używanymi aplikacjami
i ich zamykanie (✕ albo *Zamknij wszystkie*). Na Ottocaście systemowy przycisk „ostatnie” nic nie robi,
bo należy do wyłączonego Launcher3. Wymaga dostępu do danych o użyciu (ustawienie Androida albo
`adb shell appops set pl.kakaki.autolauncher GET_USAGE_STATS allow`).

**Tryb jazdy** (przycisk z autem) — do 4 dużych przycisków (kafelki HA albo aplikacje) na cały panel.

**Na ekranie** (ustawienia: ołówek → zębatka)
- **Brama przy powrocie** — gdy urządzenie połączy się z domowym Wi-Fi, pojawia się duży baner
  *Otworzyć bramę?* (tylko po co najmniej 3 minutach poza domem, więc zaniki Wi-Fi go nie wywołują). Nic nie otwiera się samo: trzeba przytrzymać przycisk przez 2 sekundy.
- **Teraz gra** — tytuł, okładka i ⏮ ⏯ ⏭ z dowolnej aplikacji muzycznej, w lewym panelu (znika minutę po pauzie).
- **Powiadomienia z Home Assistant** — wiadomości z aplikacji HA jako baner
  (np. *Brama otwarta od 10 minut*). Muzyka i powiadomienia wymagają dostępu do powiadomień
  (ustawienie Androida; nic nie jest nigdzie wysyłane).
- **Pogoda** pod datą, z encji `weather.*` w Home Assistant.
- **Tryb nocny** — wg godzin albo zawsze: motyw Czerń OLED i przyciemniony ekran.
- **Kopia ustawień** — eksport / import wszystkich ustawień do pliku (albo przez adb: `tools/backup.sh`).
- **Głos do Home Assistant** (niebieski mikrofon) — powiedz albo wpisz polecenie (*włącz światło w garażu*);
  trafia do HA Assist, odpowiedź pojawia się jako baner i jest czytana na głos. Wymaga mikrofonu i rozpoznawania mowy.
- **Głośność i jasność** — dotknij zegara albo kafelka ze statystykami.
- **Prognoza pogody** — dotknij linii z pogodą: najbliższe godziny i dni.
- **Muzyka** — pasek postępu; przytrzymaj kartę, aby wybrać źródło muzyki.
- **Wygaszacz** — po N minutach bez dotyku: duży zegar, pogoda, bieżący utwór; nocą przyciemniony.
- **Tryb jazdy automatycznie** — minutę po zniknięciu domowego Wi-Fi otwiera się panel jazdy, po powrocie aplikacje.
- **Po uruchomieniu** — raz po włączeniu: wznów muzykę i/lub otwórz aplikację (np. ABRP).
- **Ostrzeżenia** — baner, gdy CPU przekroczy 85 °C albo wolnej pamięci jest mniej niż 300 MB, ze skrótem do zamykania aplikacji.
- **Aktualizacje** — co 12 godz. sprawdza wydania na GitHubie (można wyłączyć) i instaluje nową wersję w aplikacji;
  Android za każdym razem prosi o potwierdzenie.
- **Profile** — np. *Domyślny* i *Trasa*, każdy z własnymi aplikacjami, kafelkami, motywem i ustawieniami; przełączasz w ustawieniach albo przytrzymując zegar.
- **Kalendarz** — najbliższe wydarzenie z kalendarzy Home Assistant obok pogody; dotknięcie pokazuje cały tydzień.
- **Stan domu** — wybierz drzwi, okna, bramę, zamki, alarm albo światła: 🏠 ✓, gdy wszystko zamknięte i wyłączone,
  a półtorej minuty po zniknięciu domowego Wi-Fi ostrzeżenie, jeśli coś zostało otwarte.
- **Tryb nocny po zachodzie słońca** — według `sun.sun` z Home Assistant zamiast stałych godzin.
- **Zużycie danych** — megabajty zużyte w tym miesiącu poza domem (hotspot) w linii Wi-Fi; przytrzymaj kafelek statystyk, by zobaczyć szczegóły.
- **Kopia w Home Assistant** — ustawienia zapisują się same w danych Twojego użytkownika HA (bez adresu i tokenu HA)
  i wracają jednym dotknięciem po resecie urządzenia.

**Języki** — polski, angielski, niemiecki (wg języka systemu).

**Wygląd** — 8 motywów (m.in. Noc, Grafit, Ocean, Zachód, Czerń OLED, tapeta systemowa).

| Motywy | Motyw „Ocean” |
|---|---|
| ![Motywy](docs/screenshots/pl/06-motywy.png) | ![Ocean](docs/screenshots/pl/05-motyw-ocean.png) |

## Instalacja

1. Pobierz `AutoLauncher.apk` z [Releases](../../releases) albo zbuduj sam (niżej).
2. Zainstaluj: `adb install AutoLauncher.apk` (albo otwórz plik na urządzeniu i zezwól na instalację z tego źródła).
3. Naciśnij **Home** i wybierz **Auto Launcher** jako ekran główny
   (albo Ustawienia → Aplikacje → Aplikacje domyślne → Ekran główny).

Na boksach, które uruchamiają własny launcher na siłę (np. Ottocast), zobacz [docs/ottocast.pl.md](docs/ottocast.pl.md).

## Home Assistant

W panelu widżetów: **ołówek → niebieska ikonka domku**. Podajesz:

- adres w domu (np. `http://192.168.1.10:8123`) i opcjonalnie zdalny (np. Nabu Casa),
- **token długoterminowy** (HA → Profil → Bezpieczeństwo → Tokeny długoterminowe),
- opcjonalnie webhooki — zapasowa droga bez tokenu.

Długich adresów nie trzeba przepisywać — można je wysłać z komputera przez adb:

```bash
cp tools/ha.env.example ha.env   # uzupełnij wartości
tools/ha-config.sh ha.env
```

Kopia i przywracanie wszystkich ustawień (plik zawiera token HA — trzymaj go prywatnie):

```bash
tools/backup.sh export moj-launcher.json
tools/backup.sh import moj-launcher.json
```

Dostęp do powiadomień (pasek muzyki, powiadomienia HA) włączysz w ustawieniach Androida albo przez adb:

```bash
adb shell cmd notification allow_listener pl.kakaki.autolauncher/.NotifService
```

Dane zostają tylko na urządzeniu (w kodzie nie ma żadnych adresów ani kluczy).
Odbiornik konfiguracji przyjmuje dane wyłącznie z adb — inne aplikacje nie mogą podmienić adresu HA.

> **Skąd własne kafelki, skoro launcher obsługuje widżety?** Na tablecie można po prostu dodać
> oficjalny widżet aplikacji Home Assistant. Na Ottocast (i innych boksach z Allwinner) menedżer
> tła AWBMS (`blockBroadcast: true`) nie doręcza broadcastów aplikacjom spoza białej listy
> producenta — widżety takich aplikacji dostają pusty widok, nie odświeżają się i nie reagują
> na dotyk, a zmiana listy wymaga roota. Dlatego powstały kafelki wbudowane w launcher, które
> łączą się z HA bezpośrednio: przez REST API z tokenem (stan na żywo), a bez tokenu przez webhooki.

## Budowanie

Bez Gradle — wystarczy Android SDK (build-tools 36, platforma 37) i JDK (np. z Android Studio):

```bash
./build.sh                  # → build/AutoLauncher.apk
adb install -r build/AutoLauncher.apk
```

Przy pierwszym buildzie powstaje testowy klucz podpisu `keys/launcher.jks` (poza gitem).

Tryb demo do zrzutów ekranu (przykładowe kafelki, bez łączenia z HA):

```bash
adb shell am start -n pl.kakaki.autolauncher/.MainActivity --ez demo true
```

Dodaj `--ez arrive true` albo `--ez notify true`, żeby pokazać baner bramy lub powiadomienia.

## Bezpieczeństwo w aucie

Nie oglądaj filmów i nie obsługuj ekranu w trakcie jazdy — to niebezpieczne i w wielu
krajach zabronione. Filmy tylko na postoju albo dla pasażera.

## Licencja

[MIT](LICENSE)
