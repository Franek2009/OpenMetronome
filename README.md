# OpenMetronome

Metronom na Androida dla muzyków, którzy chcą ćwiczyć tempo i własne poczucie
pulsu. Darmowy, otwartoźródłowy i całkowicie offline. Bez reklam, subskrypcji,
kont i Google Play Services.

## Pobierz i zacznij ćwiczyć

### Wydanie stabilne — OpenMetronome 1.2.1

**[Pobierz stabilne APK 1.2.1](https://github.com/Franek2009/OpenMetronome/releases/download/v1.2.1/OpenMetronome-1.2.1.apk)**

[Opis wydania i wyniki testów](https://github.com/Franek2009/OpenMetronome/releases/tag/v1.2.1)
· [Sumy SHA-256](https://github.com/Franek2009/OpenMetronome/releases/download/v1.2.1/SHA256SUMS)
· [Fingerprint certyfikatu](https://github.com/Franek2009/OpenMetronome/releases/download/v1.2.1/SIGNING-CERT-SHA256.txt)

Wymagany Android **8.0 lub nowszy**. Interfejs jest po polsku; obsługuje
telefony i tablety w pionie oraz poziomie.

1. Pobierz APK i otwórz plik. Jeżeli Android poprosi, zezwól przeglądarce
   lub menedżerowi plików na instalowanie aplikacji z tego źródła.
2. Zainstaluj aplikację na istniejącej oficjalnej wersji, bez odinstalowywania.
3. Ustaw tempo i naciśnij **Start**.

Zachowujemy pakiet `org.openmetronome` i dotychczasowy podpis.
**APK debug lub z innych źródeł mogą mieć inny certyfikat.** Jeśli Android
odrzuca aktualizację, nie usuwaj aplikacji ani jej danych w celu obejścia
niezgodności — [podpis i aktualizacje](docs/RELEASING.md).
Przed aktualizacją warto zachować własną kopię `.ombak`.

### W przygotowaniu — OpenMetronome 1.3.0

W [wersji 1.3.0](docs/releases/1.3.0.md) usuwamy wibracje metronomu.
Wizualny puls pozostaje dostępny. Starsze ustawienia i presety można
wczytać bez zmian, a aplikacja pomija zapisaną opcję wibracji.

### Publiczny kandydat — OpenMetronome 1.3.0-rc.2

RC2 jest publicznym **prerelease** do wypróbowania nowych funkcji. GitHub
nadal oznacza 1.2.1 jako najnowsze wydanie stabilne.

**[Pobierz APK 1.3.0-rc.2](https://github.com/Franek2009/OpenMetronome/releases/download/v1.3.0-rc.2/OpenMetronome-1.3.0-rc.2.apk)**

[Opis wydania RC2](https://github.com/Franek2009/OpenMetronome/releases/tag/v1.3.0-rc.2)
· [Sumy SHA-256 RC2](https://github.com/Franek2009/OpenMetronome/releases/download/v1.3.0-rc.2/SHA256SUMS)
· [Raport odbioru RC2](docs/V1.3-RC2-VALIDATION.md)

- **Aktywności muzyczne i statystyki.** Zapisuj lekcje, próby, koncerty i ćwiczenia
  bez metronomu. Przełączaj zakres statystyk między metronomem a całą
  aktywnością. Nakładające się okresy liczą się raz.
- **Grupowanie odtworzeń.** Łącz odtworzenia w sesje ćwiczeniowe automatycznie
  lub koryguj grupy ręcznie. Przerwy nie zwiększają czasu gry metronomu.
- **Widgety 2.0.** Wybieraj zakres statystyk osobno dla każdego widgetu.
  Skróty otwierają formularz dodawania aktywności z opcjonalnym szablonem.
- **Lokalny import Garmin FIT.** Wybieraj pliki z urządzenia, sprawdzaj
  podgląd, wykrywaj duplikaty i zachowuj pauzy tam, gdzie plik pozwala
  odtworzyć przedziały. Import nie wymaga Garmin Connect.
- **Pełna kopia `.ombak` v3.** Obejmuje aktywności, korekty grupowania
  i metadane pochodzenia FIT. RC2 odczytuje również starsze kopie v1 i v2.
  W razie korzystania z eksportu zgodności v2 aktywności i korekty są pomijane.

## Nowości 1.2 — widgety pulpitu

Mini Metronom, większy panel Start/Stop z procentami tempa i widget statystyk
z czasem ćwiczeń dzisiaj. Wszystkie korzystają ze wspólnego stanu aplikacji,
bez animowanego pulsu ani osobnego zegara audio.

Start/Stop steruje wspólną sesją; dotknięcie BPM otwiera metronom. Procenty
zmieniają mnożnik bez nadpisywania bazy. Zapis `120 × 75%` pokazuje bazę
i wybrany procent; strzałka `→` oznacza zmianę oczekującą na zastosowanie.
Przy 100%, bez oczekującej zmiany, ta linia znika. Większa wysokość panelu odsłania −1/+1 bazy.
Widget statystyk pokazuje zapisany czas dzisiaj, serię i aktywne dni tygodnia;
dotknięcie otwiera Statystyki.

[Obsługa, rozmiary i ograniczenia](docs/WIDGETS.md)
· [Opis wydania 1.2.0](docs/releases/1.2.0.md).

## Funkcje wprowadzone w 1.1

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

## Co potrafi?

- Zmiana tempa przyciskami, suwakiem, wpisywaniem BPM i tap tempo.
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

## Kopie i zgodność w stabilnym 1.2

1.2 zachowuje bazę i formaty danych z 1.1, bez nowej migracji Room
ani zmiany `.ombak`. Importuje v1 i v2; domyślnie eksportuje v2. Starsze 1.0 nie
odczyta v2. Osobny eksport zgodny v1 ostrzega o pominięciach i odrzuca
nowe metra lub barwy, których 1.0 nie obsługuje. Nie podmieniamy ich na inne.
Nie zakładamy możliwości cofnięcia instalacji do niższego versionCode.

## Jak wygląda?

| Metronom | Pełny ekran | Statystyki |
| --- | --- | --- |
| ![Ekran główny po 1.1](docs/images/phone-current.png) | ![Pełny ekran](docs/images/fullscreen-current.png) | ![Podsumowanie statystyk](docs/images/statistics-current.png) |

Aktualne zrzuty interfejsu po 1.1 pochodzą z cichych testów emulatora API35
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

Regresja obejmuje JVM, PCM offline, Lint, buildy, ciche testy API26/35,
migracje, backup/restore i aktualizacje z porównaniem danych.
Oficjalny APK 1.2.1 przeszedł kontrolę podpisu i aktualizacje z oficjalnego
1.2.0 na świeżych API 26/35, z porównaniem ustawień, presetów, historii,
statystyk i dokładnych bajtów własnego sampla. [Raport 1.2.1](docs/V1.2.1-VALIDATION.md).
Odbiór widgetów w launcherze Samsunga pozostaje niepotwierdzony.

Użytkownik potwierdził prawidłową aktualizację i import statystyk oraz
zaakceptował odsłuch prototypów trzech barw. To nie jest automatyczne
potwierdzenie wszystkich scenariuszy M6 finalnego APK 1.1.
Historyczny odbiór RC2 na Samsungu A56 opisano w
[checkliście M6](docs/M6-ACCEPTANCE.md); nie przypisujemy go nowej wersji.

**Jitter i latencja fizycznego wyjścia pozostają niezmierzone.** Testy PCM
nie są pomiarem głośnika. Pełny dysk może uniemożliwić zapis najnowszych danych;
nie gwarantujemy działania na wszystkich urządzeniach i trasach audio.

Znalazłeś problem? [Zgłoś go na GitHubie](https://github.com/Franek2009/OpenMetronome/issues),
podając wersję aplikacji, model urządzenia, Androida i kroki odtworzenia.
Nie przesyłaj kluczy podpisu ani prywatnych danych.

## OpenMetronome DEV

DEV jest osobnym narzędziem dla deweloperów, z odrębnym pakietem, danymi,
podpisem i oznaczoną ikoną. Nie zastępuje zwykłej aplikacji.
Wydanie 1.2.1 obejmuje wyłącznie zwykły APK.

**Pełna rejestracja sesji DEV jest wyłączona** po niezaliczonej kwalifikacji
narzutu API26. Wynik FAIL pozostaje jawny; nie obiecujemy raportu nowej sesji.
Kod i dotychczasowa beta DEV pozostają dostępne dla zainteresowanych:
[stan diagnostyki](docs/DEV-DIAGNOSTICS.md), [warianty i build](docs/BUILD-VARIANTS.md),
[historyczna beta.1](https://github.com/Franek2009/OpenMetronome/releases/tag/v1.1.0-beta.1).
Dodatkowe brzmienia, w tym osobna barwa „Drewniany”, nie są warunkiem wydania 1.1.

## Prywatność i współpraca

Dane pozostają na urządzeniu. Nie ma analityki, reklam ani komunikacji
z naszym serwerem; eksport uruchamiasz samodzielnie. [Prywatność](PRIVACY.md).

Projekt w Kotlinie i Jetpack Compose, na licencji [MIT](LICENSE).
Dystrybucja przez GitHub Releases; Google Play i F-Droid nie są obecnie kanałami projektu.

[Budowanie i testy](docs/BUILDING.md)
· [Architektura](docs/ARCHITECTURE.md)
· [Mapa kodu](docs/CODEBASE_MAP.md)
· [Roadmapa](docs/ROADMAP.md)
· [Proces wydawniczy](docs/RELEASING.md)
