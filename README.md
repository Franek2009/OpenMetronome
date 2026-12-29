# OpenMetronome

OpenMetronome pomaga ćwiczyć tempo i poczucie pulsu. Działa offline, bez reklam,
subskrypcji i konta. Jest darmowy i ma otwarty kod źródłowy.

- **[Android](#android)** · stabilne wydanie 1.5.0 dla telefonów i tabletów.
- **[iPhone i iPad](#iphone-i-ipad)** · wersja eksperymentalna do samodzielnego podpisania.

## Android

**[Pobierz stabilne APK 1.5.0](https://github.com/Franek2009/OpenMetronome/releases/download/v1.5.0/OpenMetronome-1.5.0.apk)**

[Opis wydania](https://github.com/Franek2009/OpenMetronome/releases/tag/v1.5.0)
· [Weryfikacja kodu](https://github.com/Franek2009/OpenMetronome/actions/runs/52517577630)
· [Sumy SHA-256](https://github.com/Franek2009/OpenMetronome/releases/download/v1.5.0/SHA256SUMS)
· [Odcisk certyfikatu](https://github.com/Franek2009/OpenMetronome/releases/download/v1.5.0/SIGNING-CERT-SHA256.txt)

Wymagany Android **8.0 lub nowszy**. Aplikacja ma polski interfejs, działa
w pionie i poziomie oraz nie wymaga usług Google Play.

1. Pobierz APK i otwórz plik. Jeżeli Android poprosi, zezwól przeglądarce
   lub menedżerowi plików na instalowanie aplikacji z tego źródła.
2. Zainstaluj aplikację na istniejącej oficjalnej wersji, bez odinstalowywania.
3. Ustaw tempo i naciśnij **Start**.

Zachowujemy pakiet `org.openmetronome` i dotychczasowy podpis.
**APK debug lub z innych źródeł mogą mieć inny certyfikat.** Jeśli Android
odrzuca aktualizację, nie usuwaj aplikacji ani jej danych w celu obejścia
niezgodności — [podpis i aktualizacje](docs/RELEASING.md).
Przed aktualizacją zapisz kopię `.ombak` poza aplikacją. Jeśli używasz własnych
motywów, wyeksportuj je osobno do JSON. [Zakres kopii](#kopie-i-zgodność).

## iPhone i iPad

**Wersja eksperymentalna dla iOS i iPadOS 16 lub nowszych.** Możesz korzystać
z metronomu, presetów, Dziennika i kopii `.ombak`. Część widgetów wymaga
systemu w wersji 17 lub nowszej. Polecenia Start i Stop otwierają aplikację.

[Pakiet testowy w GitHub Actions](https://github.com/Franek2009/OpenMetronome/actions/runs/52517585243)
zawiera niepodpisany plik `.ipa` i sumę SHA-256. GitHub przechowuje artefakt
przez 7 dni. [Instrukcja budowania pakietu](docs/CI.md#eksperymentalna-kompilacja-na-iphonea-i-ipada)
opisuje też sposób sprawdzenia sumy.

Przed instalacją trzeba podpisać aplikację i rozszerzenie WidgetKit. Oba
muszą mieć dostęp do tej samej grupy App Group, aby widgety mogły odczytać
dane. Instalacja, dźwięk w tle i współpraca z widgetami na fizycznych
urządzeniach Apple pozostają do sprawdzenia.

## Co się zmieniło w 1.5.0

Android i iOS korzystają ze wspólnego silnika metronomu w Kotlin Multiplatform.
Oba systemy tak samo obliczają rytm, zmiany tempa i statystyki ćwiczeń.
Na Androidzie zachowaliśmy dotychczasową obsługę odtwarzania w tle i format
kopii v3.

[Zmiany i instrukcja aktualizacji z 1.4.0](docs/releases/1.5.0.md)
· [Zakres wersji iOS i ograniczenia](docs/MULTIPLATFORM-1.5.md)

## Obsługa na Androidzie

- **Nawigacja.** Dolny pasek prowadzi do metronomu, presetów, Dziennika
  i ustawień. Na głównym ekranie znajdziesz podziałkę tempa, metrum i trening.
- **Dziennik.** Dodaj szybki wpis za 15, 30, 45 lub 60 minut ćwiczeń.
- **Motywy.** W **Więcej → Motywy** wybierz jedną z 30 palet lub utwórz własną.
  Możesz przypisać osobne palety do jasnego i ciemnego trybu systemu.

### Widgety pulpitu

Do wyboru jest sześć widgetów. Mini Metronom i Sterowanie metronomem korzystają
z tej samej sesji co aplikacja. Statystyki ćwiczeń pokazują czas praktyki.
Dodaj aktywność, Szablon aktywności i Skróty aktywności otwierają formularz
nowego wpisu w Dzienniku.

Start/Stop steruje wspólną sesją; dotknięcie BPM otwiera metronom. Procenty
zmieniają mnożnik bez nadpisywania bazy. Zapis `120 × 75%` pokazuje bazę
i wybrany procent; strzałka `→` oznacza zmianę oczekującą na zastosowanie.
Przy 100%, bez oczekującej zmiany, ta linia znika. Większa wysokość panelu odsłania −1/+1 bazy.
Widget statystyk pokazuje zapisany czas dzisiaj, serię i aktywne dni tygodnia;
dotknięcie otwiera Dziennik.

[Obsługa, rozmiary i ograniczenia](docs/WIDGETS.md)
· [Opis wydania 1.2.0](docs/releases/1.2.0.md).

### Funkcje wprowadzone w 1.1

- **Pełny ekran:** duże BPM, puls i takt, blokada dotyku z dostępnym Stop,
  opcjonalne utrzymywanie ekranu i ograniczenie migania. Przejście bez restartu sesji.
- **Procenty tempa:** 100/75/50/25% niezależnie od bazy 20–300 BPM;
  wynik 5–300 BPM. Rampa zmienia bazę. Zmiana tempa od następnego taktu
  albo następnego pulsu, który silnik może jeszcze bezpiecznie przeplanować.
- **Trening:** odliczanie 0/1/2 takty poza czasem praktyki, dodatkowe metra
  5/4, 7/4, 5/8 i 7/8 oraz grupowanie akcentów 5/8 i 7/8.
- **Statystyki 2.0:** cały czas ćwiczeń dzisiaj, Podsumowanie / Historia /
  Analiza, kalendarz, filtry i szczegóły sesji. Konfigurowalne progi domyślne
  20 s/sesję i 5 min/aktywny dzień nie usuwają krótkich sesji z historii.
  Nieznany przebieg dawnych sesji nie jest przedstawiany jako zero.
- **Trzy dodatkowe brzmienia:** Naturalny, Suchy i Naturalny niski, każde
  z osobnym akcentem. Sześć dotychczasowych brzmień zachowano bez zmian.
- Krótsze podpisy w interfejsie; instrukcje pozostają w dokumentacji.

[Ćwiczenie i pełny ekran](docs/PRACTICE-1.1.md)
· [Statystyki i zgodność danych](docs/STATISTICS-2.md)
· [Pochodzenie sampli i licencje](assets/samples/PROVENANCE.md)
· [Changelog](CHANGELOG.md)

### Co potrafi aplikacja?

- Zmiana tempa przyciskami, podziałką, wpisywaniem BPM i tap tempo.
- Metrum, akcenty, podziały rytmiczne i wizualny puls.
- Trening pulsu: losowa cisza, całe ciche takty i rosnąca trudność.
- Automatyczne zwiększanie i zmniejszanie tempa.
- Dziewięć brzmień, import własnych sampli WAV/MP3/OGG i regulacja głośności.
- Odtwarzanie w tle i zatrzymywanie z powiadomienia.
- Presety, lokalna historia, serie i statystyki ćwiczeń.
- Eksport CSV oraz kopie ustawień, presetów, historii i własnych sampli `.ombak`.

W **6/8 BPM oznacza ósemki** — sześć głównych pulsów na takt.
CSV służy do analizy; do przywracania danych używaj `.ombak`.

[Instrukcja użytkowania](docs/USAGE.md)
· [Brzmienia i import własnych sampli](docs/CUSTOM-SAMPLES.md)

## Kopie i zgodność

Do przeniesienia danych ćwiczeń użyj kopii `.ombak` v3. Kopia pomija własne
motywy i wybór palet dzień/noc. Każdy własny motyw wyeksportuj osobno do JSON.
OpenMetronome 1.5.0 na Androidzie odczytuje też kopie v1 i v2. Kopie v3 obsługują również
wydania 1.4.0, 1.3.0 i 1.3.0-rc.2. Wersja 1.2.1 i wcześniejsze wydania stabilne nie otworzą kopii v3.
Eksport zgodności v2 pomija aktywności muzyczne
i korekty grupowania. Przed aktualizacją zachowaj kopię z dotychczasowej wersji.

## Zrzuty z wcześniejszych wersji

| Metronom | Pełny ekran | Statystyki |
| --- | --- | --- |
| ![Ekran główny po 1.1](docs/images/phone-current.png) | ![Pełny ekran](docs/images/fullscreen-current.png) | ![Podsumowanie statystyk](docs/images/statistics-current.png) |

Zrzuty interfejsu po 1.1 pochodzą z cichych testów emulatora API35
na gałęzi przygotowującej 1.2. Używają izolowanych danych testowych;
odtwarzanie jest zatrzymane. Nie są odbiorem fizycznego audio.

### Widgety 1.2.0

| Mini Metronom | Sterowanie | Statystyki |
| --- | --- | --- |
| ![Mini Metronom — podgląd](docs/images/widget-mini.png) | ![Sterowanie metronomem — podgląd](docs/images/widget-control.png) | ![Statystyki — podgląd](docs/images/widget-statistics.png) |

Renderowane na emulatorze zasoby widgetów, z przykładowymi danymi.
Rozmiary i marginesy na pulpicie zależą od launchera.
[Zawartość, sterowanie i ograniczenia](docs/WIDGETS.md).

## Weryfikacja i ograniczenia

[Pełna weryfikacja 1.5.0](https://github.com/Franek2009/OpenMetronome/actions/runs/52517577630)
objęła testy wspólnego silnika, analizę PCM offline, testy Androida na API 26
i 35 oraz testy interfejsu na symulatorach iPhone’a i iPada.
Test iPhone’a przeszedł przy drugiej próbie po przekroczeniu limitu czasu.

[Podpisaną aktualizację z 1.4.0 do 1.5.0](https://github.com/Franek2009/OpenMetronome/actions/runs/52527767961)
sprawdziliśmy na emulatorach Androida 8.0 i 15 (API 26 i 35). W obu próbach
zachowały się ustawienia, presety, historia, sample, aktywności, dane FIT
i korekty grupowania. Po aktualizacji sprawdziliśmy też konfiguracje sześciu
widgetów oraz automatyczny wybór palet na dzień i noc.
Odbiór widgetów w launcherze Samsunga pozostaje otwarty.

**Jitter i latencja fizycznego wyjścia pozostają niezmierzone.** Testy PCM
nie są pomiarem głośnika. Pełny dysk może uniemożliwić zapis najnowszych danych;
nie gwarantujemy działania na wszystkich urządzeniach i trasach audio.

Znalazłeś problem? [Zgłoś go na GitHubie](https://github.com/Franek2009/OpenMetronome/issues),
podając wersję aplikacji, model urządzenia, wersję systemu i kroki odtworzenia.
Nie przesyłaj kluczy podpisu ani prywatnych danych.

## OpenMetronome DEV

DEV jest osobnym narzędziem dla deweloperów, z odrębnym pakietem, danymi,
podpisem i oznaczoną ikoną. Nie zastępuje zwykłej aplikacji.
W wydaniu 1.5.0 na Androida udostępniamy wyłącznie zwykły APK.

**Pełna rejestracja sesji DEV jest wyłączona** po niezaliczonej kwalifikacji
narzutu API26. Wynik FAIL pozostaje jawny; nie obiecujemy raportu nowej sesji.
Kod i dotychczasowa beta DEV pozostają dostępne dla zainteresowanych:
[stan diagnostyki](docs/DEV-DIAGNOSTICS.md), [warianty i build](docs/BUILD-VARIANTS.md),
[historyczna beta.1](https://github.com/Franek2009/OpenMetronome/releases/tag/v1.1.0-beta.1).
Dodatkowe brzmienia, w tym osobna barwa „Drewniany”, nie są warunkiem wydania 1.1.

## Prywatność i współpraca

Dane pozostają na urządzeniu. Nie ma analityki, reklam ani komunikacji
z naszym serwerem; eksport uruchamiasz samodzielnie. [Prywatność](PRIVACY.md).

Projekt korzysta z Kotlin Multiplatform, Jetpack Compose i Compose Multiplatform.
Kod jest dostępny na licencji [MIT](LICENSE).
Dystrybucja przez GitHub Releases; Google Play i F-Droid nie są obecnie kanałami projektu.

[Budowanie i testy](docs/BUILDING.md)
· [Architektura](docs/ARCHITECTURE.md)
· [Mapa kodu](docs/CODEBASE_MAP.md)
· [Roadmapa](docs/ROADMAP.md)
· [Proces wydawniczy](docs/RELEASING.md)
