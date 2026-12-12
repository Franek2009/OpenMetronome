# Izolowana integracja replikacji presetów z OpenMetronome DEV

Następny przebieg, ze skróconą transakcją odbiorcy i oddzielnym pomiarem pokwitowania, opisuje [kwalifikacja optymalizacji FINISH](APPLY-OPTIMIZATION.md).

Ten etap porównuje zwykłą pracę OpenMetronome podczas transferu i przy wyłączonym transferze. Podstawą portu pozostaje [kwalifikacja Kotlin/Room](REPORT.md).

## Izolacja

Wariant `syncDevDebug` wymaga jawnego `-PexperimentalSync=true`. Identyfikator `org.openmetronome.dev.sync.debug` izoluje tę instalację od PROD, zwykłego DEV i DEV Debug. Ekran „OpenMetronome · próba replikacji” to drugi punkt wejścia w tym wariancie. Przyjmuje wyłącznie rozmiar syntetycznego zbioru. Obie repliki korzystają z odrębnych plików Room w cache i komunikują się przez wersjonowane, serializowane ramki w pamięci. Silnik i aktywne presety OpenMetronome nie są źródłem danych replikacji. Pojedynczy wykonawca na priorytecie tła nie wchodzi do kolejki AppData. Wszystkie warianty zachowują dotychczasowe uprawnienia, a wariant eksperymentalny nie ma odmiany release.

## Metoda

- Izolowane AVD API 26 i 35, bez AudioTrack, fizycznego I/O audio ani wibracji. Instrumentacja podmienia tylko wyjście PCM i audio focus. Rzeczywisty renderer, kontroler, foreground service, rezerwacja, SessionRecorder, trwała kolejka zapisów, Room, obserwacja statystyk oraz AppWidgetHost pozostają aktywne.
- Osobny plik Room AppData z 500 utrwalonymi sesjami w każdej próbie. Dwa cykle Start/Stop, checkpoint zaraz po rozpoczęciu oraz po upływie co najmniej pięciu sekund, dwa zapisy końcowe, dziewięć zwykłych zapisów presetów, wielokrotny odczyt podsumowania i osobny odczyt Analizy. Odbiór Start i Stop przez rzeczywisty AppWidgetHost sprawdzany bez wymuszania publikacji RemoteViews.
- Próba kontrolna używa tego samego APK, ustawień i obciążenia aplikacji, z wyłączonym transferem. Transfer ma 5 rewizji na każdy z 25, 100 albo 250 presetów. W próbie z transferem test synchronizuje rozpoczęcie apply z drugim odtworzeniem. Czas bramki pomiarowej nie jest wliczony do apply. Znaczniki monotoniczne pozwalają sprawdzić, które checkpointy i zapisy rzeczywiście trafiły w okno transakcji.
- Różnica Stop → ponowna gotowość mierzy zwolnienie rzeczywistej rezerwacji odtwarzania. Znaczniki SessionRecorder dają osobno czas końcowego zapisu i checkpointów. PSS i sterta są próbkowane co 250 ms, bez deklarowania dokładnego szczytu. Choreographer mierzy odstępy wywołań głównego wątku przy widocznej Activity. Wyjście pamięciowe mierzy odstępy dostarczenia bloków PCM przy docelowej kadencji 10 ms. Te metryki nie mierzą czasu prezentacji klatki przez SurfaceFlinger ani fizycznego jittera audio.
- Kryteria trwałości sprawdzają unikalne, zakończone rekordy, czasy i stan kolejki, wynik podsumowania, zwykłe presety i niezmienione ustawienia odtwarzania. Test ekranu diagnostycznego uruchamia transfer przez przycisk i sprawdza widoczne pokwitowanie.

## Powtórzenie prób

Z katalogu głównego, przy przygotowanym cache Gradle i Android SDK:

```bash
./gradlew --offline -PexperimentalSync=true \
  :app:assembleSyncDevDebug :app:assembleSyncDevDebugAndroidTest :app:assembleProdDebug
```

[Skrypt prób](qualify-dev.sh) wymaga prywatnej przestrzeni nazw z samym `lo`, ADB na porcie 5091 i emulatora o nazwie `OpenMetronomeSyncDevApi<API>Port<PORT>`. Tryby `matrix`, `ui`, `widgets` i pojedynczy rozmiar zapisują wyniki do wskazanego prywatnego katalogu.

## Macierz porównawcza

Każdy wiersz to jeden przebieg na danym emulatorze. W kolumnach operacji podano maksimum w próbie, z wyjątkiem pojedynczego odczytu Analizy. Czasy w ms. Przyrost pamięci to najwyższa próbka pomniejszona o próbkę bazową tego samego procesu, w MiB.

| API | Presety | Transfer | Start / Stop → gotowość | Checkpoint / zapis końcowy | Preset / Podsumowanie / Analiza | Widget | UI p95 / max | PCM p95 / max | Δ sterty / Δ PSS |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 26 | 25 | Nie | 642 / 140 | 109 / 100 | 139 / 486 / 19 | 841 | 17 / 100 | 10 / 17 | 7.7 / 15.2 |
| 26 | 25 | Tak | 652 / 165 | 117 / 146 | 170 / 1170 / 16 | 652 | 17 / 133 | 10 / 29 | 8.4 / 19.2 |
| 26 | 100 | Nie | 517 / 163 | 148 / 154 | 70 / 439 / 16 | 759 | 18 / 100 | 10 / 13 | 8.4 / 16.8 |
| 26 | 100 | Tak | 899 / 97 | 117 / 70 | 24 / 553 / 19 | 901 | 16 / 133 | 10 / 17 | 7.9 / 16.6 |
| 26 | 250 | Nie | 670 / 106 | 88 / 80 | 113 / 529 / 25 | 842 | 18 / 69 | 10 / 13 | 4.8 / 13.6 |
| 26 | 250 | Tak | 811 / 97 | 128 / 88 | 72 / 573 / 10 | 811 | 17 / 100 | 10 / 15 | 8.5 / 18.7 |
| 35 | 25 | Nie | 1229 / 108 | 118 / 99 | 67 / 825 / 20 | 1230 | 16 / 166 | 10 / 20 | 10.9 / 19.1 |
| 35 | 25 | Tak | 1403 / 144 | 203 / 122 | 143 / 464 / 16 | 1403 | 16 / 183 | 10 / 20 | 33.4 / 39.0 |
| 35 | 100 | Nie | 1463 / 139 | 126 / 106 | 297 / 371 / 11 | 1463 | 16 / 183 | 10 / 16 | 10.9 / 19.9 |
| 35 | 100 | Tak | 1537 / 96 | 143 / 54 | 279 / 293 / 13 | 1539 | 16 / 149 | 10 / 28 | 32.5 / 38.1 |
| 35 | 250 | Nie | 1342 / 206 | 113 / 179 | 271 / 401 / 15 | 1345 | 16 / 266 | 11 / 27 | 11.4 / 19.7 |
| 35 | 250 | Tak | 1680 / 100 | 190 / 74 | 119 / 526 / 25 | 1681 | 16 / 149 | 11 / 30 | 29.2 / 34.9 |

Fazy transferu w ms. Nakładanie liczy moment rozpoczęcia checkpointu, zapisu końcowego i zwykłego zapisu presetu wewnątrz okna apply. Ostatnia kolumna pokazuje maksymalne obserwowane odstępy w tym samym oknie.

| API | Presety | Strony | Przygotowanie / snapshot / staging / apply | Bazy i WAL odbiorcy po próbie [B] | Nakładanie checkpoint/końcowy/preset | Maks. odstęp UI / PCM podczas apply |
| --- | --- | --- | --- | --- | --- | --- |
| 26 | 25 | 8 | 5649 / 230 / 335 / 842 | 637432 | 0/0/1 | 17 / 11 |
| 26 | 100 | 32 | 8364 / 600 / 1081 / 2332 | 1220696 | 1/1/1 | 33 / 14 |
| 26 | 250 | 79 | 15738 / 1479 / 2483 / 5503 | 2222520 | 1/1/1 | 50 / 12 |
| 35 | 25 | 8 | 4027 / 409 / 459 / 1155 | 637432 | 0/0/1 | 16 / 14 |
| 35 | 100 | 32 | 10806 / 1345 / 1465 / 4018 | 1195976 | 1/1/0 | 49 / 13 |
| 35 | 250 | 79 | 22776 / 3465 / 3608 / 8988 | 2288440 | 1/1/1 | 49 / 13 |

- **12/12 PASS** w macierzy. Każda próba zakończyła dwa rzeczywiste zapisy sesji i dwa odczyty stanu Start/Stop przez AppWidgetHost. Zapis końcowy po Stop nie przekroczył 179 ms, a ponowna gotowość 206 ms. W czterech próbach 100/250 checkpoint i końcowy zapis rzeczywiście zaczęły się podczas apply. Przy 25 presetach na apply nałożył się zapis zwykłego presetu. Pierwszy Start korzystał z obciążenia przygotowaniem danych. Zwalnianie rezerwacji mierzy gotowość, bez wymuszania trzeciego Startu w oknie apply.
- Przy 100 i 250 presetach apply trwało od 2,33 do 8,99 s. Maksimum odstępu między blokami PCM w samym apply wyniosło 14 ms, a na głównym wątku 50 ms. Maksima z całej próby są wyższe. Nie zaobserwowano utraty lub duplikacji danych ani przerwania procesu w zaliczonych przebiegach.
- Z transferem wzrósł mierzony czas pierwszego Startu, np. z 1342 do 1680 ms przy 250 presetach na API 35. Na API 26 pojedynczy zimny odczyt Podsumowania osiągnął 1170 ms przy 25 presetach wobec 486 ms w sparowanej kontroli. Wyniki nie są monotoniczne i przy pojedynczej próbie nie rozstrzygają przyczyny. Na API 35 przyrost PSS przy transferze wynosił 34,9–39,0 MiB wobec 19,1–19,9 MiB w kontrolach. To dodatkowa presja na zasoby mimo poprawnych zapisów.
- Próbki i moc pomiarowa nie uprawniają do deklaracji o fizycznym audio, nieobecności każdego opóźnienia UI ani zachowaniu na urządzeniach z mniejszym RAM. Próby nie wykonywały pełnej analizy historii 100 tys. odtworzeń z projektu Statystyk. Dane testowe liczyły 500 sesji.

## Regresja i artefakty

| Próba | API 26 | API 35 |
| --- | --- | --- |
| Komplet macierzy z dwoma cyklami Start/Stop per próba | 6/6 PASS | 6/6 PASS |
| Przycisk transferu i widoczny wynik w ekranie diagnostycznym | 1/1 PASS | 1/1 PASS |
| Istniejące testy systemowego hosta Widgetów 2.0 | 2/2 PASS | 2/2 PASS |
| Niezmienione testy silnika Room, konfliktów, tombstones, kompaktacji i wektorów | 15/15 PASS | 15/15 PASS |

Rzeczywiste próby ENOSPC i zabicia procesu pozostają pokryte w [kwalifikacji #70](REPORT.md). Ich implementacja i regresje pozostały na gałęzi w całości. Ten przebieg nie powtarzał fault injection. W kompilacji porównawczej kontrola manifestów potwierdziła brak uprawnienia INTERNET w obu wariantach, a sprawdzenie plików DEX potwierdziło brak silnika replikacji i aktywności eksperymentalnej w PROD.

Źródła APK testowego odpowiadają commitowi `5350d1b`. APK skompilowano przed jego zapisaniem w Git, dlatego pole `SOURCE_REVISION` wskazuje jeszcze bazę #70. Dokładne pliki z przebiegu identyfikują SHA-256.

- APK eksperymentalny `5496de9c97c713cff22857c7a1e7c0a17e106b13fbd3fe206fe88b08a82e8d7d`
- Instrumentacja `5e4410a983e43288583eb249a7b0b80b8afcd6e879b7a892f4a192d3368e9cf6`

## Transakcja i kolejne limity

Ścieżka `FINISH` z portu Room pozostaje pojedynczą transakcją. Na żywo przetwarza kolejne trwałe strony, sprawdza ich łańcuch i kotwicę, dekoduje zdarzenia, weryfikuje przyczynowość oraz scala rewizje. Część kosztu wynika z powtarzanych odczytów historii w `merge` dla każdej rewizji, po których następuje jeszcze kontrola frontu dotkniętych rekordów. Kolumna apply obejmuje transakcję odbiorcy wraz z przekazaniem i trwałym przyjęciem COMMIT_ACK przez nadawcę. Nie rozdziela czasu samych operacji SQLite od kosztu walidacji i pokwitowania. Dwie bazy replik nie korzystają z połączeń ani priorytetyzacji zapisu AppData. Nadal mogą konkurować o CPU, pamięć i dysk procesu.

Pierwsza optymalizacja do kwalifikacji powinna przenieść powtarzalną walidację bajtów na etap immutable staging i zastąpić odczyty per rewizja porcjowanym odczytem per rekord. Bezpośrednio przed zatwierdzeniem trzeba ponownie sprawdzić tożsamość zalogowanego zakresu, grant i pokolenia, aktualny kursor oraz wersje dotkniętych rekordów. Potencjalny konflikt wymaga ponownego porównania. Zachowuje to pojedynczy atomowy COMMIT.

Jeżeli ten wariant nie wystarczy, wydłużone porównanie może zapisywać zamknięte porcje do niewidocznego pokolenia, którego odczyty presetów jeszcze nie widzą. Jedna krótka transakcja przełącza aktywne pokolenie i zapisuje właściwy kursor oraz pokwitowanie COMMITTED po ponownej walidacji. Dopiero po jej sukcesie wolno zwrócić COMMIT_ACK. Przy awarii lub cofnięciu grantu nieopublikowane pokolenie pozostaje niewidoczne i podlega wznowieniu lub sprzątaniu. Przed zastosowaniem potrzebne są regresje częściowej widoczności, konfliktu z lokalną edycją, przerwania procesu i ENOSPC na obu granicach. W bieżącym PR bramki atomowości i kod silnika z #70 pozostają zachowane.

## Rekomendacja

**GO do dalszych zamkniętych prób DEV na syntetycznych presetach. NO-GO do włączenia synchronizacji dla użytkowników.** Osobne pliki Room i wykonawca tła zachowują rozdział kolejki sesji w sprawdzonych scenariuszach. Ostateczne limity produkcyjne wymagają pomiaru skróconego apply oraz potwierdzenia pozostałych kryteriów S1b.

Do następnej kwalifikacji proponuję jedną aktywną operację, maksymalnie 16 rewizji i 32 KiB na ramkę, staging do 2 MiB i wstępny próg 8 MiB wolnego miejsca ponad dwukrotność aktualnego stagingu. Ścieżka błędu ENOSPC nadal jest wymagana. Punktem startowym dla porcji zatwierdzania jest profil do 25 zwykłych presetów po pięć rewizji, po ponownym pomiarze z celem około 1 s na apply i z bramką niezagłodzonego zapisu odtworzenia. Profile 100 i 250 pozostają próbami obciążeniowymi. Liczba presetów w porcji nie ogranicza biblioteki ani długości historii pojedynczego presetu. Przekroczenie budżetu jednej porcji wymaga wznowienia pracy z ukrytego stagingu, z dotychczasową atomowością publikacji. Automatyczna retencja tombstones pozostaje poza zakresem.
