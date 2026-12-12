# DEV — skrócenie zatwierdzania replikacji presetów

Kontynuacja [izolowanej integracji DEV](DEV-INTEGRATION.md). Wariant eksperymentalny i samodzielna sonda korzystają z tych samych źródeł silnika. Publiczny format ramek, schemat Room i kod aplikacji PROD pozostają bez zmian.

## Przebieg FINISH

1. Krótki odczyt stanu Room, serializowany z cofnięciem uprawnień, ustala obowiązujący grant, pokolenia, manifest, kursor i ewentualny trwały COMMITTED do ponowienia.
2. Przed transakcją zapisu silnik przegląda niemutowalne strony stagingu porcjami po 16. Weryfikuje tożsamość stron, skróty, granice i uprawniony zakres. Każda rewizja z konfiguracją przechodzi jedną walidację kanonicznego `ConfigCodec`. Historie dotkniętych rekordów są czytane przez `record IN (...)` w porcjach po 128 identyfikatorów. Przegląd zachowuje kolejność operacji i analizuje ich zależności oraz front każdego rekordu.
3. Po otwarciu transakcji zapisu silnik ponownie sprawdza aktualny grant, pokolenia, termin, kursor, stan operacji i dokładne bajty stron. Wersje porównuje lekkim odczytem `record`, `ordinal` i obecności payloadu. W istniejącym modelu zdarzenia są dopisywane, a kompaktacja może wyłącznie wyzerować payload. Osobna sprawdzana przesłona lokalna obejmuje też preset przełączony na własny sampel. Zmiana któregokolwiek z tych warunków odrzuca przygotowane zatwierdzenie.
4. Insert rewizji, przesunięcie kursora, trwały COMMITTED i porządkowanie stagingu są częścią jednej transakcji. Pokwitowanie wraca po jej zatwierdzeniu. Próba ponowienia po utracie ACK podlega bieżącemu grantowi i może zwrócić istniejące pokwitowanie.

Odczyt historii i odczyt wersji mogą użyć istniejącego indeksu zaczynającego się od `record`. Lokalny plan SQLite potwierdził indeks dla obu zapytań i dodatkowe sortowanie po `ordinal`. Plan hosta służy wyłącznie jako dowód kształtu indeksu. Pomiar wydajności i trwałości wykonano na Androidzie. Górna obwiednia przesyłanych danych pozostaje dotychczasową obwiednią stagingu. Przygotowanie utrzymuje w RAM zwalidowaną partię i przejściowo historie dotkniętych rekordów, co nadal warto uwzględniać przy kwalifikacji bardzo długiej historii pojedynczego presetu.

## Metoda

- Ta sama instrumentacja dla bazowego algorytmu z #71 i zmienionego silnika. Bazowy build zawiera wyłącznie dodatkowe znaczniki czasu i wspólne próby aplikacji. Kopia poprawki pomiarowej starej ścieżki jest w archiwum dowodowym.
- Izolowane emulatory KVM API 26 i 35, transport w pamięci, 5 rewizji na syntetyczny preset. Rozmiary 25, 100 i 250. Każdy wariant ma kontrolę bez transferu. Przy 25 presetach wykonano trzy pomiary z transferem. Wartości dla tej wielkości to mediany, a wyniki pojedyncze są zachowane oddzielnie. Pomiar etapów przeplatał wersje, żeby ograniczyć wpływ dryfu środowiska.
- `Walidacja` w bazie to sondowany koszt sprawdzenia ramek, wartości, przyczynowości i frontu, **wewnątrz** transakcji odbiorcy. W nowej wersji oznacza cały etap przygotowania przed zapisem, wraz z odczytem stron i historii oraz krótkim odczytem początkowym Room. `Cały odbiorca` to wywołanie FINISH do zwrócenia pokwitowania. Czas przyjęcia COMMIT_ACK przez nadawcę zmierzono osobno. Kontrolowana bramka pomiarowa nie wchodzi do czasów etapów.
- Próbka AppData obejmuje rzeczywisty serwis i renderer PCM, checkpointy, końcowe zapisy, zapis zwykłego presetu, widoczny stan w AppWidgetHost i odczyty statystyk. Cold to pierwszy odczyt podsumowania po przygotowaniu nowej bazy, warm to powtórzenie przy tej samej historii. Analiza ma osobny czas. Silnik renderuje do wyjścia pamięciowego, a audio focus i fizyczne wibracje pozostają wyłączone.
- Trzeci Start faktycznie wywołuje PLAYING po trwałym Stop. Harness przytrzymuje COMMIT_ACK poza transakcją, jeśli odbiorca skończy przed tym Startem. To gwarantuje próbę w trakcie niezakończonej synchronizacji. Znaczniki czasu osobno pokazują, czy odtwarzanie rozpoczęło się jeszcze wewnątrz naturalnego okna FINISH odbiorcy.
- p95 klatek UI pochodzi z wywołań Choreographer, p95 PCM z wyjścia programowego z kadencją 10 ms. PSS i stertę próbkowano co 250 ms. To obserwacje o ograniczonej rozdzielczości, bez pomiaru fizycznego jittera.

## Wyniki pomiarów

Wszystkie czasy podano w ms. Wartości przed → po pochodzą z tego samego profilu i API. W przypadku 25 presetów tabela pokazuje mediany z trzech prób.

| API | Presety | Walidacja | Transakcja odbiorcy | Cały odbiorca | COMMIT_ACK |
| --- | ---: | ---: | ---: | ---: | ---: |
| 26 | 25 | 451 → 358 | 598 → 18 | 607 → 426 | 21 → 45 |
| 26 | 100 | 2010 → 795 | 2624 → 35 | 2627 → 848 | 4 → 37 |
| 26 | 250 | 3916 → 2619 | 4975 → 67 | 4976 → 2689 | 6 → 5 |
| 35 | 25 | 806 → 627 | 1046 → 24 | 1086 → 666 | 8 → 7 |
| 35 | 100 | 3726 → 2514 | 4434 → 78 | 4485 → 2595 | 10 → 6 |
| 35 | 250 | 8099 → 5310 | 9796 → 163 | 9852 → 5491 | 8 → 6 |

- API 26, trzy wartości czasu całego odbiorcy dla 25 presetów. Przed 539, 607 i 630 ms. Po 341, 426 i 435 ms.
- API 35, trzy wartości czasu całego odbiorcy dla 25 presetów. Przed 1066, 1086 i 1140 ms. Po 558, 666 i 730 ms.

Pomiary współbieżności obejmują pierwsze uruchomienie, rzeczywisty ponowny Start oraz maksymalne czasy zapisów w danej próbie. W wierszach z trzema próbami podano mediany tych maksimów.

| API | Presety | Pierwszy Start | Ponowny Start | Checkpoint / końcowy zapis | Stop → gotowość | Cold / warm / Analiza | Zwykły preset / widget |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 26 | Kontrola | 598 → 666 | 202 → 105 | 158 / 94 → 116 / 95 | 119 → 109 | 448 / 26 / 17 → 443 / 22 / 10 | 92 / 880 → 116 / 925 |
| 26 | 25 | 653 → 582 | 156 → 90 | 160 / 56 → 88 / 60 | 84 → 79 | 495 / 19 / 11 → 496 / 25 / 7 | 25 / 916 → 19 / 906 |
| 26 | 100 | 573 → 709 | 141 → 106 | 87 / 91 → 88 / 93 | 101 → 100 | 438 / 34 / 12 → 504 / 21 / 9 | 100 / 897 → 22 / 938 |
| 26 | 250 | 601 → 588 | 327 → 166 | 114 / 85 → 62 / 85 | 99 → 92 | 477 / 22 / 13 → 461 / 21 / 5 | 31 / 886 → 21 / 926 |
| 35 | Kontrola | 1314 → 1267 | 146 → 186 | 98 / 115 → 142 / 77 | 130 → 115 | 420 / 20 / 9 → 593 / 28 / 13 | 131 / 1316 → 175 / 1267 |
| 35 | 25 | 1437 → 1460 | 178 → 160 | 125 / 63 → 121 / 84 | 96 → 125 | 389 / 30 / 10 → 357 / 40 / 17 | 269 / 1439 → 160 / 1466 |
| 35 | 100 | 1398 → 1421 | 257 → 191 | 142 / 76 → 176 / 92 | 97 → 104 | 581 / 40 / 15 → 604 / 36 / 24 | 132 / 1405 → 141 / 1421 |
| 35 | 250 | 1250 → 1215 | 300 → 221 | 131 / 121 → 90 / 73 | 145 → 103 | 290 / 29 / 9 → 326 / 36 / 13 | 65 / 1250 → 52 / 1230 |

Maksima próbkowanej sterty i PSS są przyrostami względem stanu przed pracą. UI i PCM to p95 i maksimum odstępu w całej próbie.

| API | Presety | Δ sterty / Δ PSS [MiB] | UI p95 / max [ms] | PCM p95 / max [ms] |
| --- | ---: | ---: | ---: | ---: |
| 26 | Kontrola | 9,8 / 14,8 → 8,5 / 13,2 | 17 / 83 → 16 / 84 | 10 / 14 → 10 / 44 |
| 26 | 25 | 8,2 / 15,8 → 8,4 / 16,3 | 16 / 100 → 16 / 66 | 10 / 14 → 10 / 19 |
| 26 | 100 | 10,8 / 18,4 → 7,6 / 15,1 | 16 / 83 → 16 / 66 | 10 / 13 → 10 / 16 |
| 26 | 250 | 8,4 / 19,1 → 13,7 / 22,7 | 16 / 67 → 16 / 66 | 10 / 15 → 10 / 27 |
| 35 | Kontrola | 11,2 / 20,7 → 11,2 / 30,4 | 16 / 199 → 16 / 233 | 10 / 15 → 10 / 22 |
| 35 | 25 | 31,5 / 41 → 31,9 / 35,2 | 16 / 233 → 16 / 149 | 10 / 21 → 10 / 25 |
| 35 | 100 | 31,7 / 46,4 → 31 / 36,7 | 16 / 216 → 16 / 249 | 10 / 31 → 10 / 20 |
| 35 | 250 | 33,2 / 37,3 → 32,2 / 37,6 | 16 / 133 → 16 / 116 | 10 / 25 → 11 / 24 |

- Rzeczywisty ponowny Start nastąpił przed trwałym przyjęciem pokwitowania we wszystkich 20 próbach z transferem. Naturalne okno FINISH obejmowało przejście do PLAYING w 4/10 prób przed zmianą i 3/10 po niej.
- Najdłuższe Stop → gotowość w próbach z transferem wyniosło 145 ms przed i 137 ms po zmianie. Najdłuższy końcowy zapis trwał odpowiednio 121 i 109 ms.

## Odbiór

| Próba | API 26 | API 35 |
| --- | --- | --- |
| Porównanie DEV, kontrola i aktywny transfer | 12/12 PASS | 12/12 PASS |
| Ekran diagnostyczny wersji po zmianie | 1/1 PASS | 1/1 PASS |
| Room, w tym konflikty, tombstones, kompaktacja, pokwitowania, cztery nowe regresje rozjazdu przed COMMIT | 19/19 PASS | 19/19 PASS |
| Rzeczywiste zabicie procesu po walidacji, przed COMMIT i po COMMIT przed ACK | 3/3 PASS | 3/3 PASS |
| Rzeczywisty ENOSPC w izolowanym tmpfs 4 MiB | — | PASS, errno 28 i SQLiteFullException |

Po ENOSPC ponowne otwarcie pokazało poprzedni zapis i kursor. Ten sam FINISH zatwierdził dane po zwolnieniu miejsca. Zabicie procesu po walidacji i przed COMMIT zachowało wcześniejszy widok. Po COMMIT trwałe pokwitowanie umożliwiło ponowienie bez duplikacji danych.

Cel około sekundy został spełniony we wszystkich powtórzeniach dla 25 presetów. Dla 250 presetów największa zmierzona transakcja odbiorcy spadła z 9796 do 163 ms, ale cała ścieżka wciąż trwała 5491 ms na API 35. Koszt pozostaje głównie w walidacji. Pierwszy Start i czasy odczytu statystyk zmieniały się w obie strony. Nie wykryto trwałego pogorszenia zapisu lub kadencji PCM w badanym obciążeniu. Pojedyncze skoki UI, PCM i PSS są widoczne w surowych danych. Pomiary 100 i 250 presetów są rozpoznaniem obciążeniowym, bez estymowania percentyli pomiędzy próbami.

**GO do zakończenia lokalnej iteracji i powrotu do kwalifikacji S1b.** Zachować dotychczasową eksperymentalną obwiednię i profil 25 presetów jako punkt startowy. Ustalenie produkcyjnych limitów wymaga późniejszego odbioru warstwy sieciowej i reprezentatywnego urządzenia. Zachowano pojedynczą transakcję Room, dlatego obecny wynik nie uzasadnia wprowadzania ukrytych pokoleń.

Źródła po optymalizacji odpowiadają commitowi `ac23f32`. Oba diagnostyczne APK zbudowano lokalnie przed zapisaniem tego commita, dlatego pole wersji źródłowej APK wskazuje bazę `1bcabe6`. Dokładne bajty obu zestawów identyfikuje plik SHA256SUMS w lokalnym archiwum. Archiwum zawiera też pełne JSON-y, logi restartu i ENOSPC oraz instrumentację wariantu bazowego.

## Domknięcie S1b

Synchronizacja sieciowa i integracja danych użytkownika pozostają poza bramką GO. Zachować zaliczone próby i uzgodnić jedno nowe, zdolne do odtworzenia środowisko z fizycznie odseparowanym LAN lub wiarygodnym odpowiednikiem jego topologii. Najpierw potwierdzić zwykłą łączność i odkrywanie w obu rolach API 26. Następnie odtworzyć Android 16 z opt-in ochrony LAN i sprawdzić odmowę oraz odzyskanie uprawnienia. W tym samym laboratorium domknąć pełną próbę Conscrypt z fałszywym ogłoszeniem, podmianą tożsamości i potwierdzoną odmową zapisu. Oddzielny dowód OpenSSL nie zastępuje tego przebiegu.

Na rzeczywistym Conscrypt sprawdzić pełny handshake przy reconnect, zachowanie po próbie wznowienia ze współdzielonym cache oraz bezwzględny deadline powolnego handshake. Dokończyć próbę limitów PAKE dla współbieżnych procesów Android. Zamknąć także realne przełączenie sieci i blokadę z PIN-em podczas aktywnego bezpośredniego mTLS. Dowody powinny obejmować zamknięcie kanału i brak dalszych zapisów oraz pokwitowań po utracie autoryzacji. Przed próbami na fizycznych urządzeniach wymagany jest osobny odbiór planu. Źródłem szczegółowej macierzy pozostaje [raport S1b w #66](https://github.com/Franek2009/OpenMetronome/pull/66).
