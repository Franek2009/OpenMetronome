# OpenMetronome 1.4 — S3b, niezależne maszyny stanów replikacji presetów

**GO do portowania zakwalifikowanej logiki w izolowanym module Kotlin/Room. NO-GO do sieci i integracji produkcyjnej.** Gotowość portowania dotyczy protokołu porcji i potwierdzeń, blokady cofniętego zakresu oraz semantyki presetów. Dowody po kompaktacji, ochrona przy uszkodzeniu nośnika i granice Androida wymagają dalszego odbioru.

## Próba

Dwa faktyczne procesy Python mają oddzielne pliki SQLite, własną politykę i osobny walidator JVM. Orkiestrator przekazuje JSON przez stdin/stdout i może zatrzymać proces, odrzucić komunikat lub podać syntetyczne zdarzenie lokalne. Kod Endpoint dostaje tylko własny `PresetLibrary` oraz serializowane żądanie z osobno podaną tożsamością kanału. Nie używa `MemoryLink`, współdzielonej bazy ani bezpośredniego odczytu metadanych peera. Zachowano reguły i testy [S3](REPORT.md) oraz S2. Blokada gniazd obowiązuje także w procesach potomnych Pythona. Walidator JVM używa potoków i rzeczywistego `ConfigCodec`.

## Wariant protokołu

| Komunikat | Skutek |
| --- | --- |
| `WANT` | Wskazuje strony, grant i zakres, pokolenie polityki odbiorcy, zatwierdzone lokalnie UUID, nieprzezroczystą kotwicę i identyfikator żądania. |
| `BEGIN` | Wiąże żądanie z trwałym `OUTBOUND_SNAPSHOT`, obiema wersjami zakresu, kotwicą wejściową i końcową, liczbą rewizji oraz skrótem łańcucha stron. |
| `PAGE` → `PAGE_ACK` | Strona z indeksem i skrótem poprzedniej strony trafia do trwałego `INBOUND_STAGE`. Potwierdzenie przesuwa wyłącznie checkpoint stron. Zmieniony duplikat i luka są odrzucane. |
| `FINISH` → `COMMIT_ACK` | `FINISH` ujawnia losowe wyzwanie utrwalone przez nadawcę przed emisją. Odbiorca sprawdza aktualny zakres, kompletność, łańcuch i kotwicę, po czym jedną transakcją zapisuje presety, kursor odbioru i pokwitowanie COMMITTED. ACK odtwarza się z trwałego pokwitowania. |
| `CANCEL` i `REVOKE` | Anulowanie dotyczy dokładnego żądania. Cofnięcie dostępu zamyka relację i usuwa jej robocze transfery. Decyzja lokalna obowiązuje natychmiast. Drugi proces stosuje ją po otrzymaniu uwierzytelnionego komunikatu. |

Nadawca przesuwa kursor wychodzący wyłącznie po poprawnym `COMMIT_ACK`. Sprawdza tożsamość kanału, grant, zakres, pokolenia, snapshot, kotwicę, skrót i wyzwanie oraz stan wysyłki. Starszy ACK nie może przesunąć kursora innego snapshotu. Tożsamość kanału jest w tym prototypie zadawana przez fixture. Nie ma kryptograficznego dowodu wykonania fsync u złośliwego, uwierzytelnionego peera. Obroną przed obcym nadawcą ma być zakwalifikowany kanał S1b. Pakiety już wysłane przed cofnięciem uprawnienia nie mogą zostać wycofane. Odbiorca ponownie weryfikuje swoją zgodę bezpośrednio przed zatwierdzeniem.

Klucz kursora obejmuje epoki dwu stron, grant, kierunek, ID zakresu i oba pokolenia. Odbiorca zapisuje też najwyższą przyjętą wersję polityki nadawcy dla relacji. Przyrost jest dopuszczalny tylko wtedy, gdy kotwica odbiorcy odpowiada trwałemu punktowi nadawcy i nadal stanowi prefiks widocznej historii. Pełne porównanie w tym samym pokoleniu nie skraca ani nie nadpisuje już znanego prefiksu. Zmiana zakresu wymaga nowego porównania. Przerwa bez pokwitowania nie daje zgody na skrócenie historii.

Numery rewizji w komunikacie są gęste w obrębie rekordu i autora. Nie przesyłamy globalnego licznika operacji ani globalnego watermarku. Mapowanie odebranych numerów na identyfikatory lokalnego dziennika jest trwałe. Weryfikacja operacji blokuje zależności od trzeciego autora. Przyrost i pełna oferta zawierają tylko część wspólną lokalnych zakresów. Metadane prototypu obejmują identyfikatory rekordów wcześniej dopuszczonych dla tego zakresu. Nie kwalifikowano wycieków czasowych ani warstwy discovery.

Zakresy w próbie mają wcześniej jawnie zatwierdzone zestawy UUID. Lokalne zmiany dostępności, wycofanie udostępnienia i własny sampel odświeżają pokolenie bez udostępniania treści lokalnej wersji. Operacje blokowane wskutek kwarantanny dalej pozwalają używać lokalnej biblioteki. Tombstones nie wygasają automatycznie. S3b odmawia wysłania świadectwa po kompaktacji bez zakwalifikowanej postaci bez globalnego licznika. Nie pomija go i nie wysyła zapewnienia o kompletności historii.

## Budżety sondy

| Zasób | Granica i zachowanie |
| --- | --- |
| Ramka | 16 KiB zakodowanego JSON. Sprawdzana przed parsowaniem komunikatu. |
| Rewizje i strony | Do 96 rewizji w dozwolonej historii nadawcy dla jednej oferty, maks. 8 na stronie. Przekroczenie odmawia transferu bez usuwania presetów. |
| Dane stagingu | Do 128 KiB serializowanego stanu pojedynczego transferu, łącznie z metadanymi. |
| Przestrzeń przed zapisem | Próg wolnego miejsca to 512 KiB plus dwukrotność serializowanego stanu transferu. Sprawdzany przed zapisem stanu i apply. To próg sondy, bez gwarancji alokacji, pomiaru szczytu WAL ani kwalifikacji rzeczywistego ENOSPC. |
| Życie transferu | 120 s z monotonicznego zegara. Kolejne strony go nie wydłużają. Zmiana boot ID lub upływ limitu usuwa stan roboczy. Ostatnie trwałe pokwitowanie na relację i kierunek pozostaje dostępne do ponowienia ACK. |
| Równoległość | Maks. dwa łączne zapisy INBOUND/OUTBOUND na instancję. Te limity dotyczą artefaktów roboczych. Wektory i trwałe kursory poprzednich pokoleń nie mają tu ustalonej polityki kompaktacji. |

Nie stosowano obciążenia fizycznego dysku. Test wolnego miejsca podaje kontrolowany wynik preflight. Awarię procesu zasymulowano przez rzeczywiste zakończenie podprocesu wewnątrz transakcji po zapisie, przed COMMIT, oraz po COMMIT przed wysłaniem ACK. W obu przypadkach ponownie otwarto ten sam prywatny plik SQLite.

## Wynik

**24/24 S2 + 13/13 S3 + 13/13 S3b PASS.** S3b sprawdziło utratę ostatniego ACK, restart obu procesów, ponowienie stron i pokwitowania, błędny format i podmienione ACK, odrzucenie skróconego prefiksu, zmianę pokolenia i cofnięcie grantu podczas transferu. Po przekroczeniu budżetów zachowano poprzednią bibliotekę i kursor. Sprawdzono osobne kursory dwóch zakresów, puste lub przeterminowane transfery, konflikty, tombstones, lokalność własnego sampla i kwarantannę. Symulowane zmiany boot ID sprawdzają logikę wygaśnięcia, bez deklaracji restartu Androida.

Uruchomienie: zbuduj kodek i ustaw zmienne z [raportu S3](REPORT.md), a następnie uruchom `bash run-tests.sh`. Regresje uruchamiają się przez stdin/stdout. Nie trzeba uruchamiać SDK emulatora, konta GitHub ani sieci.

## Granice portowania

- Zachować rozdział lokalnej biblioteki, stagingu i kursora oraz transakcję łączącą apply z COMMITTED. Przenieść testowe cięcia do izolowanego SQLite/Room i powtórzyć po obu stronach, z rzeczywistym ENOSPC w izolacji oraz sygnałem restore poza przenośnym backupem.
- Uzgodnić odtwarzalne, przyczynowe świadectwa kompaktacji bez ujawniania globalnych numerów. Nie zastępować ich cichym pomijaniem starych rewizji. Kwalifikować nowe formaty i progi zasobów na Androidzie przed integracją.
- Ustalić produktową konfigurację zakresów, zmian epoki, jawnego importu i retencji pokwitowań oraz kursorów. Zmiana grantu oznacza niezależny kontekst i nie może odblokować starego protokołu.
- Zachować pozostałe bramki z [planu S1b](S3B-S1B-PLAN.md). Nie rozpoczynać synchronizacji historii, FIT ani własnych sampli na podstawie tej próby.
