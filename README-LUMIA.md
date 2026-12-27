> **Historical document.** This file describes `lumia.6` on LineageOS 18.1 (Android 11). For the current build see [README.md](README.md).

# Aparat Lumia — lokalna odmiana Open Camera

Wersja 1.56.2-lumia.6 (9606), pakiet `org.lineageos.lumiacamera`.
Przygotowano 29 października 2026 dla Lumii 950 (talkman, RM-1104), LineageOS 18.1 / Android 11.

Bazą jest Open Camera 1.56.2, oficjalne repozytorium:
https://git.code.sf.net/p/opencamera/code
Commit: 0dd4cbe78872df2c6e4eb6cee3fb0d5637b0f52e.
Licencja GPL-3.0-or-later; zachowano oryginalne informacje o autorach, licencjach i bibliotekach.
To lokalna modyfikacja; nie jest aplikacją Microsoftu ani oficjalną wersją Open Camera.

## Zakres zmian

Osobny pakiet i nazwa, panel „LUMIA • OPCJE” z 63 pozycjami dla obu modułów,
mapowanie obsługiwanych ustawień do rzeczywistych ustawień Open Camera/Camera1,
kontrolowane wywołania specyficzne dla sterownika talkman, rozpoznawanie przenośnej karty SD.
Wybory nieobsługiwane pozostają widoczne i opisane jako nieaktywne.
Nie emuluje się DNG, OIS, Rich Capture ani Living Images.

Źródła panelu: `LumiaControls.java`, `LumiaOptionsActivity.java` oraz
`app/src/main/assets/lumia_features.json`.
Pozostałe modyfikacje to małe punkty podłączenia panelu, identyfikacja pakietu i nazwa aplikacji.
Rozszerzenia ręcznej ostrości oraz RGB stosuje się po pierwszej prawdziwej klatce.
Nie wysyła się nieobsługiwanego polecenia temperatury barwowej Kelvin.

## Kompilacja

Wymagane JDK 17, Android SDK platform 36 i build-tools 36.0.0.
Gradle Wrapper 8.13 i Android Gradle Plugin 8.13.2 są określone w źródłach.
Minimalny Android 7 (API 24); testy wykonano wyłącznie na Androidzie 11 / talkman.

Ustaw `JAVA_HOME` na JDK 17 oraz `ANDROID_HOME` na swój SDK (lub dodaj
`sdk.dir` w lokalnym, niepublikowanym `local.properties`).
Z katalogu tych źródeł wykonaj:

```
./gradlew --no-daemon assembleRelease
```

Wynik: `app/build/outputs/apk/release/app-release-unsigned.apk`.
Podpisz własnym kluczem przy użyciu Android SDK apksigner.
Prywatny klucz użyty do lokalnej instalacji pozostaje poza tą paczką źródeł.
APK z nowym kluczem nie zaktualizuje istniejącej instalacji podpisanej innym kluczem.
Przy pierwszej kompilacji potrzebne jest połączenie z oficjalnymi repozytoriami zależności.

## Weryfikacja i ograniczenia

Weryfikacja na urządzeniu potwierdziła zdjęcia JPEG z obu modułów,
krótkie wideo 1080p z dźwiękiem i przejście podgląd → opcje → podgląd.
Nie dowodzi to identycznej jakości AF, OIS, kolorów, dźwięku ani stabilności jak w Windowsie.
Wczesna próba aplikacji zbiegła się z samoczynnym restartem telefonu;
przyczyna nie została zachowana w logu poprzedniego uruchomienia.
Późniejsze kontrolowane próby nie odtworzyły restartu.
Karta SD jest obecnie zaadaptowana jako pamięć wewnętrzna; osobny zapis SAF na kartę
nie został zweryfikowany w tym stanie i aplikacja wskazuje brak przenośnego nośnika.
Pełną tabelę funkcji i dowody testów dostarczono obok APK.

## Korekta automatyki — 30.10.2026

Powrót z panelu Lumia do Auto zeruje także kompensację ekspozycji EV.
Usuwa zapisany override EV i ustawia natywne EV=0, aby późniejsze zmiany
natywnym suwakiem nadal działały. Nie uznaje się tego za zakończoną
kalibrację autofocusu ani profilu obrazowania względem Windowsa.

## Historia: tylny autofocus kontrastowy 9604–9605 — 30.10.2026

W trybie zdjęć Auto/Makro na talkman pomiar korzysta z rzeczywistych klatek NV21.
Przeszukuje bezpieczną skalę ręcznego sterowania 0–100, zawęża pomiar wokół
najlepszego miejsca i sprawdza kontrast ponownie po powrocie obiektywu.
Wybór Auto nie korzysta z pięciosekundowej pamięci wcześniejszego ustawienia
przy zwykłym pojedynczym zdjęciu. Ręczna ostrość, przód i wideo zachowują swoje ścieżki.
Nie zmienia się kalibracji, firmware ani granic ruchu sterownika.

Wersja 9605 odrzuca dwie klatki po ruchu i sprawdza metadane `cur-focus-scale`,
gdy HAL je udostępnia. Pomiar ma limit 18 sekund, anulowanie po zamknięciu
podglądu i przywracanie wcześniejszej blokady ekspozycji. W ciemności lub bez
wyraźnego maksimum nie potwierdza ostrości; zdjęcie nadal można zachować,
z ostrzeżeniem. Ostatni wynik i pomiary liczbowe zapisuje w wewnętrznych
ustawieniach aplikacji, bez zapisywania klatek podglądu.

Zdjęcia użytkownika wykonane na 9604 nadal wykazały gorszą czytelność niż
w Windowsie. Zmiany 9605 wymagają kolejnych zdjęć w powtarzalnym ustawieniu;
testy programu nie dowodzą optycznej zgodności z Windowsem.

## Natywny autofocus i kalibracja modułu — 9606

Domyślnie pracuje natywny autofocus Camera1. Oddzielna poprawka biblioteki
strojenia na tym telefonie ustawia dwa punkty domyślne z użyciem fabrycznej
kalibracji NVM EACA05. Polecenie startowe napędu zmieniło się z 723 na 901;
potwierdzono je w logu sterownika. Pozostałe strojenie algorytmu w tej
bibliotece nadal pochodzi z Clarka — nie jest to pełny port algorytmu Windowsa.

Zwykłe pojedyncze zdjęcie Auto/Makro wymaga bieżącego pomiaru również na
natywnej ścieżce. Skan kontrastowy pozostaje narzędziem porównawczym,
włączanym wyłącznie flagą diagnostyczną lumia_rear_contrast_af_enabled.
Bez tej flagi nie uruchamia się. Nowe zapisy diagnostyczne zachowują wynik
i czas natywnego AF oraz surowe parametry zgłaszane przy wyzwoleniu zdjęcia.
Nie poprawiają ani nie zastępują błędnych metadanych EXIF; wartości HAL
mogą być niepełne. Historia obejmuje najwyżej 20 wyzwoleń, bez klatek obrazu.

Na urządzeniu potwierdzono uruchomienie natywnego AF (162 ms, success=true),
ponowne żądanie ostrości i zamknięcie bez restartu lub zmiany zdjęć.
Zdjęcia 9605 nadal ustępują Windowsowi. Nie wykonano porównawczych zdjęć 9606:
użytkownik nie może teraz ustawić nieruchomego celu. Jakość i zachowanie 1:1
pozostają celem do zweryfikowania, a nie wynikiem ogłoszonym przez ten test.

## Ostrość przed zdjęciem (re16.cafwait, domyślnie wyłączone)

`persist.vendor.camera.talkman.re16.cafwait=1` (usługa zgłasza bit w odpowiedzi v6),
tylko tryb Standard i ciągły AF. Kolejność jak w `FocusEngine.AssureFocusAsync`:
ostrość jest - zdjęcie; AF szuka - czekanie na CAF najwyżej 1000 ms; brak ostrości -
jeden przebieg AF; nadal brak - obiektyw na odległość hiperfokalną, zdjęcie, powrót
do CAF. Całość najwyżej 5000 ms, potem zdjęcie bez dalszych kroków, także przy błędzie
(jak `CaptureFocusTask`: wyjątek z ostrzenia jest logowany i pomijany).
NIE 1:1 z Windows: czekanie na obiektyw (do 500 ms, 3 wyniki w spoczynku).
Bez `LENS_INFO_HYPERFOCAL_DISTANCE` lub trybu AF OFF zdjęcie powstaje od razu po
nieudanym przebiegu, jak dotąd. Nie sprawdzone na telefonie.

## Twarz w zdjęciu dla Windows ARC (re16.arcface, domyślnie wyłączone)

Gdy usługa zgłosi bit 8 pola height w odpowiedzi v6, aplikacja wysyła przed żądaniem
renderu żądanie v11 (40 bajtów: `FROI`, wersja, kamera, liczba, czas RAW, prostokąt
w ułamkach pełnego kadru RAW, przed obrotem i lustrem). Główna twarz wybierana jak
w `CProcessor_FaceTracker::CalculateFaceWeights`. Twarze pochodzą z wyniku klatki
RAW; gdy ich nie ma, z klatki podglądu odległej o najwyżej 250 ms (NIE 1:1).
Błąd v11 nie wstrzymuje renderu. Wymaga włączonego wykrywania twarzy w ustawieniach
(domyślnie wyłączone, więc domyślnie nic nie jest wysyłane). Nie sprawdzone na telefonie.

## Pomiar decyzji o scenie

Przy `re16.shottime=1` każde zdjęcie zapisuje linię `RE16_SCENE` (tryb, scena, liczba
klatek 3A, ISO i czas z podglądu) także wtedy, gdy plan serii nie jest pobierany.
Scena ma sens przy włączonym Rich Capture (`rich=true`).

## Rich Capture „Włączone” (re16.richon, domyślnie wyłączone)

Gdy usługa zgłosi bit 9 pola height (0x200), wybór „Włączone” zostaje w zwykłym trybie
zdjęć i żąda od 3A trybu 10 zamiast 0 (jak `LumiaDeviceMFT`): HDR w jasnych scenach bez
progu kontrastu. Scena 7 (LowLight) nie ma u nas potoku, powstaje pojedyncze zdjęcie
(NIE 1:1 z Windows). Bez bitu „Włączone” to jak dotąd tryb zdjęć HDR; kto miał go
wybrany przed włączeniem propa, musi wybrać „Włączone” ponownie. Nie sprawdzone na telefonie.

## Łączenie klatek RAW w zwykłym zdjęciu (persist.debug.lumia.rawmerge, domyślnie wyłączone)

**NIE 1:1 z Windows**, który robi zwykłe zdjęcie z jednej klatki. Zaraz po zdjęciu tylny aparat
robi z tymi samymi ustawieniami 1–3 klatki samego RAW-u (ISO od 100: 1, od 200: 2, od 400: 3;
łącznie najwyżej 400 ms, mniej przy małej ilości pamięci). `LumiaRawMerger` wyrównuje je do RAW-u
zdjęcia i uśrednia tam, gdzie różnica mieści się w zmierzonym szumie; ruch zostaje z pierwszej
klatki. Kolor, tony i odszumianie robi dalej oryginalny Windows ARC, z tym samym nagłówkiem
pakietu, więc jego odszumianie nie wie, że szumu jest mniej, i może wygładzać za mocno.

Bez zmian zostają: HDR i LLF z Rich Capture, Dynamic Flash, zdjęcia z lampą, ręczne ISO, ZSL,
przód, wideo, JPEG z HAL i DNG. Każdy błąd kończy się zdjęciem z jednej klatki. Zdjęcie zrobione,
zanim poprzednie się przetworzy, też jest z jednej klatki. Prop trzeba ustawić przed otwarciem aparatu:

    adb shell setprop persist.debug.lumia.rawmerge 1
    adb logcat -s LumiaRawBurst LumiaWindowsArc

`RAWMERGE_APPLIED` podaje wagę, jasność i przesunięcie każdej klatki, szum i czasy.
Nie sprawdzone na telefonie. Kolejność kroków jak w Arco (PrzemekWolw/talkman-camera, GPL-3.0) i HDR+;
kod własny, na CPU. Testy: `LumiaRawMergerTest`, `tools/tests/test_lumia_raw_burst.py`.
