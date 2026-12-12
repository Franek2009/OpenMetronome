# OpenMetronome — izolowany port replikacji presetów do Kotlin/Room

**GO do pierwszej izolowanej integracji DEV na syntetycznej bibliotece, z transportem wyłącznie w pamięci. NO-GO do sieci, danych użytkownika i integracji produkcyjnej.** Moduł ma samodzielny build Gradle, osobny identyfikator aplikacji i manifest bez uprawnienia do sieci. Nie jest włączony do ustawień Gradle ani zależności aplikacji OpenMetronome. Trwałe dane testowe trafiają wyłącznie do cache izolowanej sondy na prywatnych AVD.

## Zależności i kod domenowy

AGP 9.3.3, Kotlin 2.4.21, KSP 2.3.12, Room 2.8.5, JDK 21, API 37 do kompilacji, minSdk 26. Wersje są zgodne z konfiguracją repozytorium i wykorzystano lokalny cache bez pobierania zależności. Zadanie Gradle przygotowuje rzeczywistą implementację `ConfigCodec` i rzeczywiste typy domenowe `MetronomeConfig`, `Tempo`, metrum, treningu i brzmień. Adapter przechowuje nazwę i ten sam zakodowany tekst konfiguracji. Wymaga kanonicznej, obsługiwanej wersji przy imporcie, bez duplikatów i nieznanych pól. Własny sampel, jego ID i treść nie są replikowane. Konflikt w tej samej tożsamości zachowuje konkurencyjne rewizje. Żaden zapis sondy nie ma zależności od ustawień odtwarzania ani silnika audio.

## Room i stan trwały

| Reguła | Implementacja |
| --- | --- |
| Tożsamość i przyczynowość | UUID rekordu i epoki autora oraz gęsta rewizja per autor i rekord. Wektor wskazuje dokładne rewizje. Lokalny ordinal Room służy wyłącznie do przeglądania dziennika po indeksie. W komunikatach nie ma globalnego licznika operacji ani zegara ściennego. |
| Zakres i kursory | Osobne kursory dla kierunku, epok, grantu, zakresu i obu pokoleń. Zmiana udostępnienia, lokalny sampel lub cofnięcie grantu zamykają transfer danej relacji. Odmowa lub utrata kursora nie usuwa kopii u odbiorcy. Transfer danych pochodnych zawierających zależność od innego autora jest wstrzymywany. |
| OUTBOUND_SNAPSHOT i INBOUND_STAGE | Zmaterializowane, niemutowalne strony w osobnych wierszach Room, czytane kolejno. Wznowienie wykorzystuje trwały checkpoint. Staging nie modyfikuje biblioteki ani kursora. Nie ma limitu 96 rewizji. Ograniczenia liczby zatwierdzonych UUID i całkowitej objętości stagingu nadal obowiązują i są jawne. |
| COMMITTED i pokwitowania | `PAGE_ACK` przesuwa wyłącznie checkpoint stron. Odbiorca zapisuje historię, kursor odbioru i COMMITTED w jednej transakcji. Nadawca akceptuje `COMMIT_ACK` związany z ID snapshotu, wyzwaniem, skrótem, kotwicą i aktualnym zakresem. Spóźnione, podstawione lub niezamówione pokwitowanie nie zatwierdza nowego kursora. |
| Retencja | Ostatnie potwierdzenie na kierunek i relację przechowywane przez 24 h bieżącej epoki rozruchu. Robocze snapshoty wygasają po 120 s. Przy zatwierdzeniu nowego kursora stare pokolenia tego kierunku i zakresu są usuwane. Utrata pokwitowania skłania do pełnego porównania. Zachowany kursor pozwala odrzucić skrócony lub rozbieżny prefiks. Polityka cofnięcia dostępu pozostaje niezależna. |
| Kwarantanna | Brak znacznika tożsamości przy zachowanym dzienniku wyłącza transfer. Jawnie zgłoszona niepewna historia wstrzymuje replikację, ale pozwala używać, tworzyć i edytować lokalne wersje presetów. Świadomy import jest związany z konkretną treścią, epoką i nowym UUID. Sonda nie odblokowuje automatycznie utraconej epoki. |

`WANT → BEGIN → PAGE/PAGE_ACK → FINISH/COMMIT_ACK`, `CANCEL` i `REVOKE` zachowują semantykę S3b. Tożsamość kanału jest argumentem osobnym od ramki. W sondzie pochodzi z syntetycznego wywołania. Żaden test nie kwalifikuje jeszcze autentyczności sieciowej ani dowodu trwałości u złośliwego zaufanego peera.

### Świadectwo kompaktacji

Sygnatura logiczna rewizji obejmuje rekord, autora, gęstą rewizję, rodzaj operacji, bazę przyczynową i skrót kanonicznego payloadu. Nie zawiera lokalnego ordinalu. Kompaktacja zachowuje te pola, usuwając pełny payload jedynie z przesłoniętej, jednoautorskiej historii bez brakujących zależności i bez konfliktu. Nie usuwa tombstones. Identyczny skrót rewizji obowiązuje przed kompaktacją i po niej, więc pełna wcześniejsza kopia i nowsze świadectwo rozpoznają ten sam wpis.

Skrót strony obejmuje jej dokładne bajty. Odbiorca weryfikuje go razem z kotwicą logiczną, zakresami, zależnościami i obecnością zachowanej rewizji, która przykrywa świadectwo przed zatwierdzeniem. Świadectwa nie mogą wyświetlić rekordu pozbawionego treści. Po kompaktacji odbiorca przyjął historię jednego presetu obejmującą 123 rewizje na wielu stronach, z zachowaniem tombstone. Pełne porównania 1250 rewizji również przeszły. Kompaktacja wieloautorska i limity bardzo długiej historii pojedynczego rekordu pozostają do odrębnej kwalifikacji.

## Wyniki

| Próba | API 26 | API 35 |
| --- | --- | --- |
| Zestaw regresji Room i kodeka, łącznie z testem wspólnych wektorów | 15/15 PASS | 15/15 PASS |
| Faktyczne zabicie procesu przed COMMIT i po COMMIT przed ACK | 2/2 PASS | 2/2 PASS |
| Osiem wspólnych historii referencyjnych S2, każda w dziesięciu deterministycznych kolejnościach | PASS | PASS |
| Rzeczywisty kernel ENOSPC na odrębnym tmpfs 4 MiB | Poza zakresem tej próby | PASS. `errno=28`, `SQLiteFullException`, rollback i ponowienie dokładnie tego samego transferu. |

Niezmieniony model Python zaliczył poza emulatorem 24/24 testy S2 oraz 26/26 testów S3/S3b. Ponowne wygenerowanie syntetycznych wektorów dało identyczny plik bajt po bajcie.

ENOSPC wykonano na wersji testów sprzed dodania trzech dodatkowych regresji. Kod replikacji i test braku miejsca były identyczne. ENOSPC wystąpił w Androidzie na osobnym, montowanym wyłącznie do testu systemie plików. Test celowo pozostawił preflight z wysoką wartością syntetyczną, żeby dojść do realnego błędu podczas writera SQLite. Po zwolnieniu miejsca ponowne otwarcie pokazało poprzednią rewizję i kursor. Ten sam `FINISH` zadziałał po ponowieniu. Wcześniejsza próba zatrzymała się przed wypełnianiem tmpfs na porównaniu aliasów `/data/user/0` i `/data/data`. Test po poprawce porównuje ścieżki kanoniczne i nadal sprawdza odrębny system plików oraz jego maksymalny rozmiar.

### Dane wydajnościowe

Pojedynczy przebieg na punkt, kolejno 25, 100 i 250 różnych presetów, po 5 rzeczywistych konfiguracji kodeka na preset. Pomiar na KVM, bez innego równoległego benchmarku. Czas obejmuje osobno przygotowanie źródła, snapshot, staging i transakcję apply. PSS to trzy próbki procesu, bez próbkowania szczytu. SQLite i WAL to łączny rozmiar obu replik na końcu próby, włącznie z niewykorzystanymi stronami. Treść obu bibliotek porównano logicznie. Nie opieramy porównania na samych licznikach.

| API / presety / operacje | Przygotowanie / snapshot / staging / apply ms | PSS przed / staging / po KiB | SQLite / WAL B |
| --- | --- | --- | --- |
| 26 / 25 / 125 | 2005 / 155 / 248 / 440 | 21 362 / 21 359 / 21 308 | 454 656 / 869 384 |
| 26 / 100 / 500 | 4864 / 392 / 731 / 1386 | 21 725 / 23 005 / 23 121 | 1 339 392 / 1 237 080 |
| 26 / 250 / 1250 | 10 301 / 1086 / 1792 / 3380 | 21 253 / 25 896 / 27 234 | 3 100 672 / 1 649 080 |
| 35 / 25 / 125 | 1949 / 284 / 268 / 787 | 40 512 / 42 506 / 41 732 | 454 656 / 869 384 |
| 35 / 100 / 500 | 6234 / 1026 / 1162 / 2479 | 40 905 / 43 014 / 42 083 | 1 339 392 / 1 212 360 |
| 35 / 250 / 1250 | 14 114 / 3042 / 2645 / 6295 | 41 643 / 44 669 / 43 826 | 3 100 672 / 1 715 000 |

**Propozycja pierwszej obwiedni DEV do pomiarów przed produkcją.** Strona do 16 rewizji i ramka do 32 KiB. Jedna aktywna operacja, roboczy staging do 2 MiB i wstępna rezerwa 8 MiB wolnego miejsca, z obowiązkową obsługą rzeczywistego ENOSPC. W pierwszej próbie planować porcje apply obejmujące do 100 zwykłych presetów. Dłuższy rekord i rozległe porównania wymagają oddzielnych pomiarów wielkości transakcji. Nie liczymy 100 presetów jako maksymalnej wielkości biblioteki. Czasy 3,38 s oraz 6,30 s dla 250 presetów stanowią argument za podziałem większego zakresu na transakcje kwalifikowane osobno, nawet przy poprawnym porcjowaniu transportu. Docelową przestrzeń potrzebną na WAL i staging trzeba zmierzyć u boku rzeczywistego zapisującego AppData. Nie wdrażano żadnego limitu produkcyjnego.

### Różnice względem Python

- Identyfikator rewizji jest natywnie per rekord i autor. Nie wymagamy pakowanego aliasu ani tłumaczenia globalnego licznika. Tekst `ConfigCodec` jest bez zmian. Ramka testowa Kotlin ma wersjonowaną tablicę JSON i semantykę S3b, bez zgodności bajtowej z eksperymentalną otoczką Pythona.
- Snapshoty i staging zajmują oddzielne wiersze Room. Przekazywanie i powtórzenie nie materializują całej historii w jednym komunikacie. Zatwierdzenie aktualizuje zwykłe encje, kursor i pokwitowanie atomowo. Staging jeszcze ma jeden końcowy COMMIT per zakres.
- Kodek logicznego świadectwa pozwala przekazać skompaktowaną jednoautorską historię bez ujawniania prywatnego licznika. S3b odmawiał tego w całości. Odrzucamy niekompletne zależności atomowo, zamiast publikować część w stanie oczekującym.
- Testy Room przekazują ramki pomiędzy repozytoriami dwóch niezależnych baz, a zewnętrzny kontroler ADB zabija i odtwarza realny proces. Nie kwalifikują współbieżności silnika audio i Room ani otwartej integracji z główną aplikacją. S1b pozostaje osobną bramką.

## Odtworzenie

Z lokalnym cache użyj JDK 21, Gradle Wrapper z repozytorium i SDK 37. Polecenie z korzenia repozytorium:

```bash
./gradlew --offline --no-daemon -p tools/sync-room assembleDebug assembleDebugAndroidTest
```

Skrypt `qualify.sh` obsługuje `suite`, `restart`, `measure` i `full`. Wymaga ADB na porcie 5091 w prywatnej przestrzeni nazw z samym `lo`, oraz AVD o zweryfikowanej nazwie `OpenMetronomeRoomApi<API>Port<PORT>`. Tryb `full` przyjmuje zweryfikowany punkt montowania tmpfs w cache pakietu testowego, z limitem do 8,5 MB i na innym urządzeniu blokowym niż pozostały katalog cache. Nie używaj zwykłego katalogu ani fizycznego telefonu. Skrypt nie tworzy ani nie montuje woluminu automatycznie. Wektory `src/androidTest/assets/reference-vectors.json` można odtworzyć przez `python3 reference-vectors.py`, korzystając z niezmienionego modelu S2.

**Zalecany następny krok.** Podłączyć API sondy do osobnego, niepublicznego modułu DEV pracującego na syntetycznej bibliotece i sztucznych komunikatach. Zmierzyć konflikt zapisów, odseparować długie apply od wątku UI i ścieżek Audio/AppData oraz zdecydować o wieloporcjowej transakcji dla dużych porównań. Nie uruchamiać sieci i nie dołączać prawdziwych presetów, historii, FIT ani własnych sampli na podstawie tego raportu.
