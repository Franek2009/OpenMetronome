# OpenMetronome 1.5 — plan migracji

Celem 1.5.0 jest utrzymanie jednej implementacji zachowania metronomu na
Androidzie, iPhonie i iPadzie. Punktem odniesienia jest [wydane 1.4.0](releases/1.4.0.md).
Aplikacja Androida `:app` korzysta z modeli tempa w module KMP `:shared`.
Kolejne etapy i wydania Apple pozostają planowane. Zakres kończy się na funkcjach 1.4.0, bez stroika,
synchronizacji i zmian formatu kopii.

## Kolejność prac i kryteria odbioru

Każdy etap dzielimy na małe PR-y. Po każdym przeniesieniu Android korzysta
z przeniesionego kodu. Nie utrzymujemy dwóch produkcyjnych silników.

1. **Domknięcie 1.4.** Osobno scalić README i CHANGELOG z linkami do publicznego
   APK, sumy, certyfikatu i wyników aktualizacji. Sprawdzić ścieżkę docs w CI.
2. **Pierwszy PR z kodem.** Dodać moduł KMP `:shared` bez zależności od UI.
   Przenieść `Tempo`, `TempoPercent`, `TempoChange` i ich czyste testy, zachowując
   nazwy pakietów, wartości, walidację, sposób wyświetlania i zgodność zapisów.
   Użyć wspólnych przypadków w `commonTest` oraz zachować testy kodeków na JVM.
   Równocześnie uruchomić [macOS w Actions](https://docs.github.com/en/actions/reference/runners/github-hosted-runners)
   z ustalonym Xcode. Sprawdzić zgodność Kotlin, AGP, Gradle i Xcode na małym
   module. Wymagać kompilacji `iosArm64` i [testów na symulatorze ARM64](https://kotlinlang.org/docs/multiplatform/multiplatform-run-tests.html)
   oraz pełnej regresji Androida. Ten etap nie wymaga podpisu dystrybucyjnego.
3. **Silnik i reguły.** Przenosić kolejno metrum, akcenty, tap tempo, trening,
   odliczanie, ciszę, harmonogram i renderowanie PCM. Następnie wydzielać
   reguły presetów, sesji, grupowania, statystyk i walidacji danych. Obliczenia
   lokalnych dni i zmian czasu sprawdzać na obu platformach. Warunki dotyczące
   dokładności opisano poniżej.
4. **Pierwszy działający ekran na obu systemach.** Dodać aplikację Xcode
   dla iPhone’a i iPada oraz moduł Compose Multiplatform `:sharedUi`.
   Zacząć od metronomu i pełnego ekranu ze sztucznym wyjściem PCM, następnie
   podłączyć natywne audio. W CI budować aplikację bez podpisu i sprawdzać
   uruchomienie na obu typach symulatora. Wcześnie przygotować próbę sprzętową
   audio, zanim przeniesiemy wszystkie ekrany.
5. **Dane i pozostałe ekrany.** Przenosić pionowo po jednym obszarze
   wraz z zapisem i testem ponownego uruchomienia. Kolejność to presety,
   Dziennik, statystyki, ustawienia, motywy, import i kopie. Sprawdzić mały
   ekran, zmianę rozmiaru okna iPada, obrót, duży tekst, TalkBack i VoiceOver.
6. **Widgety.** Dodać natywne rozszerzenie WidgetKit. Sprawdzić sześć
   przypadków użycia z tabeli, także po zamknięciu i wznowieniu aplikacji.
   Odnotować różnice wynikające z wersji systemu i ograniczeń odświeżania.
7. **Kandydat 1.5.0.** Zestawić wyniki Androida, obu symulatorów i TestFlight
   dla konkretnego commitu. Każda różnica funkcjonalna wymaga opisu i decyzji
   przed wydaniem. Osobno zatwierdzić publikację Androida i wysłanie do App Store.

## Jak chronimy dokładność i dane

| Obszar | Granica i test regresji |
| --- | --- |
| Pozycje uderzeń | Obecny `BeatScheduler` używa `java.math.BigInteger`. Przed zmianą zachować wzorzec JVM w testach i wygenerować z 1.4.0 wspólne przypadki odniesienia. Porównywać dokładne numery ramek pulsu i podziałów przy 44,1 i 48 kHz, bazach 20–300, wszystkich procentach, zmianach tempa i metrum, także w symulacji 24 h. Każde przesunięcie o ramkę blokuje migrację. |
| PCM | Wstrzykiwać źródło losowości dla powtarzalnych prób. Oddzielić dekodowanie sampli przez `ByteBuffer`/Base64 oraz atomowe liczniki `PcmTrace` od renderera. Porównać przebieg klików, akcentów, ciszy i ramp przy różnych rozmiarach bufora. Zachować testy i analizę PCM 1.4.0. |
| Wyjście i tło | Android zachowuje `AndroidPcmSink` i `MetronomeService`. Na iOS przygotować bufory poza wątkiem czasu rzeczywistego, odbierać je przez AVAudioEngine. Skonfigurować [AVAudioSession i odtwarzanie w tle](https://developer.apple.com/documentation/avfaudio/avaudiosession/category-swift.struct/playback). Jeden zegar ramek obsługuje sesję. Sprawdzić blokadę ekranu, przerwanie, zmianę wyjścia i bezpieczny Stop bez podwójnego zapisu. |
| Trwałość danych | Zachować Android Room 7, DataStore, identyfikatory, historię, kolejkę zapisów i odzyskiwanie po błędzie. Nie zmieniać magazynu podczas wydzielania reguł. Na iOS wdrożyć magazyn lokalny za tymi samymi interfejsami. Przetestować zamknięcie procesu, brak miejsca i przerwany import na izolowanych danych. |
| Pliki | Systemowe wybieranie plików i dekodowanie sampli pozostają natywne. Sprawdzić FIT i duplikaty, WAV/MP3/OGG, CSV, JSON motywu oraz kopie v1/v2/v3. Wykonać wymianę kopii v3 Android ↔ iOS. Własne motywy przenosić pojedynczo przez JSON, wybór dzień/noc testować osobno. |
| Widgety | Zachować Mini Metronom, Sterowanie metronomem, Statystyki ćwiczeń, Dodaj aktywność, Szablon aktywności i Skróty aktywności. Na Apple użyć SwiftUI, współdzielonej migawki w App Group i [App Intents](https://developer.apple.com/documentation/widgetkit/adding-interactivity-to-widgets-and-live-activities). Sterowanie kierować do jednej sesji aplikacji. Sprawdzić Start/Stop i procenty na urządzeniu. Uwzględnić [budżet odświeżeń WidgetKit](https://developer.apple.com/documentation/widgetkit/keeping-a-widget-up-to-date). |

## Weryfikacja bez własnego sprzętu Apple

- **Android.** Zachować [pełne CI](CI.md) dla zmian w modułach współdzielonych,
  w tym testy PROD/DEV na API 26/35. Porównywać pokryte przypadki i pominięcia
  z 1.4.0 także po przeniesieniu testów do KMP. Przed wydaniem dodać przejście
  z oficjalnego APK 1.4.0 (`versionCode 27`) do podpisanego kandydata z wyższym
  kodem na świeżych emulatorach 26/35. Porównać dane i sześć konfiguracji
  widgetów bez odinstalowania, czyszczenia danych ani zmiany podpisu.
- **Apple CI.** PR-y kompilują kod i uruchamiają ciche testy bez sekretów.
  Archiwizować wyniki testów i zrzuty błędów. Pominięta kompilacja Apple
  lub brak uruchomionych testów wspólnych nie zaliczają etapu. Podpisywanie
  i wysyłka do App Store Connect należą do osobnej procedury.
- **TestFlight.** Ustalić modele i wersje systemów dostępnych testerom przed
  określeniem minimalnego iOS/iPadOS. Przygotować [Apple Developer Program](https://developer.apple.com/help/account/membership/programs-overview/),
  identyfikatory aplikacji i rozszerzenia, podpis oraz wpis w App Store Connect.
  Dla [testerów zewnętrznych](https://developer.apple.com/help/app-store-connect/test-a-beta-version/invite-external-testers/)
  uwzględnić ocenę pierwszego buildu przez Apple. Nie umieszczać danych
  testerów ani materiałów podpisu w repozytorium.
- **Odbiór fizyczny.** Zebrać osobne wyniki z iPhone’a i iPada z numerem
  buildu, modelem i wersją systemu. Po uzgodnieniu odsłuchu sprawdzić stabilność
  tempa, trening, pracę w tle, przerwania i zatrzymanie. Sprawdzić też widgety,
  pliki, zapis sesji i aktualizację między buildami. Brak urządzenia oznacza
  otwarty test. Wyniki symulatora i PCM offline nie mierzą fizycznej latencji.
