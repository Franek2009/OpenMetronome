# B1.4 — kwalifikacja pojemności backupu

Punktem wyjścia jest `17504ee132730466fc9191931a3c338be3f307cb`.
Kwalifikacja dotyczy pełnego formatu publicznego v3 i aktualnego
dziennika restore po integracji FIT. Porównanie ze starszymi pomiarami
uwzględnia zmienioną zawartość fixture i odczyt przez bieżący dekoder.
[B1.1](BACKUP-BASELINE-B1.1.md) · [B1.2](BACKUP-STREAMING-B1.2.md) · [B1.3](BACKUP-RESTORE-B1.3.md)

## Metoda

- Debug PROD i ta sama instrumentacja dla obu API. Osobne, nowe AVD,
  po jednym aktywnym stanowisku pomiarowym. Dane zawierają wyłącznie
  syntetyczne odtworzenia i aktywności, w tym FIT1, pauzy, tombstones,
  grupowanie, zmiany daty i DST oraz 32 presety i 32 kanoniczne sample.
- Prosta kontrola 10 tys. sprawdza istniejący mechanizm produkcyjny.
  Oba profile 100 tys. sprawdzają publiczną odmowę, dokładne zachowanie
  danych i dodatkowy trwały zapis metronomu przed eksperymentem.
  Test usuwa wyłącznie własny rekord próbny z izolowanej bazy, żeby
  pełny round-trip nadal obejmował dokładnie 100 tys. odtworzeń.
- Obwiednia testowa rozlicza 256 MiB rozwiniętych i 257 MiB ZIP-a,
  150 tys. elementów historii, 30 tys. aktywności i 120 tys.
  przedziałów. Enkoder i walidator są produkcyjne. W tym pomiarze
  instrumentacja wywołuje je bezpośrednio, a rezerwacja produkcyjnego
  eksportu pochodzi z oddzielnej próby przy limitach publicznych.
  Dostawa zapisuje plik docelowy i porównuje jego SHA-256 z archiwum
  przygotowanym do wysłania. Restore przechodzi przez `AppData`.
- Kontrola integralności porównuje SHA-256 logicznej zawartości tabel
  w porządku kluczy, ustawienia, preferencje i hashe WAV. Obejmuje
  wszystkie przedziały i metadane FIT1, a po ponownym otwarciu także
  końcowy zapis odtworzenia. Stronicowanie weryfikatora zapobiega
  ponownemu odczytowi coraz dłuższych prefiksów dużych kursorów.
- Próbnik z opóźnieniem 500 ms zapisuje pierwszą, ostatnią i szczytową
  próbkę fazy. Zbiera też próbki na granicach faz i checkpointach
  restore. Sterta to `totalMemory - freeMemory`, a PSS pochodzi z
  `Debug.getPss()`. Szczyt dysku oznacza maksimum z sumy zajętych
  bloków obserwowanych w jednym przebiegu próbnika. Odczyt plików
  w ramach próbki jest sekwencyjny. Osobno są raportowane rozmiary
  logiczne, piki WAL, staging i liczba fizycznie zaalokowanych bloków
  rezerwy. Krótsze skoki mogą wypaść między próbkami.
- Awarie `ENOSPC` są wstrzykiwane w obiekty testowe. Oddzielny zestaw
  przerywa proces sondy przed zatwierdzeniem, po zatwierdzeniu oraz
  podczas recovery. Środowisko testowe nie wymaga zapełniania dysku.

### Powtórzenie pomiaru

Zbuduj i zainstaluj `assembleProdDebug` i `assembleProdDebugAndroidTest`
na nowym emulatorze. Dla kontroli produkcyjnej wykonaj skrypt
`scripts/measure-backup-baseline.sh 10000 simple` z
`BACKUP_QUALIFICATION=true`. Dla każdego profilu 100 tys. użyj
`BACKUP_QUALIFICATION=true BACKUP_BASELINE_EXPERIMENT=true` i podaj
`100000 simple` albo `100000 dense`. Ustaw `ANDROID_SERIAL` na jawnie
wybrany emulator, a `BACKUP_BASELINE_REPORT_DIR` osobno dla każdego API
i ponowienia. `BACKUP_EMPTY_RESTORE=true` dokłada restore do pustej bazy
z tego samego, już wyeksportowanego ZIP-a.
## Wyniki

Wszystkie cztery pełne próby po 100 tys. odtworzeń zakończyły się
porównaniem zgodnych zapisów, ustawień i sampli po restore i ponownym
otwarciu bazy. Hash logicznej historii i liczebności fixture są również
zgodne między API dla tego samego profilu. Wyniki opisują obrazy
emulatorów, konkretną historię syntetyczną i pojedynczy pełny przebieg
dla każdego profilu na każdym API.

### Środowisko i kontrola 10 tys.

Oba AVD działały bez KVM, z dwoma rdzeniami emulowanymi, 2 GiB RAM,
8 GiB partycji na dane i bez otwartych Statystyk. Obraz API 26 jest
x86, a API 35 x86_64. Limity sterty z procesu różnią się między obrazami,
więc porównanie zasobów dotyczy tych konfiguracji Androida.

| API | Sterta JVM (MiB) | Eksport produkcyjny (s) | Rezerwacja eksportu (s) | Restore (s) | Awarie i granice bajtów |
| --- | ---: | ---: | ---: | ---: | --- |
| 26 | 512 | 8.41 | 3.81 | 7.52 | 10/10 PASS |
| 35 | 192 | 11.06 | 6.94 | 9.43 | 10/10 PASS |

### Czas i rozmiar kopii dla 100 tys.

Eksperymentalna rezerwacja przy restore odpowiada całej fazie
wykonywanej przez `AppData`. Podział eksportu odnosi się do momentów
wejścia w kodowanie i walidację, a dostawa obejmuje porównanie SHA-256.

| API | Profil | Odmowa publiczna (s) | Kodowanie (s) | Walidacja (s) | Dostawa (s) | Restore / rezerwacja (s) | Rozwinięte (MiB) | ZIP (MiB) |
| --- | --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 26 | simple | 0.17 | 32.51 | 31.02 | 0.04 | 73.89 / 73.89 | 73.66 | 3.64 |
| 26 | dense | 0.25 | 37.18 | 71.96 | 0.05 | 140.48 / 140.48 | 169.64 | 4.71 |
| 35 | simple | 0.15 | 71.75 | 40.86 | 0.04 | 94.96 / 94.96 | 73.66 | 3.64 |
| 35 | dense | 0.36 | 62.16 | 64.67 | 0.04 | 144.06 / 144.06 | 169.64 | 4.71 |

### Pamięć i dysk dla 100 tys.

Wartości w MiB. Zapis `a → b (+d)` oznacza bazę, obserwowany szczyt
i przyrost w danej fazie. Dysk to fizyczna alokacja wszystkich plików
fixture, w tym przechowywanego wyjściowego ZIP-a. Staging w restore
obejmuje też pozostawione do końca próby pliki eksportu.

| API | Profil | Sterta eksportu | PSS eksportu | Sterta restore | PSS restore | Szczyt WAL restore | Szczyt stagingu restore | Dysk restore |
| --- | --- | --- | --- | --- | --- | ---: | ---: | --- |
| 26 | simple | 2.99 → 5.65 (+2.67) | 64.64 → 66.81 (+2.17) | 3.95 → 6.28 (+2.34) | 65.09 → 68.46 (+3.37) | 100.94 | 37.02 | 122.40 → 939.54 (+817.14) |
| 26 | dense | 3.97 → 6.17 (+2.20) | 61.48 → 68.66 (+7.18) | 3.45 → 9.67 (+6.22) | 66.44 → 72.28 (+5.84) | 210.61 | 38.96 | 233.55 → 2032.85 (+1799.30) |
| 35 | simple | 5.60 → 7.34 (+1.74) | 106.61 → 115.95 (+9.34) | 7.06 → 7.88 (+0.82) | 109.15 → 117.74 (+8.60) | 100.94 | 36.94 | 122.57 → 940.11 (+817.54) |
| 35 | dense | 5.67 → 8.19 (+2.52) | 107.03 → 118.08 (+11.05) | 6.44 → 7.55 (+1.11) | 109.07 → 122.06 (+13.00) | 210.61 | 38.88 | 233.72 → 2033.42 (+1799.70) |

### Migawki i rezerwa dla 100 tys.

Rozmiary w MiB. Próg ochronny dotyczy wolnego miejsca w momencie
sprawdzenia przed READY, po przygotowaniu obu migawek. Wyliczono go
z wartości rezerwy i wzoru produkcyjnego. Rozmiar rzeczywiście
zaalokowanego pliku rezerwy ma osobną kolumnę.

| API | Profil | Migawka przed | Migawka po | Rezerwa logiczna | Rezerwa fizyczna | Próg wolnego miejsca przed READY | Odstęp próbek restore średni / maks. (ms) |
| --- | --- | ---: | ---: | ---: | ---: | ---: | ---: |
| 26 | simple | 81.94 | 82.08 | 552.33 | 552.33 | 1105.06 | 480 / 636 |
| 26 | dense | 190.96 | 191.21 | 1206.44 | 1206.45 | 2413.62 | 498 / 605 |
| 35 | simple | 81.94 | 82.08 | 552.33 | 552.34 | 1105.06 | 485 / 534 |
| 35 | dense | 190.96 | 191.21 | 1206.44 | 1206.45 | 2413.62 | 493 / 534 |

- API 26, simple. Obie migawki plus próg ochronny to około 1.24 GiB ponad pliki już istniejące przed przygotowaniem migawek.
- API 26, dense. Obie migawki plus próg ochronny to około 2.73 GiB ponad pliki już istniejące przed przygotowaniem migawek.
- API 35, simple. Obie migawki plus próg ochronny to około 1.24 GiB ponad pliki już istniejące przed przygotowaniem migawek.
- API 35, dense. Obie migawki plus próg ochronny to około 2.73 GiB ponad pliki już istniejące przed przygotowaniem migawek.

### Zabezpieczenia i ograniczenia

- Wszystkie cztery duże próby produkcyjne odmówiły przed otwarciem
  dokumentu docelowego, bo już dolne oszacowanie bajtów historii
  przekraczało 16 MiB. Porównanie logicznej zawartości wykazało zgodność
  i zaraz po każdej odmowie zapisało się kolejne odtworzenie.
- Produkcyjny licznik obu limitów bajtów przyjął wersje o bajt mniejsze
  i dokładną granicę 16 MiB oraz 17 MiB, a następną próbę zapisu odrzucił.
  Rozdzielone ograniczenia liczby rekordów odrzuciły niezależnie
  100 001 odtworzeń, 102 083 dniówki, 20 000 aktywności oraz
  80 000 przedziałów. Oba profile zawierały też 10 000 rekordów FIT1,
  2 000 usuniętych aktywności i 100 usuniętych korekt.
- Próby przed READY i po READY oraz odzyskiwanie po wielokrotnym
  przerwaniu przeszły na obu API na oddzielnych danych kontrolnych.
  Zestaw obejmuje błąd alokacji rezerwy, `ENOSPC` stosowania i rollbacku,
  niepewną finalizację transakcji, odtworzenie dziennika po COMMITTED,
  rzeczywiste przerwanie procesu sondy i przerwanie samego recovery.
  Potwierdzono ponadto restore małej poprawnej kopii nad historią
  przekraczającą limit publiczny z możliwością dokładnego rollbacku.
- Na API 35 prosty profil 100 tys. odtworzono także do pustej bazy
  z tego samego ZIP-a w 72,84 s. Zgodził się hash rekordów i WAV-ów.
  Kontrolny test rzeczywistego DocumentsUI zaliczył dostawę i restore przez
  SAF na małym archiwum. Cztery duże round-trip dostarczają do pliku
  w prywatnym katalogu. Produkcyjny selektor używa dotychczasowych limitów.
- Porównanie wydajności dotyczy obrazów bez otwartych Statystyk. Ich osobne
  zadanie pozostaje otwarte. Nie kwalifikowano urządzeń fizycznych,
  innych dostawców SAF ani dowolnego archiwum na granicy eksperymentalnej
  obwiedni 256/257 MiB. W badanym zakresie nie wykryto utraty danych,
  OOM, ANR ani regresji restore.

### Wahanie czasu kodowania na API 35

W pierwszej macierzy API 35 proste kodowanie trwało 71,75 s,
a gęste 62,16 s. Zaplanowano ponowienie samych eksportów bez restore.
Ponowne uruchomienie tego AVD dotarło do `boot_progress_system_run`,
ale nie osiągnęło `sys.boot_completed` w czasie próby. Świeży AVD
o tych samych parametrach zakończył oczekiwanie na ADB po 150 s.
Żadna z tych prób nie uruchomiła instrumentacji. Powtórka jest
**BLOCKED przez start emulatora**, a przyczyna różnicy czasu pozostaje
nieustalona. Surowe czasy pozostają zapisane jako pojedyncze obserwacje.
Pierwsza zaliczona macierz, porównanie zawartości i pomiary dysku
nie zależą od tej powtórki.

## Rekomendacja przed 1.3

1. **Pozostawić publiczne 16/17 MiB.** Gęsty profil wykorzystał
   169,64 MiB rozwiniętych i 4,71 MiB ZIP-a. Obwiednia 256/257 MiB
   umożliwiła próbę, a wyniki potwierdzają konkretny profil. Strumieniowanie
   utrzymało stertę poniżej 10 MiB w zmierzonych fazach dużego eksportu
   i restore. Największym kosztem były dysk i długa rezerwacja przy restore.
   Zmierzona kompresja nie uzasadnia osobnego zwiększenia limitu ZIP-a.
2. **Pozostawić obecne limity kolekcji.** Dla kwalifikacji takiej historii
   przyszły budżet musi uwzględniać co najmniej 102 083 dniówki,
   20 000 aktywności i 80 000 przedziałów, przy co najmniej 100 000
   odtworzeń. Liczebności i bajty są oddzielnymi bramkami, więc zwiększenie
   tylko jednego limitu nie umożliwi pełnej kopii.
3. **Szacować miejsce na przywrócenie z danych bieżącej operacji.**
   Dla gęstego profilu około 1,99 GiB jednocześnie zajętych plików
   zawierało już bazę i kopie robocze. Aktualny warunek ochronny wymagał
   około 2,36 GiB wolnego miejsca w momencie kontroli po zapisaniu
   migawek. Do planowania tego konkretnego gęstego profilu przyjąć
   około 3 GiB wolnego przed rozpoczęciem. To zaokrąglona obwiednia tych
   pomiarów, a nie stała dla innych historii i systemów plików.
4. **Dalej oceniać pojemność na żądanie.** Agregaty SQL mogą wcześnie
   potwierdzić przekroczenie. Pozostałe przypadki wymagają dokładnego
   pomiaru strumienia, a budżet dysku jest osobnym wynikiem. Odmowa
   powinna wskazywać konkretny powód. Zwykły zapis metronomu ma pozostać
   niezależny od kontroli backupu.

Surowe JSON, logi testów i dane środowiskowe zachowano lokalnie
w `.tooling/backup-capacity-b1.4/`. Pliki `apks-SHA256SUMS` potwierdzają
identyczne APK PROD i instrumentacji w obu zmierzonych macierzach.
Końcowa lokalna kompilacja ponownie dała identyczny APK PROD. SHA-256
przebudowanego APK instrumentacji różni się od zmierzonego egzemplarza,
więc ten plik nie stanowi dowodu z przebiegów.
