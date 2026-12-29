# OpenMetronome 1.5 — plan migracji

Celem 1.5.0 jest utrzymanie jednej implementacji zachowania metronomu na
Androidzie, iPhonie i iPadzie. Punktem odniesienia jest [wydane 1.4.0](releases/1.4.0.md).
Aplikacja Androida `:app` korzysta z reguł ćwiczeń w module KMP `:shared`.
Aplikacja Apple jest eksperymentalnym podglądem metronomu. Zakres kończy się na funkcjach 1.4.0, bez stroika,
synchronizacji i zmian formatu kopii.

## Kolejność prac i kryteria odbioru

Każdy etap dzielimy na małe PR-y. Po każdym przeniesieniu Android korzysta
z przeniesionego kodu. Nie utrzymujemy dwóch produkcyjnych silników.

1. **Domknięcie 1.4 — zakończone.** [PR #79](https://github.com/Franek2009/OpenMetronome/pull/79)
   zaktualizował README i CHANGELOG. Kontrola dokumentacji przeszła na main.
2. **Modele tempa — wdrożone w [PR #80](https://github.com/Franek2009/OpenMetronome/pull/80).**
   Moduł KMP `:shared` zawiera `Tempo`, `TempoPercent` i `TempoChange`.
   Zachowano nazwy pakietów, walidację, sposób wyświetlania i testy kodeków JVM.
   W [pierwszym pełnym przebiegu](https://github.com/Franek2009/OpenMetronome/actions/runs/52095529379)
   przeszły cztery wspólne testy na JVM i symulatorze iOS ARM64, kompilacja
   biblioteki `iosArm64` oraz regresja Androida. Odbiór aplikacji na urządzeniach
   Apple pozostaje otwarty.
3. **Silnik i reguły — w toku.** Wspólny moduł obejmuje konfigurację metronomu,
   metrum, akcenty, podziały, Tap Tempo, rampy, wyciszenia i plan odliczania.
   Wspólny harmonogram wyznacza ramki uderzeń, a renderer wytwarza bufory PCM.
   Odczyt WAV i przygotowywanie klików są wspólne. Wyjście audio i rejestrator diagnostyczny pozostają zależne od platformy.
   Moduł `:shared` obejmuje także format konfiguracji, reguły nazw presetów,
   grupowanie odtworzeń i korekty, analizę sesji, wykresy, serie i cele.
   Podział przedziałów na dni uwzględnia granice strefy czasowej podane przez
   platformę. Android korzysta z `java.time`, a iOS z Foundation. Wspólny
   model aktywności waliduje wpisy ręczne i przedziały z plików FIT.
4. **Wspólny ekran — w weryfikacji.** Android i podgląd Apple korzystają
   z Compose Multiplatform w `:sharedUi`. Obejmują regulację tempa, Tap Tempo,
   metrum, podziały, akcenty, trening, pełny ekran i blokadę dotyku.
   Android zachowuje dotychczasową usługę, brzmienia, ustawienia i zapis.
   Na symulatorze Start uruchamia cichą symulację PCM w pamięci. Wyjście z aktywnego
   okna zatrzymuje symulację. iOS wczytuje ostatnią zapisaną konfigurację
   metronomu przed udostępnieniem edycji. Błąd odczytu wstrzymuje zapis.
   Po błędzie zapisu użytkownik może ponowić próbę.
   [Testy uruchomienia](CI.md) obejmują symulatory telefonu i tabletu.
   W wariancie dla urządzeń Start aktywuje sesję audio i uruchamia AVAudioEngine.
   Przerwanie lub zmiana urządzenia kończy odtwarzanie. Wznowienie wymaga Start.
   Odtwarzanie, praca w tle i obsługa przerwań wymagają weryfikacji sprzętowej.
5. **Dane i pozostałe ekrany.** Nawigacja i edytor presetów są wspólne.
   Android zachowuje Room. Na iOS presety trafiają do prywatnego pliku JSON
   w Application Support. Zapis wymaga poprawnego odczytu poprzedniej listy.
   Test w `iosTest` otwiera ponownie izolowany plik po zmianach. Do sprawdzenia
   pozostaje restart całej aplikacji.
   Dziennik na iOS obsługuje ręczne wpisy, szybki wybór 15/30/45/60 minut,
   historię, edycję i usuwanie. Przy zmianie czasu formularz odrzuca godziny
   nieistniejące i niejednoznaczne. Wariant na urządzenia Apple zapisuje
   sesję po rozpoczęciu ćwiczenia, co 5 s i przy zatrzymaniu lub przerwaniu.
   Liczy pozycję odtwarzacza po wstępie. Każda sesja ma własny plik i stały
   identyfikator. Po awarii procesu pozostaje ostatni udany zapis. Nieudane
   zapisy czekają w pamięci na ponowienie podczas działania aplikacji.
   Symulator w trybie podglądu nie dodaje sesji. Zakres „Metronom” stosuje
   w podsumowaniu domyślny próg 20 s oraz strefę czasową nagrania.
   „Cała aktywność” uwzględnia też krótsze sesje i liczy wspólny czas
   nakładających się wpisów tylko raz.
   W historii metronomu można wybrać próg grupowania, zakończyć sesję,
   łączyć i rozdzielać odtworzenia oraz resetować korekty po podglądzie.
   Korekty pozostają w oddzielnym pliku. Zmiana zapisanej historii po
   podglądzie wymaga ponownego potwierdzenia. Oba zakresy pokazują aktywne
   dni, serie i wykresy. Analiza metronomu odczytuje przebieg na żądanie.
   Dziennik umożliwia ustawienie progów, strefy i celu tygodniowego.
   Import Garmin FIT korzysta ze wspólnego czytnika, podglądu i reguł
   wykrywania duplikatów. Na iOS historię FIT przechowuje osobny plik.
   Sprawdzić na urządzeniu wybór wielu dokumentów, anulowanie, odczyt
   z zewnętrznego źródła, restart aplikacji oraz przerwania odtwarzania.
   Historia metronomu na iOS ma kalendarz z oznaczeniem aktywnych dni
   i filtrem stanu odtworzenia. Wybrany dzień odnosi się do strefy zapisu.
   Granica końcowa jest wyłączna. Podczas filtrowania widać pojedyncze
   odtworzenia. Wyczyszczenie filtrów przywraca pełny widok grup.
   Oba systemy używają wspólnego edytora palet. Na iOS ekran Motywy
   umożliwia wybór ręczny lub zgodny z systemem, edycję własnych palet,
   import, eksport i udostępnianie pojedynczego motywu JSON w wersji 1.
   Sprawdzić selektor, anulowanie, udostępnianie na iPadzie i faktyczne
   przełączanie dzień/noc.
   Oba systemy używają tego samego wyboru brzmienia, regulacji głośności
   i edytora [biblioteki sampli](CUSTOM-SAMPLES.md). Na iOS biblioteka
   przechowuje do 32 klików z własnymi identyfikatorami. Na urządzeniach
   sprawdzić import z Plików, anulowanie, MP3 i OGG, zmianę brzmienia podczas
   gry i ponowne otwarcie presetów po restarcie.
   Android i iOS korzystają ze wspólnego formatu CSV dla sesji metronomu.
   Na iOS eksport w zakładce Historia czeka na zapis sesji i przekazuje
   plik do systemowego selektora. Na urządzeniach sprawdzić zapis w Plikach,
   anulowanie i błąd dostawcy.
   Wspólny kod czyta i zapisuje metadane `openmetronome.dat` v1–v3, w tym
   historię konfiguracji, ustawienia, korekty grup i pochodzenie FIT.
   Testy porównują bajty z trzema wzorcami utworzonymi na Androidzie przed
   migracją. Wspólny moduł czyta ZIP z kompresją DEFLATE i bez kompresji,
   sprawdza CRC, długości, nazwy oraz zgodność sampli WAV z metadanymi.
   Zapis STORED może dać większy plik. Nadal obowiązują limity 16 MiB
   danych i 17 MiB archiwum. Testy wymiany obejmują syntetyczne archiwa
   v1–v3 i odczyt przez kod Androida.
   Na iOS ekran historii metronomu udostępnia eksport kopii v3 do Plików.
   Eksport zachowuje także usunięte wpisy i identyfikatory importu FIT.
   Przywracanie v1–v3 na iOS sprawdza jedną migawkę pliku i wymaga
   potwierdzenia. Po zapisie i odczycie kontrolnym nowego katalogu aplikacja
   atomowo zmienia wskaźnik i ponownie ładuje stan. Stare katalogi pozostają
   na dysku. Brak osi zmian oznacza nieznaną historię tempa. Sesje niezakończone
   są oznaczane jako przerwane. iOS odrzuca m.in. sesje bez kanonicznego UUID
   lub o zerowym czasie, wpisy ręczne o wielu przedziałach i dane FIT bez
   pochodzenia lub z brakującym powodem niepełnego zapisu.
   Import zachowuje daty dodania sampli i flagi ekranu Androida do kolejnego
   eksportu. Dla lokalnych sampli data wynosi 0. Automatyczna strefa statystyk
   jest eksportowana jako bieżąca strefa urządzenia.
   Pozostaje sprawdzić wymianę plików między aplikacjami, anulowanie wyboru
   oraz błędy zapisu u rzeczywistych dostawców plików.
   Sprawdzić mały ekran, zmianę rozmiaru okna iPada, obrót, duży tekst, TalkBack i VoiceOver.
6. **Widgety — wspólny model.** Android korzysta z `:shared` do wyliczania
   tempa wyświetlanego podczas oczekującej zmiany, obsługi procentów i kroków
   tempa, wyboru szablonu i skrótów oraz budowy wykresu i celu tygodniowego.
   Czas zapisany dzisiaj uwzględnia również krótkie sesje pomijane przez próg
   statystyk metronomu. Android zachowuje format ustawień `widget-config-v1`,
   RemoteViews i obsługę usługi.
   Pierwszy widget iOS „Dodaj aktywność” otwiera pusty formularz dziennika.
   Wpis wymaga potwierdzenia w aplikacji. Link nie zawiera prywatnych danych.
   Podczas pełnego ekranu lub przywracania kopii aplikacja ignoruje żądanie.
   Od iOS 17 „Szablon aktywności” i „Skróty aktywności” korzystają z konfiguracji
   WidgetKit. Dla każdej pozycji wybiera się rodzaj, instrument i czas.
   App Intent przekazuje dane do tego samego formularza w aplikacji.
   Od iOS 17 „Statystyki ćwiczeń” pokazują wybrany zakres, serię, tydzień,
   dni lub cel i wykres. Mini Metronom i Sterowanie pokazują ostatni stan.
   Start i Stop to oddzielne polecenia. Aplikacja otwiera się na pierwszym planie
   i używa istniejącego odtwarzacza. Kroki i procenty korzystają z `WidgetModel`.
   Rozszerzenie nie uruchamia własnego silnika audio.
   Wymiana stanu wymaga wspólnego App Group w podpisie aplikacji i rozszerzenia.
   Oba cele używają ustawienia `WIDGET_APP_GROUP`. Domyślny identyfikator
   `group.org.openmetronome.preview` jest roboczy. Przy podpisywaniu należy
   dopasować go do grupy obsługiwanej przez oba profile. Bez dostępu do grupy
   widgety informują o niedostępności danych. Po zmianie dnia lub granicy strefy
   widget statystyk czeka na nowe podsumowanie z aplikacji.
   Na urządzeniach sprawdzić sześć
   przypadków użycia z tabeli, także po zamknięciu i wznowieniu aplikacji.
   Odnotować różnice wynikające z wersji systemu i ograniczeń odświeżania.
7. **Kandydat 1.5.0.** Zestawić wyniki Androida i obu symulatorów dla
   konkretnego commitu. Opisać różnice funkcjonalne i zakres testów sprzętowych.
   Brak urządzeń Apple lub TestFlight nie blokuje stabilnego wydania Androida.
   Wersja iOS pozostaje eksperymentalna do czasu odbioru na urządzeniach.
   Publikację dla każdej platformy zatwierdzamy osobno.

## Jak chronimy dokładność i dane

| Obszar | Granica i test regresji |
| --- | --- |
| Pozycje uderzeń | `FrameTimeline` zachowuje ułamkową część ramki w arytmetyce całkowitej. `SchedulerParityTest` porównuje uderzenia i podziały ze wzorcem 1.4.0 opartym na `BigInteger` na JVM. Testy obejmują 44,1 i 48 kHz, bazy 20–300, wszystkie procenty oraz zmiany tempa i metrum. Wspólne testy sprawdzają też symulację 24 h. Każde przesunięcie o ramkę blokuje migrację. |
| PCM | `PcmRenderer` przyjmuje źródło losowości oraz opcjonalny `PcmTraceSink`. Porównujemy próbki i zdarzenia dla różnych rozmiarów bufora, akcentów, ciszy, odliczania i ramp. Zachowujemy testy historycznych brzmień na JVM i analizę PCM offline. |
| Wyjście i tło | Android zachowuje `AndroidPcmSink` i `MetronomeService`. Na iOS kolejka szeregowa wypełnia pięć buforów po 20 ms. Puls śledzi pozycję [AVAudioPlayerNode](https://developer.apple.com/documentation/avfaudio/avaudioplayernode). Projekt deklaruje tryb tła `audio` i używa [AVAudioSession z kategorią playback](https://developer.apple.com/documentation/avfaudio/avaudiosession/category-swift.struct/playback). Sprawdzić blokadę ekranu, przerwanie, zmianę wyjścia i bezpieczny Stop bez podwójnego zapisu. |
| Trwałość danych | Zachować Android Room 7, DataStore, identyfikatory, historię, kolejkę zapisów i odzyskiwanie po błędzie. Nie zmieniać magazynu podczas wydzielania reguł. Na iOS wdrożyć magazyn lokalny za tymi samymi interfejsami. Przetestować zamknięcie procesu, brak miejsca i przerwany import na izolowanych danych. |
| Pliki | Systemowe wybieranie plików i dekodowanie skompresowanego audio pozostają natywne. Sprawdzić FIT i duplikaty, WAV/MP3/OGG, CSV, JSON motywu oraz kopie v1/v2/v3. Wykonać wymianę kopii v3 Android ↔ iOS. Własne motywy przenosić pojedynczo przez JSON, wybór dzień/noc testować osobno. |
| Widgety | Zachować Mini Metronom, Sterowanie metronomem, Statystyki ćwiczeń, Dodaj aktywność, Szablon aktywności i Skróty aktywności. Na Apple użyć SwiftUI, współdzielonej migawki w App Group i [App Intents](https://developer.apple.com/documentation/widgetkit/adding-interactivity-to-widgets-and-live-activities). Sterowanie kierować do jednej sesji aplikacji. Sprawdzić Start/Stop i procenty na urządzeniu. Uwzględnić [budżet odświeżeń WidgetKit](https://developer.apple.com/documentation/widgetkit/keeping-a-widget-up-to-date). |

## Weryfikacja bez własnego sprzętu Apple

- **Android.** Zachować [pełne CI](CI.md) dla zmian w modułach współdzielonych,
  w tym testy PROD/DEV na API 26/35. Porównywać pokryte przypadki i pominięcia
  z 1.4.0 także po przeniesieniu testów do KMP. Przed utworzeniem draftu
  [bramka aktualizacji](CI.md) wymaga przejścia z oficjalnego APK 1.4.0
  (`versionCode 27`) do podpisanego 1.5.0 (`versionCode 28`) na świeżych
  emulatorach 26/35. Sprawdza dane, motywy i sześć widgetów bez odinstalowania,
  czyszczenia danych ani zmiany podpisu.
- **Apple CI.** PR-y kompilują kod i uruchamiają ciche testy bez sekretów.
  Archiwizować wyniki testów i zrzuty błędów. Pominięta kompilacja Apple
  lub brak uruchomionych testów wspólnych nie zaliczają etapu. Podpisywanie
  i wysyłka do App Store Connect należą do osobnej procedury.
- **iOS przy budżecie 0 zł.** [Ręczny workflow](CI.md) przygotowuje
  eksperymentalny pakiet `.ipa` do samodzielnego podpisania i sumę SHA-256
  jako artefakt Actions. Przed publikacją na GitHub Releases sprawdzić,
  czy zawiera kompilację na urządzenie, zweryfikować strukturę pakietu
  i dołączyć sumę SHA-256 oraz instrukcję podpisania i odnawiania profilu.
  AltStore Classic jest wariantem do sprawdzenia. Osobno podać, czy udało
  się zainstalować aplikację, uruchomić widgety i sprawdzić dostęp do danych
  w App Group. Bez urządzenia oznaczyć te próby jako niewykonane.
- **TestFlight i App Store (opcjonalnie).** Wrócić do tego etapu po uzyskaniu
  finansowania lub uzgodnieniu współpracy z wydawcą. Ustalić modele i wersje systemów dostępnych testerom przed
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
