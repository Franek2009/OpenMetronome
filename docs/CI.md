# CI: zakres kontroli i przygotowanie wydania

## Wybór zakresu

Workflow **Android verification** sprawdza gotowe PR-y, push na main i ręczne
uruchomienia. Zbieramy powiązane poprawki przed otwarciem PR. Na gałęzi bez
PR push nie uruchamia tej weryfikacji. W draftach zadania są pomijane.
Po oznaczeniu PR jako gotowego oraz po każdej aktualizacji gotowego PR
GitHub pokazuje **CI result**. Pominięte zadania draftu nie potwierdzają testów.

| Zmiana / zdarzenie | Zakres |
| --- | --- |
| Wyłącznie README.md, CHANGELOG.md, PRIVACY.md lub Markdown w docs/ | docs |
| Push na main po scaleniu identycznego, w pełni sprawdzonego PR | reuse |
| Pozostałe zmiany aplikacji, zasoby, źródła sampli, skrypty, workflow, Gradle, schematy, inne ścieżki | full |
| Zmiany mieszane, pusty diff, brak wiarygodnego porównania | full |
| Ręczne workflow_dispatch, również po zmianie samej dokumentacji | full |

Lista lekka jest zamknięta: np. grafika w docs/images/ albo Markdown w assets/
nie są skrótem docs. Zmiana typu pliku lub nadanie Markdownowi prawa wykonania
wybierają full. Przeniesienia sprawdzają starą i nową ścieżkę.

Dla PR porównujemy merge-base SHA bazy i dokładnego HEAD PR. Dla push
sprawdzamy cały zakres before → after, nie tylko ostatni commit. Nieprawidłowy
lub niedostępny zakres wybiera full. Awaria samego narzędzia blokuje CI result;
nie może dać pozornego sukcesu dokumentacji.

## Po scaleniu PR

Tryb `reuse` dotyczy tylko automatycznego push na main. Pierwszy rodzic
commitu scalającego musi odpowiadać poprzedniemu main i być przodkiem
drugiego rodzica, czyli sprawdzonego commitu PR. Drzewa Git drugiego
rodzica i wyniku scalenia muszą być identyczne.

Na GitHubie sprawdzamy ostatni przebieg `android.yml` dla tego SHA z wydarzenia
`pull_request` w tym samym repozytorium. Wszystkie dziewięć zadań z jednej próby
musi zakończyć się sukcesem, w tym obie wersje API dla obu macierzy Androida
oraz iPhone i iPad.
Brak dowodu, błąd API, zmiany przy scaleniu lub inna lista zadań oznaczają
pełny przebieg. Przy zmianie nazw zadań aktualizujemy też `FULL_JOBS`.

W trybie `reuse` ponownie sprawdzamy politykę, odnośniki i diff. Podsumowanie
prowadzi do pełnych wyników PR. Nie tworzymy APK ani nie oznaczamy testów
jako wykonanych dla SHA scalenia. W trybie `full` tabela pokazuje stan
poszczególnych grup zadań. Szczegóły pozostają w logach i artefaktach.

## Lekka ścieżka

Bez JDK, SDK, Gradle, kompilacji APK i emulatorów. Uruchamia testy polityki,
`git diff --check` i kontrolę lokalnych odnośników w zmienionych Markdownach.
Po usunięciu lub przeniesieniu pliku sprawdza też odnośniki do starej ścieżki
w niezmienionych dokumentach. Nie wymusza naprawiania niezwiązanych z tym
historycznych placeholderów.

Sprawdzane są odnośniki inline, referencyjne, obrazy i HTML href/src.
Przykłady w blokach kodu, kod inline i komentarze HTML są pomijane. Kontrola
sprawdza pliki, nie kotwice nagłówków. Nie pobiera zewnętrznych URL, więc
przejściowy błąd sieci nie blokuje PR dokumentacyjnego. Publiczne pliki wydania
sprawdzamy osobno po publikacji.

W podsumowaniu Android ma **NOT RUN — docs-only**. To nie jest PASS JVM,
PCM lub instrumentacji ani dowód pełnej regresji. Przy braku porównania
lokalne linki mają jawne NOT RUN, a aplikacja wymaga full.

## Pełna ścieżka i końcowa bramka

Pozostają JVM PROD/DEV, Lint debug/release, buildy, PCM offline, izolacja,
ciche API26/35 oraz aktualizacje API26/35. Bez fizycznego audio lub wibracji.

Przy przejściowym błędzie repozytorium zależności (np. HTTP 429) w zadaniu
`verify` Gradle czeka 4, 8, 16 i 32 sekundy przed kolejnymi próbami pobrania.
Testów nie ponawiamy. Przy aktualizacji Gradle sprawdzamy ponownie wewnętrzne
opcje `org.gradle.internal.repository.*` używane przez wersję 9.5.

Akcja `.github/actions/release-baseline` przechowuje w cache wyłącznie
historyczne APK. Klucz zawiera wersję i przypiętą sumę SHA-256. Przed użyciem
sprawdzamy zawartość pliku. Brak lub uszkodzenie wymaga ponownego pobrania
z GitHub Releases i zgodnej sumy. Skrypty nadal sprawdzają podpis przed
instalacją. Kandydat, dane testowe i wyniki nie trafiają do tego cache.

Cache utworzony przez PR ma ograniczony zasięg. Po scaleniu w trybie `reuse`
uzupełniamy na `main` brakujące APK 1.0.0 i 0.13.0-beta.3 dla kolejnych PR.
Ta optymalizacja nie wpływa na wynik bramki. Przy pustym cache równoległe
zadania mogą pobrać tę samą wersję więcej niż raz. Liczniki pobrań wydań
obejmują też automatyzację i nie określają liczby użytkowników.

Moduł KMP `:shared` uruchamia te same testy na JVM (`:shared:jvmTest`)
i symulatorze iOS (`:shared:iosSimulatorArm64Test`). Macierz `ios` uruchamia
iPhone’a i iPada równolegle na osobnych maszynach macOS z Xcode 26.4.
Zadanie iPhone’a wykonuje testy KMP oraz kompiluje `:shared` i `:sharedUi`
dla urządzeń ARM64 bez podpisywania. Brak wyników lub pominięte testy wspólne
blokują przejście.

Każda maszyna buduje framework symulatora i generuje projekt przez XcodeGen
według `iosApp/project.yml`. To powtarza część kompilacji, ale pozwala
uruchomić iPada bez czekania na iPhone’a. Błąd jednej gałęzi nie anuluje drugiej.
Podgląd używa roboczego identyfikatora `org.openmetronome.preview` i minimum
iOS 16. To ustawienia kompilacji testowej. Skrypt buduje aplikację bez
podpisu na symulator ARM64 i uruchamia ten sam test XCTest dla rodziny wybranej
przez `--family`. Po kompilacji skrypt sprawdza osadzenie `JournalWidgets.appex`,
identyfikatory, wersje, plik wykonywalny, schemat adresów aplikacji i zgodność
wartości `WidgetAppGroup` w obu plikach Info.plist. Cichy test używa izolowanego
identyfikatora i pomija zapis w App Group. Dostęp grupy po podpisaniu, przyciski
App Intents oraz pracę odtwarzacza należy sprawdzić oddzielnie.
Od iOS 16.4 test otwiera link widgetu „Dodaj aktywność”, anuluje formularz
i sprawdza pustą historię. Dodanie kafelka na ekranie początkowym i jego wygląd
wymagają osobnego odbioru.
Każde zadanie ma limit 20 minut wraz z kompilacją i eksportem
wyników. Czas oczekiwania na dostępność maszyny zależy od GitHuba.
Na każdym symulatorze skrypt najpierw czeka na gotowość systemu (`simctl bootstatus`).
Na jednorazowej maszynie CI opcja `--isolated-runner` zamyka każdy wybrany
symulator po próbie, również po błędzie. Lokalnie pomijamy tę opcję.
Uruchomienie systemu i wykonanie XCTest mają po 360 sekund. Przekroczenie
któregokolwiek limitu blokuje CI, nawet gdy zapisano zrzuty lub wstępne wyniki.
Każda próba XCTest używa osobnego identyfikatora UUID i tymczasowych plików
ustawień, presetów i Dziennika. Ponowne otwarcie z tym samym identyfikatorem korzysta
z tych samych plików. Wariant urządzenia ignoruje ten argument symulatora.
Jeśli podczas startu test wykryje baner Apple Intelligence, zapisuje zrzut
i czeka do 15 sekund na jego zniknięcie. Po jednym dotknięciu „+1” tempo
musi zmienić się ze 120 na 121 BPM. Przy błędzie XCTest skrypt próbuje wypisać
treść asercji z raportu. Test sprawdza też Start, pełny ekran, blokadę, Stop, otwarcie
edytora presetów i zachowanie tempa po powrocie do metronomu. Oba
urządzenia muszą zwrócić wyniki bez błędów i pominięć. Artefakty
`ios-ui-results-iPhone` i `ios-ui-results-iPad` zawierają pakiety `.xcresult` ze zrzutami ekranów. Po udanym
eksporcie można też otworzyć obrazy z folderów `iPhone-screens` i `iPad-screens`.
Swift wybiera na symulatorze cichą symulację, która odrzuca PCM. XCTest
pomija próbę na urządzeniu fizycznym. Testy KMP sprawdzają kolejkę na atrapie
i bufor AVAudioPCMBuffer w pamięci bez aktywowania sesji audio. Wyniki CI
nie potwierdzają dźwięku ani działania w tle.

Na macOS z Xcode, XcodeGen, JDK 21 oraz oboma symulatorami można odtworzyć
sprawdzenie UI z katalogu projektu. Bez `--family` skrypt sprawdza kolejno oba
symulatory. Wymaga tylko frameworka symulatora.

```bash
./gradlew :sharedUi:linkDebugFrameworkIosSimulatorArm64
python3 scripts/test-apple-ui.py
```

CI result wymaga sukcesu kontroli zakresu i lekkich kontroli. W full także
verify oraz wszystkich trzech macierzy ios, quiet i upgrade. Failure, cancelled, brak wyniku lub
nieoczekiwane skipped blokują sukces. W docs i reuse zadania Androida i iOS są
pominięte zgodnie z zakresem i oznaczone NOT RUN. Nie opisujemy lekkiego
przebiegu jako dawnego „5/5 pełnej regresji”.

Artefakty ci-scope i ci-result zawierają SHA, zakres, powód, zmienione ścieżki,
wynik linków i stan bramki. Rzeczywiste czasy zadań są w Actions.
Nie zmieniamy automatycznie ochrony gałęzi. CI result jest stałą kontrolą
do oceny przed scaleniem; dotychczasowe nazwy zadań Androida pozostają.

## Eksperymentalna kompilacja na iPhone’a i iPada

Workflow `experimental-ipa.yml` uruchamia się wyłącznie ręcznie. W GitHub
Actions wybierz **Build experimental unsigned IPA** i sprawdzoną gałąź.
Po zakończeniu porównaj SHA przebiegu z wybranym commitem. Zadanie macOS
buduje `:sharedUi:linkReleaseFrameworkIosArm64`, generuje projekt XcodeGen
i kompiluje konfigurację Release dla `generic/platform=iOS` bez podpisywania.

Skrypt `scripts/package-apple.py` sprawdza platformę i architekturę obu
plików wykonywalnych, obsługę iPhone’a i iPada oraz zgodność rozszerzenia
WidgetKit z aplikacją. Do archiwum trafia wyłącznie `Payload/OpenMetronome.app`
wraz z rozszerzeniem. Skrypt odrzuca m.in. dowiązania, katalogi podpisów
i osadzone profile. Po spakowaniu sprawdza listę plików, CRC i uprawnienia
plików wykonywalnych. Artefakt Actions zawiera eksperymentalny plik
`*-ios-experimental-unsigned.ipa` i `SHA256SUMS`. Jest dostępny przez 7 dni.
Po rozpakowaniu artefaktu sprawdź sumę w katalogu pliku IPA.

```bash
shasum -a 256 -c SHA256SUMS
```

Ten przebieg nie publikuje wydania. Instalacja wymaga osobnego podpisania
aplikacji i rozszerzenia. Odbiór obejmuje także sprawdzenie uprawnień
App Group po podpisaniu oraz działania na urządzeniu. [Plan 1.5](MULTIPLATFORM-1.5.md)
opisuje ograniczenia i osobne zgody na publikację.

## Zasady pracy i wydania

- Najpierw zbieramy wersję, changelog i szkic opisu. Potem pełna regresja
  dokładnego HEAD, scalenie oraz kontrola właściwego zakresu nowego main.
- Przed tagiem wymagane jest **pełne zielone CI dokładnego SHA main**.
  Jeśli automatyczny przebieg miał tryb docs lub reuse, uruchom ręcznie:

  ```bash
  gh workflow run android.yml --ref main
  ```

  Sprawdź headSha, scope=full i wszystkie wymagane zadania PASS. Sam zielony
  CI result w docs lub reuse nie wystarcza. Zgoda na tag, podpis i publikację pozostaje osobna.
- SOURCE_REVISION w APK pozostaje SHA źródła. Nie osłabiamy identyfikacji buildu
  w celu poprawienia cache; lekki zakres w ogóle nie buduje aplikacji.
- Lokalnie wykonujemy potrzebne testy zmiany i reprodukcję błędu. Pełny zestaw
  zaliczony w CI tego samego HEAD nie wymaga bezpowodnego powtarzania lokalnie.
- Jeden podpisany artefakt służy do kontroli, aktualizacji i publikacji.
  Błąd procesu nie uruchamia automatycznie nowego podpisania. Awarię zachowujemy
  jako FAIL; sposób odzyskania i jego zatwierdzenie muszą być jawne.
- Po publikacji aktualizujemy status i linki ścieżką docs. Weryfikacja publicznych
  plików nadal obejmuje anonimowe pobranie, SHA-256, certyfikat i identyczność.
- Aktualizacje dla użytkownika: przy zmianie etapu, błędzie lub potrzebnej
  decyzji; przy długim oczekiwaniu krótki status. Po scaleniu i kontroli CI
  usuwamy gałąź po sprawdzeniu zachowania commitów, bez force-delete.

Procedura i ograniczenia: [wydawanie](RELEASING.md),
[ciche testy](QUIET-STABILIZATION.md), [mapa kodu](CODEBASE_MAP.md).
Automatyczne wznawianie podpisywania/draftu pozostaje poza tym wdrożeniem.

## Podpisana aktualizacja do 1.5.1

Po podpisaniu PROD workflow `release.yml` wywołuje `official-upgrade.yml`.
Draft wymaga dwóch udanych aktualizacji z oficjalnego APK 1.5.0 (kod 28)
do 1.5.1 (kod 29) na świeżych emulatorach API 26 i 35. W obu próbach
workflow sprawdza sumy SHA-256, podpis, pakiet, wersję i brak flagi debug.
Nawet przy trafieniu w cache APK pobieramy aktualne `SHA256SUMS` z wydania.
Test instaluje kandydata przez `adb install -r` bez modyfikacji obu APK.
Osobna aplikacja testowa w `scripts/upgrade-host/` ma własny jednorazowy
podpis i służy wyłącznie do odczytu widgetów z poziomu launchera.

Porównanie kopii v3 obejmuje dane metronomu, sampl, aktywność FIT z notatką,
pochodzenie FIT i korektę grupowania. Host sprawdza sześć identyfikatorów,
treść widgetów i wybory trzech konfigurowalnych instancji. W obu próbach test
sprawdza też tryb automatyczny i obie przypisane palety po aktualizacji.
Wyniki są w artefaktach `official-upgrade-<wersja>-api<poziom>`.
Powtórka z menu Actions wymaga ID przebiegu podpisania dla tagu `v1.5.1`
i sumy SHA-256 podpisanego APK. Używa skryptów z tego samego tagu.

Lokalne próby `--test-1.3.0` i `--test-1.4.0-rc.1` używają kopii z tymczasowym
podpisem. Bramka wydania wymaga oddzielnego wyniku dla oficjalnych APK.
