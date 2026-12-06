# Garmin FIT — przechowywanie i odzyskiwanie (B2)

## Rekordy i decyzje importu

Migracja Room 5 → 6 dodaje tabelę `fit_activity_origins`. Build z PR #52 uruchomił już schemat 6 na emulatorach CI. Stan prywatnych instalacji testowych jest nieznany, dlatego migracja 6 → 7 dodaje jedną kolumnę nullable i zachowuje schemat 6 oraz istniejące rekordy. Klucz główny i klucz obcy `activityId` łączą metadane z aktywnością. Unikalny `fit-sha256:v1:<sha256>:<ordinal>` pozostaje w tabeli po miękkim usunięciu. SHA-256 i numer sesji pochodzą z parsera FIT. Reaktywacja zachowuje UUID, przedziały oraz wcześniej zapisany opis. Edycja opisu zmienia kategorię, instrument i notatkę. Jawne uzupełnienie podsumowania waliduje dostarczone przedziały w oryginalnym oknie i zachowuje oryginalny raport timera oraz kod przyczyny. Kody są stałe: 1 brak granicy timera, 2 niejednoznaczny timer, 3 nakładające się sesje, 4 historyczny rozbieżny timestamp podsumowania, 5 rozbieżna suma timera, 6 zbyt wiele przedziałów. Dawne podsumowania mają nieznaną przyczynę.

Możliwe dopasowanie oznacza równy fingerprint v1 albo jednoczesną różnicę do 1 000 ms włącznie dla początku, raportowanego czasu całkowitego i raportowanego czasu timera. Dopasowania obejmują kandydatów w partii oraz aktywne i usunięte wpisy bazy. Dla starszych wpisów FIT bez pochodzenia porównujemy zapisany początek, rozpiętość okna i czas timera z taką samą tolerancją. Zwracamy UUID i stan wpisu bez klucza importu ani fingerprintu. Domyślnie odznaczone są możliwe duplikaty i, niezależnie, podsumowania bez przedziałów. Potwierdzenie importu jest związane z wynikiem podglądu. Zmiana dopasowań przed zapisem wymaga ponownego podglądu. Podsumowanie bez przedziałów pozostaje poza obliczaniem łącznego czasu.

Fingerprint to SHA-256 kanonicznego ciągu bajtów. Po prefiksie ASCII `OpenMetronome/FIT/fingerprint/v1` i bajcie zero następują cztery liczby 64-bitowe big-endian (początek, koniec okna, raportowany elapsed i timer), jednobajtowy znacznik obecności raportowanego końca i opcjonalna liczba 64-bitowa, sport i sub-sport jako liczby 32-bitowe (brak = −1), rozdzielczość jako liczba 64-bitowa (brak = 0), liczba przedziałów jako liczba 32-bitowa i pary 64-bitowe w kolejności parsera. Nazwa pliku, SHA-256 pliku, ordinal, UUID i opis użytkownika są poza fingerprintem. Wektor z niezależnego kodowania Python zawiera hash `8645c7c65f95903ff2c9780fe347747fb56560e65e93d765e9ce8c20456e6d41`.

## Backup i dziennik

Nowy import nie wypełnia opcjonalnego `reportedEndAt`: znacznik
`Session.timestamp` oznacza czas zapisania wiadomości. Wcześniej zapisane
wartości, fingerprinty i kod 4 pozostają czytelne i nie są przeliczane.
Nowy odczyt tych samych bajtów może dać inny fingerprint v1, bo zmienia się
pole opcjonalne lub klasyfikacja i przedziały. Dokładną zgodność nadal ustala
SHA-256 pliku z ordinalem, a możliwe dopasowania nadal wykorzystują dane
czasowe. Ponowny import nie modyfikuje istniejącego wpisu ani nie zastępuje
ręcznie uzupełnionych przedziałów. Jawna reaktywacja tombstone zachowuje
dotychczasowe metadane.

Publiczny v3 może zawierać sekcję FIT1 po notatkach i opcjonalnym GRP1. Sekcja zawiera znacznik `0x46495431`, dyskryminator formatu int32 −1, licznik 32-bitowy i rekordy w kolejności UUID. Rekord zawiera trzy ograniczone wartości tekstowe (UUID, klucz, fingerprint; długość uint16 i bajty ASCII, z wersją fingerprintu int32 zapisaną przed fingerprintem), sześć pól int64 (początek, koniec okna, raportowany koniec, elapsed, timer, rozdzielczość) oraz trzy pola int32 (sport, sub-sport i kod przyczyny). Wartość −1 oznacza brak w dotychczasowych polach opcjonalnych, a kod 0 brak znanej przyczyny. Dodatni licznik bezpośrednio po FIT1 identyfikuje układ z testowego Room 6 i odczytuje rekordy bez kodu. Każdy rekord musi wskazywać istniejącą aktywność FIT ze zgodnym oknem i czasem timera. UUID i klucz muszą być unikalne. Zachowano odczyt v1, v2 i wariantów v3 sprzed FIT1. Buildy sprzed FIT1 odrzucają sekcję, a build Room 6 odrzuca nowy wariant z dyskryminatorem. Walidacja wymaga dodatniego timera mieszczącego się w raportowanym elapsed. Okno podsumowania równa się elapsed. Okno pełnej aktywności zachowuje dotychczasowe rozszerzenie do 1000 ms, gdy ostatni przedział kończy się na rzeczywistym STOP. [Ścieżka zgodności dla późniejszego STOP_ALL](FIT-IMPORT-1.3.md) zamyka przedział na obliczonym końcu i mieści się w tych samych warunkach walidacji. Zapisane później przedziały podsumowania zachowują jego oryginalne okno i kod. Eksport zgodności v1/v2 pomija aktywności i pochodzenie FIT.

Nowy prywatny dziennik v4 obejmuje pochodzenie FIT i kod przyczyny w obu migawkach. Dziennik v3 zachowuje projekcję Room 6 bez przyczyny. Tożsamość protokołu jest zapisana w markerach i manifeście. Dziennik v2 zachowuje stałą projekcję Room 5 i jest interpretowany zgodnie ze swoim markerem także po migracji do Room 7. Dziennik v1 używa historycznego dekodera. READY oznacza cofnięcie do migawki przed, COMMITTED ponowne zastosowanie migawki po. Klucze, fingerprinty i znaczniki usunięcia mogą być podstawą przyszłego importu i uzgadniania zmian. Reguły synchronizacji 1.4 pozostają osobnym zadaniem.

## Pojemność

Operacja rezerwuje żywe dane i czeka na wcześniejsze zapisy w kolejce. Blokada biblioteki sampli poprzedza transakcję Room. Po sprawdzeniu dopasowań i zastosowaniu zmian rosnąca partia przechodzi jedno dokładne kodowanie pełnej prywatnej kopii i jej walidację w tej samej transakcji. Zapis wstępny ograniczają produkcyjne limity 16 MiB danych rozpakowanych i 17 MiB ZIP. Błąd wycofuje wstawienia, przedziały, metadane i reaktywacje z tej transakcji. Sama reaktywacja usuwa opcjonalne pole daty usunięcia i omija kontrolę wzrostu. Zwykłe zapisy odtworzeń zachowują swoją ścieżkę. B1.4 pozostaje zadaniem kwalifikacji większych limitów i ogólnej kontroli pojemności.

## Weryfikacja

Testy obejmują wektor fingerprintu, granice tolerancji, migrację schematu, ponowną ocenę podglądu, duplikaty wewnątrz partii, edycję opisu, jawne uzupełnienie, powrót tombstone przez FIT1 oraz rollback przy limicie i symulowanym ENOSPC. Macierz API 26/35 buduje bazowy APK z commita `64c000b`, przygotowuje w nim rzeczywiste dzienniki v1/v2 w obu stanach. Drugi bazowy APK z `f8d63d2` przygotowuje dzienniki v3 na Room 6. Test aktualizuje debugowy APK do Room 7 z tym samym podpisem przez `adb install -r`. Test porównuje komplet danych oraz bajty sampli i potwierdza trwałość wyniku przy ponownym otwarciu. Oddzielny test Room sprawdza addytywną zmianę schematu.
