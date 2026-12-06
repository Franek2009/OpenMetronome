# Statystyki Metronomu — kwalifikacja poprawki P1 przed RC 1.3

## Diagnoza

Punkt odniesienia to `df50381914c615fe04f634eb484fe418a7377fa7`, z
instrumentacją bazową na osobnej gałęzi w `476adfd82e96ed79d794bcf4272114195960607b`.
Po otwarciu Statystyk `StatisticsScreen` obserwował pełną listę sesji i
uruchamiał `AppData.calculateAnalytics` nawet w Podsumowaniu. Pętla
`PracticeAnalyticsCalculator.calculate` pytała `timelineForStatistics` dla
każdej sesji, która spełniła próg. Po dopisaniu sesji w profilu 100 tys.
zarejestrowano 100 001 takich zapytań.

Przy odświeżeniu poprzednia lista sesji należała do stanu Compose i była
referencjonowana przez wynik oraz aktywne obliczenia. Room tworzył nową listę
z tekstem konfiguracji, podczas gdy obserwator grupowania i zakres muzyczny
utrzymywały niezależne projekcje. Na API 35 sterta wzrosła z około 133 MiB do
191,8 MiB przy limicie 192 MiB. ART zarejestrował `OutOfMemoryError` dla
alokacji 392 B. Dzisiejsza karta już pokazywała 4 min, natomiast podsumowanie
zgłosiło błąd. Log ART potwierdza wyczerpanie sterty. Sam komunikat nie
identyfikuje dokładnej klasy alokowanego obiektu.

## Zmiana

- Podsumowanie i widget metronomu czytają `startedAt`, `durationMs` oraz strefę.
  Dotychczasowy podział sesji na dni i progi działają na tych samych wartościach.
  Wynik przechowuje agregaty dni i liczbę sesji.
- Analiza Metronomu uruchamia się po wejściu w jej zakładkę. Czyta sumę
  kwalifikującego się czasu oraz same dostępne timeline w jednej spójnej
  transakcji. Okna kursora ograniczają dane w pamięci. Przebieg starszy,
  niekompletny lub błędny wciąż należy do czasu bez pełnego przebiegu.
- Aktywna zakładka obserwuje własną projekcję. Aktualizacja tabeli anuluje
  starsze obliczenie. Opuszczenie zakładki kończy jej obserwację. Historia
  pobiera konfigurację i timeline pojedynczego odtworzenia na żądanie.
  Grupowanie reaguje na unieważnienie tabel, bez dodatkowego odczytu pełnych
  konfiguracji. Eksport CSV zachowuje szczegóły wszystkich odtworzeń.

## Kwalifikacja na API 26 i 35

Kod pomiarowy i poprawka są w `423da79`. Oba AVD używały tego samego zestawu
APK PROD Debug i instrumentacji, KVM, 2 rdzeni i 2048 MiB RAM. Profil jest
taki sam jak bazowy i obejmuje 10, 50 i 100 tys. odtworzeń z timeline dla
co czwartego, nakładającą się aktywność muzyczną i usunięty wpis. Test używa
oddzielnej bazy i syntetycznych zapisów, porównuje dokładne czasy i rozkład
tempa oraz sprawdza widoczne odświeżenie i nawigację. Przed zmianą mierzono
analitykę razem z Podsumowaniem. Osobne pomiary otwarcia Analizy są dostępne
po zmianie. Sterta JVM i PSS procesu są zaobserwowanymi pikami próbkowanymi
nominalnie co 500 ms. Tabela pamięci porównuje te same trzy fazy Podsumowania.

### Podsumowanie Metronomu

| API | Odtworzenia | Pierwsze otwarcie [s] | Ponowne otwarcie [s] | Odświeżenie [s] |
| --- | ---: | --- | --- | --- |
| 26 | 10000 | 8,04 → 0,96 | 5,38 → 0,61 | 4,94 → 0,31 |
| 26 | 50000 | 28,09 → 2,17 | 23,63 → 1,63 | 25,70 → 0,80 |
| 26 | 100000 | 66,29 → 3,93 | 54,30 → 3,27 | 61,08 → 1,49 |
| 35 | 10000 | 6,23 → 1,36 | 4,20 → 0,67 | 3,91 → 0,28 |
| 35 | 50000 | 24,28 → 1,79 | 18,95 → 1,28 | 19,66 → 0,96 |
| 35 | 100000 | 49,36 → 3,25 | 40,62 → 2,13 | FAIL (>120 s) → 1,65 |

### Analiza, zapytania i użycie pamięci

| API | Odtworzenia | Analiza po zmianie, pierwsza / odświeżenie / powrót [s] | Zapytania timeline przed | Zapytania po, Podsumowanie / Analiza | Szczyt sterty przed → po [MiB] | Szczyt PSS przed → po [MiB] |
| --- | ---: | --- | ---: | --- | --- | --- |
| 26 | 10000 | 2,22 / 1,68 / 1,45 | 10001 | 2 / 2 | 34,8 → 11,9 | 117,3 → 79,5 |
| 26 | 50000 | 8,21 / 8,12 / 7,71 | 50001 | 7 / 2 | 121,1 → 11,7 | 252,0 → 87,5 |
| 26 | 100000 | 19,89 / 20,39 / 20,33 | 100001 | 13 / 2 | 228,3 → 18,0 | 404,3 → 85,4 |
| 35 | 10000 | 1,71 / 1,44 / 1,44 | 10001 | 2 / 2 | 39,8 → 43,5 | 171,9 → 174,6 |
| 35 | 50000 | 7,11 / 6,11 / 6,74 | 50001 | 7 / 2 | 116,9 → 12,0 | 364,2 → 133,9 |
| 35 | 100000 | 14,11 / 13,39 / 12,92 | 100001 | 13 / 2 | 191,8 → 15,3 | 428,2 → 154,4 |

### Niezależne czasy odczytu i kalkulatorów

| API | Odtworzenia | Przed, pełna historia / analityka [s] | Po, odczyt i Podsumowanie / odczyt i Analiza [s] | Opuszczenie Analizy podczas odświeżania [s] |
| --- | ---: | --- | --- | ---: |
| 26 | 10000 | 0,20 / 3,54 | 0,14 / 1,29 | 0,23 |
| 26 | 50000 | 2,34 / 18,15 | 0,98 / 6,49 | 0,95 |
| 26 | 100000 | 9,25 / 35,09 | 2,47 / 17,39 | 1,68 |
| 35 | 10000 | 0,54 / 3,34 | 0,33 / 1,46 | 0,29 |
| 35 | 50000 | 2,49 / 15,88 | 0,82 / 6,27 | 1,15 |
| 35 | 100000 | 11,80 / 29,67 | 1,98 / 11,98 | 1,73 |

Licznik obejmuje wywołania SQL przez Room, w tym dwie kwerendy Analizy i
porcje po maksymalnie 8192 wiersze podczas Podsumowania. Okna kursora mogą
uzupełniać dane wewnątrz pojedynczego wywołania. W Podsumowaniu nie odczytuje
się timeline ani konfiguracji. Na API 26 niezależny odczyt 100 tys. skrócił
się z 3,52 s dla jednej dużej projekcji do 2,47 s po przejściu na porcje.

**6/6 scenariuszy** dało identyczne wartości i poprawny stan UI. Na API 35
sterta przy dawnym scenariuszu awarii spadła z 191,8 do 15,3 MiB, a
odświeżenie pokazało aktualną wartość po 1,65 s. W logach aplikacji i
zdarzeniach procesów obu przebiegów nie wykryto OOM, ANR ani awarii aplikacji.
Lokalne testy JVM PROD przeszły 260/260. Celowana instrumentacja przeszła
19/19 na API 26 i 23/23 na API 35. Dodatkowe przypadki API 35 objęły
obrót Statystyk, zapamiętywanie zakresu, widgety i reset grupowania.

Orientacyjne cele 1/2/3 s dla pierwszego otwarcia spełniono przy 10 tys.
na API 26 oraz 50 tys. na API 35. Pozostałe wejścia były wolniejsze o
0,17–0,93 s. Oba API obsłużyły odświeżenie nawet przy 100 tys. w mniej niż
2 s. W pomiarze Analizy koszt przetwarzania istniejących timeline nadal
rośnie z historią. Spójny odczyt trwa w transakcji Room, więc może opóźniać
inne transakcje, dopóki użytkownik nie opuści zakładki lub odczyt się nie
zakończy. Przejście do Podsumowania po zmianie danych w Analizie pokazywało
wynik w czasie 0,23–1,73 s. Próbki FrameMetrics rozdzielają pomiar i układ
od rysowania w surowym JSON. Niewielka liczba klatek podczas oczekiwania na
dane ogranicza wnioski o rozkładzie czasu renderowania.

Wyniki uzasadniają dalszy odbiór poprawki P1 po pełnym CI. Limity kopii
zapasowych i format danych pozostają bez zmian. P2 eksportu i odbiór
wibracji mają osobne zadania.
