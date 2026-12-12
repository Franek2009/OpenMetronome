# OpenMetronome 1.4 — kwalifikacja izolowanego S3

**PASS dla syntetycznych presetów w modelu lokalnym. NO-GO do transportu sieciowego i integracji produkcyjnej.** Projekt jest oparty na izolowanym S2 i pracuje na syntetycznych bazach SQLite poza aplikacją. Kod produkcyjny użyty do kwalifikacji jest zgodny z plikami modeli, presetu i kodeka na audytowanym main `07c7191cf94e8ae5ec472aec1a1813c4649a64a5`.

## Rzeczywiste modele i granica adaptera

- `build-codec.sh` kompiluje produkcyjny `ConfigCodec.kt` i rzeczywiste typy domenowe `MetronomeConfig`, `Tempo`, metrum, trening i brzmienia. Z `PracticeDatabase.kt` wyciąga dokładną deklarację `Preset`. Dwie puste adnotacje kompilacyjne zastępują zależność Room. Nie kompiluje DAO, Room ani `AppData`.
- Pola rekordu wymiany to UUID, nazwa i tekst zwrócony przez `ConfigCodec.encode`. Otoczka zawiera nazwę oraz tę konfigurację. Identyfikator i przyczynowość pochodzą z S2. Pola `createdAt/updatedAt` są lokalnymi metadanymi modelu i nie wybierają wygranej. Kodek w JVM odtwarza rzeczywiste zachowanie domyślnych wartości i walidacji.
- Nazwa jest przycinana i ma od 1 do 120 jednostek UTF-16 zgodnie z regułą zapisu w `AppData`. Adapter wymaga kanonicznego UUID i rozpoznawanych pól bez duplikatów. Poprawny lokalny starszy payload może zostać zakodowany od nowa przez prawdziwy kodek. Odbiorca wymaga kanonicznej postaci tego kodeka, aby nie pomijać nieznanych pól lub wersji. To dodatkowa reguła prototypu dla przenoszenia danych, bez zmian zachowania lokalnego kodeka aplikacji.
- Własny sampel oznacza niepusty `customSampleId`, zwalidowany przez produkcyjny `SoundConfig`. Sonda dopuszcza go lokalnie tylko z UUID znanego syntetycznego sampla. Wbudowane brzmienia `SAMPLE_*` bez własnego ID pozostają przenośne. Transmisja nie zawiera UUID własnego sampla, jego nazwy ani bajtów.
- Odbiór zapisuje wyłącznie izolowaną bibliotekę presetów. Adapter nie ma portu do ustawień, odtwarzania ani usług audio. Niezależny stan odtwarzania w scenariuszach pozostawał bez zmian. Nie jest to instrumentacja aplikacji Android.

### Zmiany zakresu i odzyskiwanie

Przejście na własny sampel tworzy lokalną wersję poza dziennikiem replikacji i wstrzymuje transfer rekordu przez oba kierunki do tej instancji. Odbiorca zachowuje ostatnią przenośną kopię. Powrót do zwykłego brzmienia atomowo zapisuje przenośną rewizję i usuwa blokadę sampla. Wymaga porównania zakresu. Ręczne wycofanie udostępnienia nadal obowiązuje. Jeżeli w przerwie peer zmienił kopię, zachowujemy oba konkurencyjne warianty. Jawne usunięcie rekordu ze znanym pochodzeniem zachowuje semantykę tombstone. Zmiana brzmienia sama go nie tworzy.

W utrwalonym stanie niepewnej historii presety są nadal dostępne lokalnie. Dodawanie i edycja trafiają do lokalnej kopii roboczej. Wysłanie jest zablokowane. Użytkownik może przejrzeć wybrany preset i świadomie importować go do zdrowej epoki pod nowym UUID. Potwierdzenie jest związane z dokładną treścią, epoką, UUID i odbiorcami. Starego UUID nie wolno w ten sposób nadpisać. Odzyskanie starej epoki i obsługa lokalnej bazy fizycznie nieczytelnej wymagają osobnego projektu. Utrata wszystkich dowodów musi być sygnalizowana przez rzeczywisty proces odzyskiwania. Adapter kwalifikuje zachowanie po takim sygnale.

Rewizja zależna od danych nieuprawnionego trzeciego autora nie wychodzi do trzeciej relacji. Reguła dotyczy także edycji rozwiązującej konflikt. Tombstones nie wygasają automatycznie.

## Porównanie porcjowane

Sonda tworzy niezmienny manifest pełnego porównania z epokami stron, zakresem, punktem odcięcia, liczbą wpisów, wielkością porcjowania i skrótem łańcucha stron. Odbiorca sam prowadzi prywatny staging, zapisuje numer ostatniej strony, jej skrót i licznik. Po ponownym otwarciu kontynuuje od tego miejsca. Duplikat musi być identyczny. Zmiana zakresu, luka albo zmieniona treść blokują apply. Odbiorca ponownie weryfikuje manifest i zawartość stagingu w jednej transakcji z zapisem presetów i kursora. Potwierdzenie końcowe zwraca ID manifestu i osiągnięty punkt odcięcia po COMMIT. Zapis samej strony potwierdza uzyskanie checkpointu, bez publikowania części biblioteki.

S3 kwalifikuje odbieranie i odtwarzanie stron na samodzielnym stanie odbiorcy. Syntetyczny inicjator wyznacza ofertę przez istniejący `MemoryLink` S2, który widzi oba obiekty w teście. To nie jest protokół dwóch niezależnych procesów. Przed integracją proponujemy:

1. Uzgadniać osobne kursory dla klucza `(epoka strony, grant, kierunek, zakres, pokolenie)`. Licznik źródłowy pozostaje lokalny. Odbiorca otrzymuje ciągły lokalizator widocznej porcji lub nieprzezroczysty token zakresu. Nie ujawniamy liczby prywatnych operacji pominiętych przez filtr.
2. Utrwalać `OUTBOUND_SNAPSHOT` u autora i `INBOUND_STAGE` po drugiej stronie. Manifest wiąże odbiorcę, obie epoki, grant i pokolenie filtra. `PAGE_ACK` aktualizuje tylko checkpoint transferu. Dopiero `COMMIT_ACK(snapshotId, cutoff, root)` pozwala przesunąć kursor formatu przyrostowego autora. Powtórzenie końcowego ACK wymaga zachowanego markera COMMITTED odbiorcy.
3. Odebrać porcje z ograniczonym budżetem bajtów, liczby rekordów, wolnego miejsca, okresu życia i liczby stagingów. Po zmianie zakresu lub grantu odbiorca odrzuca stare porcje i usuwa własny staging. Przy zbyt starym kursorze, braku kontekstu lub niepewnej epoce zatrzymuje transfer i używa porównania albo kwarantanny. Żadna strona nie czyta bazy drugiej. Autoryzację potwierdzają dowody z zaakceptowanego później transportu, a nie odwołanie do obiektu drugiej repliki.

Prototyp przechowuje pełny manifest w RAM po stronie generującej i robi jedną końcową transakcję apply. Maksymalny bezpieczny zakres na Androidzie nie został wyznaczony.

## Wyniki kwalifikacji

**24/24 S2 i 13/13 S3 PASS.** Regresje obejmują wymianę dwóch bibliotek, równobrzmiące nazwy i różne UUID, konflikt tej samej tożsamości, edycje równoległe, zmianę nazwy, usuwanie i jawne przywracanie. Potwierdzono ponowienie po utracie ACK, wycofanie i ponowne udostępnienie, lokalne używanie podczas blokady, kwarantannę pochodnych, pełny round-trip konfiguracji i przejście na własny sampel i z powrotem. Niepoprawny ostatni preset wycofuje transakcję także dla pierwszego poprawnego presetu. Po odtworzeniu procesu staging wznawia się od checkpointu i wymaga wszystkich stron. Sprawdzono duplikat, złą kolejność, uszkodzenie strony i zmianę zgody przed apply.

### Pomiar rosnących zbiorów

| Presety × rewizje | Strony | Zapis źródła ms | Manifest / staging / apply ms | Python peak RSS KiB | PSS JVM przed / staging / po KiB | SQLite obu urządzeń po checkpoint |
| --- | ---: | ---: | --- | ---: | --- | ---: |
| 10 × 2 | 1 | 50,3 | 2,8 / 1,3 / 16,4 | 23 796 | 54 390 / 57 707 / 57 839 | 245 760 B |
| 50 × 4 | 7 | 743,0 | 12,5 / 10,5 / 94,5 | 24 832 | 54 404 / 74 156 / 80 452 | 757 760 B |
| 100 × 8 | 25 | 8 306,5 | 58,8 / 45,1 / 324,0 | 29 464 | 54 432 / 93 651 / 114 151 | 2 519 040 B |

Pojedynczy przebieg na punkt, osobny proces Python i JVM. Liczby dotyczą syntetycznego S2/S3 z walidacją kodeka w osobnym JVM. RSS to szczyt procesu Python według `getrusage`, PSS JVM to próbki z `smaps_rollup`, bez wyznaczania szczytu JVM. WAL obu izolowanych baz po zapisaniu stron miał odpowiednio 828 184, 4 639 184 i 5 479 664 B. Objętość końcowa nie zawiera WAL i uwzględnia zwolnione wewnętrzne strony SQLite. Brak optymalizacji przed pomiarem. Pełne odczyty i haszowanie historii w S2 przy każdym zapisie oraz wielokrotna walidacja przez proces JVM są kosztami prototypu. Pomiary nie są prognozą Androida.

## Odtworzenie

Potrzebne są Python 3.10+ z SQLite, JDK 17+ i lokalny kompilator Kotlin JVM z zależnościami. Zmienne `S3_JAVA`, `S3_KOTLIN_CP`, `S3_STDLIB` i `S3_BUILD` wskazują odpowiednio plik `java`, classpath kompilatora, JAR stdlib i prywatny katalog artefaktów. W tej próbie użyto kotlinc 2.4.21 i JDK 21. Skrypty działają offline i nie pobierają zależności.

```bash
bash build-codec.sh
bash run-tests.sh
PYTHONPATH="../sync-s2/guard:../sync-s2" python3 -B measure.py 100 8
```

Test S2 potwierdza włączoną blokadę gniazd. Proces walidatora JVM komunikuje się tylko przez potoki. PR nie zawiera binariów, baz ani danych rzeczywistych.

**Rekomendacja.** Zamknąć kwalifikację modelu S3 po niezależnym przeglądzie. Następną izolowaną próbę ograniczyć do dwóch niezależnych maszyn stanów z trwałymi kursorami per zakres, bez czytania stanu drugiego peera. Najpierw ustalić trwałe pokwitowania przywracania, procedurę odblokowania epoki i budżet pełnego porównania. Zachować NO-GO dla sieci, aplikacji produkcyjnej, historii, FIT i własnych sampli.

Dalsza kwalifikacja niezależnych procesów jest w [raporcie S3b](S3B-REPORT.md).
