# OpenMetronome 1.4 — tor B, izolowany prototyp S2

**PASS dla prototypu bez sieci.** S2 nie rozstrzyga gotowości integracji. Działa na syntetycznych tekstach i tymczasowych SQLite. Transport przekazuje niemutowalne krotki w pamięci. Skrypt testowy instaluje blokadę operacji gniazd przez mechanizm audytu Pythona, również w podprocesach. Projekt nie importuje kodu Androida, S1b ani kodu aplikacji.

## Model trwałych danych

| Tabela | Znaczenie |
| --- | --- |
| `identity` | Jeden UUID epoki instalacji i transakcyjny, rosnący licznik autora. Otwarcie pliku z innym UUID epoki kończy się odmową. |
| `operations` | Niezmienna treść `(autor, licznik, rekord UUID, odbiorcy, rodzaj, wartość, wektor bazowy)`. Klucz operacji to `(autor, licznik)`. Identyfikator rekordu jest odrębny. |
| `peers` | Dla każdej relacji osobny najwyższy wystawiony offset, potwierdzony offset wychodzący oraz ciągły odebrany offset. |
| `outbox` | Kolejne lokalne operacje z osobną, bezlukową numeracją dla każdego jawnie uprawnionego odbiorcy. |
| `receipts` | Dokładna treść przyjęta pod danym offsetem. Raz zapisany identyfikator operacji nie może zmienić treści ani offsetu w tym samym strumieniu. |

Wektor nie używa daty systemowej. Każdy autor ma co najwyżej jedną składową w wektorze, reprezentującą najnowszą znaną operację tego autora dla danego rekordu. Każda zadeklarowana zależność musi istnieć z dokładnym ID i obejmować własną bazę przyczynową. Trwałe przyjęcie do dziennika i gotowość projekcji są odrębne. Operacja odebrana przed zależnością ma status oczekującej. Jej treść może wejść do projekcji po dostarczeniu brakującej operacji osobnym uprawnionym połączeniem.

## Algorytm

1. **Edycja lokalna.** W jednej transakcji porównaj oczekiwaną projekcję wskazaną przez wywołującego z rzeczywistymi głowami, przydziel numer operacji, zapisz ją i dodaj do odpowiednich outboxów. Stary podgląd blokuje zmianę. Przy konflikcie wybór wartości jest jawny.
2. **Przesyłka przyrostowa.** Wyślij porcję od potwierdzonego offsetu. Odbiorca sprawdza kanoniczną treść, uprawnienie autora i odbiorcy, luki, identyfikatory oraz wcześniejsze receipts. W jednej transakcji zapisuje operacje, receipts i kursor. ACK po COMMIT obejmuje co najwyżej koniec tej konkretnej oferty. Utrata ACK powoduje powtórzenie bajtowo identycznej porcji.
3. **Projekcja.** Operacje nieprzesłonięte przez znaną następną rewizję przyczynową są głowami. Równoległe edycje pozostają jako konflikt. Tombstone wśród głów ukrywa rekord i zachowuje równoległą edycję do decyzji. Tylko jawne `restore` ze znanym tombstone może przywrócić rekord z tym samym UUID. Spóźniona edycja, zwykła edycja obserwująca usunięcie ani replay nie uchylają tombstone. Dalsza edycja przywróconej gałęzi zawiera przyczynową zależność od przywrócenia. Nowe niezależne usunięcie nadal może utworzyć konflikt.
4. **Pierwszy transfer i rekoncyliacja.** Dwa istniejące zbiory uzgadniają się przez wymianę zachowanych autorskich dzienników w obu kierunkach. Po utracie kursora można odtworzyć pełny strumień autora od zera, razem z tombstones. Brak rekordu u peera nie oznacza usunięcia. Skrócenie dziennika poniżej potwierdzonej historii blokuje automatyczne uzgodnienie i wymaga decyzji o epoce.
5. **Brak przekazywania między peerami.** Lista odbiorców rekordu jest nadawana jawnie przy utworzeniu i w prototypie pozostaje stała. Import nigdy nie zapisuje operacji do outboxu. Odbiorca przyjmuje wyłącznie operacje autora będącego bezpośrednim nadawcą. Lokalna, jawna modyfikacja istniejącego rekordu zachowuje ten sam zakres odbiorców. Metadane przyczynowe mogą dotyczyć wyłącznie jawnych uczestników danego rekordu. Trzy zapamiętane relacje mogą mieć różne kursory bez automatycznego udostępniania treści.
6. **Przerwanie.** SQLite WAL z `synchronous=FULL` obejmuje operację, receipts oraz kursor w tej samej transakcji. Testy z `os._exit` uruchamiają odbiór w osobnym procesie i sprawdzają oba stany po ponownym otwarciu bazy. Przerwanie po COMMIT i przed ACK pozostawia pełny zapis do bezpiecznego ponowienia.

## Wyniki

| Kryterium | Wynik |
| --- | --- |
| Identyfikatory, rewizje, porządek przyczynowy, pierwszy import i przyrosty | PASS |
| Niezależne kursory, utrata ACK, ponowienie i utrata kursora | PASS |
| Równoległe edycje, jawna decyzja, konkurencja usunięcia i edycji, tombstones | PASS |
| Zaległa edycja, ponowiony stary zapis i próba zwykłego zapisu nad tombstone | PASS |
| Rollback błędu partii, zabicie procesu bezpośrednio przed COMMIT i po COMMIT przed ACK | PASS |
| Trzy niezależne edycje i zapamiętane relacje na czterech izolowanych instancjach, bez automatycznego udostępniania | PASS |
| Rozbieżne offsety, powtórzone ID o zmienionej treści, zmiana epoki i skrócenie dziennika | PASS |

**13/13 testów.** Sprawdzono także wszystkie permutacje kolejności przekazania operacji do kalkulatora projekcji w scenariuszu z zależnościami trzech autorów. Wyniki znajdują się w `tests.log`. Uruchomienie `bash run-tests.sh` wymaga tylko Python 3.10+ z SQLite. Wykonano na Python 3.14.10 i SQLite 3.55.0.

## Decyzje przed kolejnym etapem

- **Zakres udostępniania.** Prototyp dopuszcza do trzech uczestników na rekord i dowolną liczbę zapamiętanych relacji. Potrzebna jest decyzja o rozszerzaniu istniejącej listy odbiorców, przenoszeniu między zakresami i jawnej zgodzie na udostępnianie metadanych przyczynowych. Źródłowe kopie i konflikty nie przechodzą automatycznie do nowego zakresu.
- **Odzyskiwanie epoki i tożsamości.** Odmowa przy niepewnej epoce jest testowana. Brakuje mechanizmu przyjęcia nowej epoki i porównania pełnych danych z poprzednią. Utrata wszystkich kopii tombstones nie pozwala dowieść, że stary rekord nie został usunięty. Należy zatwierdzić procedurę kwarantanny i świadomej decyzji po restore oraz dla niespójnego UUID.
- **Kompaktowanie.** Replay czyta całą zachowaną historię autora, a projekcja liczy zależności ze wszystkich operacji jednego rekordu. Nie wyznaczono limitów długiego dziennika, trwałej listy tombstones, aktualizacji projekcji i retencji receipts. Produkcyjny snapshot z watermarkiem, integralnością i uzgodnieniem luk wymaga osobnego projektu.
- **Konflikty i walidacja.** Model rozróżnia efekt domenowy od potwierdzenia utrwalonej operacji oczekującej na zależności. UI, klasyfikacja trwale nieprawidłowej historii oraz polityka rozwiązywania konfliktów wymagają zatwierdzenia. Auth, cofnięcie grantu podczas apply i powiązanie z trwałym zapisem aplikacji pozostają poza tym prototypem.

**Rekomendacja.** Poddać niezależnemu audytowi reguły tombstones, zakresu i odzyskania epoki. Dalsze prace mogą pozostać lokalne i syntetyczne. Prototyp nie zmienia NO-GO toru sieciowego.

## Druga iteracja — zmienny zakres, rekoncyliacja i retencja

`scoped.py` rozszerza projekt o oddzielne generacje polityki dla każdego peera. Zachowano oryginalny model w `replica.py` do porównań i jako regresję algorytmu przyczynowego. Prototyp działa w jednej instancji procesu testowego i nie implementuje transportu sieciowego ani produkcyjnego modelu zgód.

### Zakres i kursory

| Decyzja | Skutek |
| --- | --- |
| Wycofaj udostępnienie rekordu | Blokuje nowe transfery tego rekordu w obu kierunkach danej relacji. Obie lokalne kopie mogą nadal być edytowane. Zmiana zwiększa generację zakresu. |
| Usuń rekord | Powstaje wersjonowany tombstone. Jest przekazywany w aktualnie dozwolonych relacjach. Kopia pozostaje na wyłączonym peerze, dopóki udostępnianie nie zostanie przywrócone. |
| Cofnij dostęp urządzenia | Cała relacja odmawia następnych transferów w obu kierunkach. Nie powstają tombstones ani polecenia zdalnego kasowania. |

Oferta pamięciowa zawiera oba pokolenia zakresu, autora, odbiorcę, początek i koniec przedziału w dzienniku autora oraz widoczne wpisy. Zmiana filtrowania lub nieznany kursor unieważnia stary zakres i wymaga pełnego porównania. Dopiero jego COMMIT ustawia nowy punkt startu. Po ponownym udostępnieniu wymiana nie pomija edycji z okresu przerwy. Współbieżne edycje obydwu urządzeń pozostają osobnymi głowami.

Operacja mogła być przekazana tylko przez jej autora i w stałym zakresie pochodzenia rekordu. Sonda zachowawczo wstrzymuje także operacje z zależnością od trzeciego autora. Bez osobnego mechanizmu potwierdzania bieżącej zgody trzeciej strony model nie deklaruje wielostronnej zbieżności takich pochodnych. W testach zbieżne są operacje wspólne i autoryzowane dla konkretnych połączeń. Klonowanie rekordów pod nowym UUID, jawny eksport wartości pochodnych i rozszerzanie zakresu poza pierwotnych odbiorców pozostają odrębnymi decyzjami.

Weryfikacja `MemoryLink` porównuje ofertę z aktualnym legalnym przedziałem i polityką obu obiektów w tym samym procesie. To silna przesłanka w teście, która nie ma jeszcze odpowiednika w drucie. Offset globalny autora może ujawnić liczbę operacji spoza zakresu. Przed transportem należy wybrać kursory per zakres lub zobowiązania z odpowiednią osłoną metadanych. Kompaktowane i przyrostowe oferty nie stanowią jeszcze specyfikacji formatu wymiany.

### Odzyskiwanie

Kursor i trwałe świadectwo najwyższej zaobserwowanej rewizji, pokolenia zgody oraz potwierdzonego odbioru są niezależne. Sama utrata kursora wymusza porównanie od początku. Świadectwo wyższe od stanu starej kopii blokuje transfer i udostępnianą projekcję. Oddzielny skrót kontrolny wykrywa zniknięcie wpisu rejestru przy zachowaniu tego skrótu. Utrata skrótu przy zachowanych metadanych użycia również blokuje.

Procedura pierwszego dostępu po zgłoszonym restore zaczyna się od trwałej blokady `restore-review`. Podgląd uzgodnienia wiąże decyzję z parą, zakresem i konkretnym porównaniem. Użytkownik może utrzymać blokadę. Wznowienie przez wyraźne potwierdzenie jest dopuszczalne w sondzie wyłącznie wtedy, gdy uprawnione, kompletne historie są zgodne i kontrola integralności przechodzi. Niepewnego pochodzenia nie można zatwierdzić przez nadpisanie historii kopią peera. Nie zaimplementowano jeszcze przypisywania nowej epoki ani odzyskiwania brakujących rekordów od ich autorów.

Wykrywanie spójnej starej kopii zależy od zgłoszenia restore albo od wyżej położonego świadectwa zachowanego u innego peera. Jeśli wszystkie urządzenia i wszystkie kopie utraciły te metadane, sonda nie ma informacji pozwalających odróżnić prawidłowej starej historii od utraty. Produkcyjny restore wymaga kotwicy poza przenośną kopią i jawnego rozpoczęcia rekoncyliacji przed udostępnieniem projektu danych.

### Kompaktacja

Bez automatycznego wygasania tombstones. Kompaktacja usuwa jedynie treść rewizji przesłoniętych przez zachowaną głowę tego samego autora w historii jednoautorskiej. Pozostawia UUID, autora, licznik, pełne zależności, rodzaj operacji i skrót jej oryginalnej treści. Zachowuje wszystkie tombstones, wszystkie głowy konfliktu i historię, której zależności nadal oczekują. Zachowawczo zostawia pełne payloady w wieloautorskiej historii. Zbyt stary kursor daje `CompareRequired`, a pełne porównanie może dostarczyć świadectwa oraz przykrywające je głowy. W tej iteracji nie kompaktuje się zgodnie z czasem zegara ani liczbą dni offline.

| Rekordy / operacje | Świadectwa / tombstones | SQLite przed → po | Czas kompaktacji / pełnego porównania |
| --- | --- | --- | --- |
| 40 / 170 | 130 / 10 | 753 664 → 266 240 B | 16,7 / 31,5 ms |
| 100 / 425 | 325 / 25 | 1 761 280 → 536 576 B | 41,9 / 88,2 ms |

Pojedynczy przebieg na laptopie, fikcyjne wartości po około 2 KiB, SQLite po checkpoint i VACUUM. Czas kompaktacji nie zawiera VACUUM. Zysk jest redukcją payloadu, a nie liczby wersji. Przestrzeń pozostaje liniowa względem liczby operacji, z dodatkowym kosztem wektorów i indeksów. Rozwiązywanie historii jest co najmniej kwadratowe względem liczby rewizji rekordu w najgorszym przebiegu, a pełne porównanie materializuje uprawnioną ofertę. Sonda ponownie liczy znak integralności z całego dziennika przy zapisie i weryfikacji. Przed większą próbą należy przejść na indeksowane świadectwa, stabilne porcjowanie i utrwalony stan porównania. Wynik nie wyznacza limitu dla aplikacji Android.

### Wyniki i rekomendacja

**24/24 PASS** po refaktoryzacji prototypu. Oprócz deterministycznych przypadków sprawdzono 20 harmonogramów przerw i duplikatów oraz 10 permutowanych dostaw między trzema peerami. Próba wykryła odtworzenie starej kopii przy niezmienionym liczniku autora, gdy utracono potwierdzony odbiór lub już zaobserwowane wycofanie udostępnienia. Testy granic zatwierdzenia nadal używają wyłącznie syntetycznych SQLite.

`bash run-tests.sh` uruchamia wszystkie regresje z blokadą gniazd. `PYTHONPATH="$PWD/guard" python3 -B measure-compaction.py` odtwarza pomiar. Żadna próba nie wymaga S1b.

**GO dla kolejnej izolowanej implementacji na syntetycznych presetach bez własnych sampli i bez integracji aplikacji.** Rozpocząć od adaptera danych i projekcji konfliktu dla dwóch peerów. Przed szerszym zakresem zatwierdzić politykę pochodnych, naprawę epoki lub utraty usunięć oraz budżet retencji. NO-GO dla transportu i integracji produkcyjnej pozostaje w mocy.
