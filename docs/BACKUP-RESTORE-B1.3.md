# B1.3 — dyskowe migawki restore i dziennik v2

Punkt wyjścia to `70411b8`. Eksport, limity publiczne oraz odczyt kopii
v1/v2/v3 korzystają z architektury B1.2. [Raport B1.2](BACKUP-STREAMING-B1.2.md)

Implementację B1.3 zakończono przy limitach publicznych 16/17 MiB.
Scalony [PR #51](https://github.com/Franek2009/OpenMetronome/pull/51)
przeszedł końcowy audyt. Zatwierdzony HEAD `7ecc20a` zaliczył pełne
CI 7/7 i 622/622 testów emulatorowych bez pominięć.
[Przebieg CI PR](https://github.com/Franek2009/OpenMetronome/actions/runs/46194272061)

## Migawki

- Po sprawdzeniu ZIP-a strumieniowy walidator zapisuje znormalizowane
  odtworzenia i dniówki oraz pozostałe rekordy do prywatnej migawki
  `after`. Dniówki dostarczone w kopii nadal podlegają walidacji.
  Walidator sprawdza też referencje i unikalność. Nie przekazuje częściowo
  zdekodowanej bazy do stosowania danych.
- Migawka `before` odczytuje dokładne kolumny ze spójnej transakcji Room.
  Zapytania widzą stan bazy wraz ze zmianami widocznymi przez WAL. Daty,
  flagi, historyczne dniówki, notatki, tombstones i nieprzezroczyste pola
  pozostają takie jak w bazie. Ustawienia zapisuje serializer DataStore,
  a blokada sampli obejmuje odczyt oryginalnych WAV-ów. Nie obowiązuje
  publiczny limit bajtów ani liczby rekordów dla `before`.
- Prywatny format w każdej roli zawiera `records.db`, `preferences.pb`
  i `samples/`. Tabele zawierają wyłącznie jawne projekcje Room 5. Wzorzec
  wyboru kolumn jest częścią formatu dziennika i musi być zachowany przy
  przyszłej migracji. Przygotowanie sprawdza strukturę i integralność bazy,
  ustawienia oraz komplet kanonicznych sampli.
- Rekordy przechodzą przez ograniczone okna kursora SQLite. Przenoszenie
  do żywej bazy utrzymuje w Kotlinie jeden rekord i kontroluje do 2 MiB
  tekstu UTF-8 na rekord. Publiczny dekoder materializuje co najwyżej
  przedziały jednej aktywności. Przygotowanie biblioteki audio mieści
  się w istniejącym limicie 32 WAV-ów.

## Protokół

1. `preparing-v2/` przejmuje źródło, buduje obie migawki i rozlicza wolne
   miejsce. Binarny manifest z wersją i UUID operacji wiąże role, nazwy,
   rozmiary i SHA-256 wszystkich plików. Obie bazy są zamknięte i nie
   potrzebują roboczego WAL-a ani SQLite rollback journal. Dane i ich
   katalogi przechodzą fsync.
2. `READY` zawiera UUID i SHA-256 manifestu. Marker powstaje przez zapis,
   fsync i atomową podmianę. Dopiero atomowe przeniesienie
   `preparing-v2/` do `active/` i fsync katalogu nadrzędnego dopuszczają
   zmiany żywych danych. Przerwaną, nieopublikowaną próbę można usunąć.
   Brak `READY` w opublikowanym dzienniku v2 jest błędem integralności.
3. Biblioteka sampli stosuje dane z migawki. Jedna transakcja Room
   podmienia wszystkie tabele, a DataStore stosuje odpowiadające
   ustawienia. Gdy wynik lokalnego COMMIT jest niepewny, dziennik
   pozostaje do odtworzenia. Po zapisaniu bazowego pliku SQLite, WAL,
   ustawień, sampli i ich katalogów aplikacja trwale publikuje
   `COMMITTED`, związany z tym samym UUID i hashem manifestu.
4. Recovery weryfikuje oba zbiory. `READY` bez `COMMITTED` wybiera
   `before`, a spójny `COMMITTED` wybiera `after`. Przed ponownym
   stosowaniem usuwa wyłącznie stały katalog roboczy, który można
   odtworzyć z migawki. Te same dane można bezpiecznie zastosować
   ponownie po kolejnej śmierci procesu. Po fsync żywych danych
   aplikacja atomowo wycofuje cały dziennik i sprząta wycofane pliki.
   Jeżeli finalizator transakcji zwraca inny wyjątek niż błąd zapisu
   lub dopisuje wyjątek sprzątania, wynik transakcji jest niepewny.
   Dziennik zostaje zachowany i recovery wybiera migawkę według markerów.
5. Nieprawidłowy manifest, marker, migawka albo błąd trwałego
   stosowania zachowują materiały. Stan `recoveryRequired`
   blokuje odtwarzanie i zapisy do kolejnej próby po restarcie.
   Dzienniki v1 nadal wybierają stary zapis `.ombak` zgodnie
   z ich dotychczasowymi markerami.

## Miejsce i ENOSPC

Przygotowanie zajmuje miejsce na skopiowany ZIP, indeks walidacji i
migawkę po, a następnie na obie migawki. Błąd w fazie przygotowania
sprząta własne pliki. Po zakończeniu tej fazy staging ZIP-a i indeks
są już zwolnione. Wstępny budżet wolnego miejsca pokrywa osobno
stosowanie i rollback. Każda składowa to trzy razy suma bieżącej
wielkości SQLite z WAL-em oraz docelowej migawki danej fazy, z
marginesem 4 MiB na małe pliki, katalogi i metadane. To konserwatywne
oszacowanie, które trzeba kalibrować pomiarami. Przy planowaniu
pojemności należy doliczyć pliki, które już istnieją w momencie
sprawdzenia dostępnego miejsca.

Rollback otrzymuje oddzielną rezerwę przez `posix_fallocate`. Kontrola
uwzględnia rzeczywistą liczbę zaalokowanych bloków. Jeżeli system plików
odrzuci alokację, restore kończy się przed `READY`. Rezerwa jest
zwalniana przed rollbackiem lub ponowną próbą recovery. Po jej usunięciu
dziennik nadal zawiera obie migawki. Inny proces może zająć odzyskane
miejsce, więc nieudana próba pozostawia dziennik i blokadę mutacji.
Kolejny restart korzysta ponownie z tych samych migawek.

## Pomiary

[Benchmark B1.1](BACKUP-BASELINE-B1.1.md) pozostaje w historii wraz z
raportem. Aktualny harness porównuje SHA-256 wszystkich kolumn rekordów
w ustalonej kolejności, ustawienia i bajty sampli. Po odmowie publicznego
eksportu test uruchamia małe poprawne restore i odtwarza fixture przed
kolejnym pomiarem. Tryb `BACKUP_BASELINE_EXPERIMENT=true` dodatkowo
wykonuje pełny round-trip w jawnej testowej obwiedni B1.2.

### Osobne zadanie wydajnościowe Statystyk

Po zmianie środowiska emulatorowego próby z otwartymi Statystykami
kończyły się w oczekiwaniu na gotowy ekran. Odtworzenie i profilowanie
tej ścieżki należy do osobnego zadania. Pomiar gęstego round-trip
prowadzimy bez otwartych Statystyk.

### B1.4 — kwalifikacja limitów i kontrola pojemności

Produkcja używa 16 MiB danych rozwiniętych i 17 MiB ZIP-a. Testowa
obwiednia 256/257 MiB, 150 tys. wierszy na kolekcję, 30 tys. aktywności
i 120 tys. przedziałów jest kandydatem do dalszej kwalifikacji. Gęsty profil
100 tys. ma 102 083 dniówki, 20 tys. aktywności i 80 tys. przedziałów,
więc wymaga podniesienia również limitów rekordów.

Sprawdzenie pojemności powinno osobno oceniać limity formatu przez
agregaty SQL na żądanie i licznik enkodera, a miejsce potrzebne do restore
przez rozmiar bazy, WAL, staging, obie migawki i alokację rezerwy.
Decyzja o podniesieniu limitów zależy od pomiaru pełnego gęstego round-trip
i oceny budżetu dysku na obu API.
W B1.4 trzeba potwierdzić ten round-trip bez otwartych Statystyk,
zmierzyć czas, stertę, PSS, miejsce na obie migawki, szczyt WAL-a
i fizyczną alokację rezerwy oraz zweryfikować kontrolę pojemności
przy odmowie i blisko granicy. Pomiary czekają na stabilne środowisko.

### Ograniczenia pomiaru gęstego profilu 100 tys.

Na API 26 ukończono przywrócenie małej kopii przy gęstej historii 100 tys.
Migawka przed miała 197 941 043 B, migawka po 45 596 B, rozmiar rezerwy
wyniósł 1 243 616 665 B. Alokator sprawdził pokrycie tej rezerwy blokami.
Szczyt WAL wyniósł 214 165 872 B, a dziennika 1 441 731 116 B.
Suma osobnych szczytów bazy, WAL-a, dziennika i stagingu to około
1,74 GiB. To oszacowanie dla tych składników, metryki nie pochodzą
z tej samej chwili i dotyczą małej kopii wejściowej.

Pełny eksperymentalny round-trip gęstego profilu pozostaje otwarty.
Ponowienie API 26 na emulatorze programowym zakończono w fazie przygotowania,
a na API 35 system przerwał uruchamianie instrumentacji. Surowe raporty
i logi znajdują się w `app/build/reports/backup-baseline/b1.3/`.
Tryb `BACKUP_BASELINE_EXPERIMENT_ONLY=true` razem z
`BACKUP_BASELINE_EXPERIMENT=true` uruchamia wyłącznie eksperymentalny
round-trip. Raport zapisuje bloki rezerwy oraz szczyt łącznego rozmiaru
plików fixture w jednej próbce.
