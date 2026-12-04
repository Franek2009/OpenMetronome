# Import plików Garmin FIT

Historia w zakresie „Cała aktywność” udostępnia wybór wielu plików przez systemowy selektor dokumentów. Import rozpoznaje zawartość FIT niezależnie od rozszerzenia i typu MIME dostawcy. Pliki pozostają u dostawcy. Aplikacja odczytuje je jednokrotnie i zachowuje w pamięci dane potrzebne do podglądu oraz zapisu. Nie zapisuje oryginałów, identyfikatorów zegarka, GPS ani danych zdrowotnych.

Jedna partia korzysta z limitów czytnika FIT. Obejmuje do 20 plików, 8 MiB na plik, 32 MiB łącznego odczytu i 100 sesji. Podgląd przechowuje maksymalnie 16 384 zrekonstruowane przedziały. Odmowa odczytu lub niepoprawny plik pojawiają się osobno na liście podglądu.

Podgląd domyślnie wybiera poprawne nowe aktywności. Kategorię i instrument można zastosować do zaznaczonych nowych aktywności albo zmienić indywidualnie. Dokładne duplikaty są pomijane. Możliwe duplikaty, zapis samego podsumowania oraz przywrócenie usuniętej aktywności wymagają świadomego wyboru. Podsumowanie pozostaje widoczne w historii poza łącznym czasem ćwiczeń.

Zapis używa tej samej sparsowanej partii i zaakceptowanych wyników deduplikacji. Obrót zachowuje podgląd w pamięci. Utrata procesu wymaga nowego podglądu. Po konflikcie dopasowań aplikacja odświeża dane i resetuje potwierdzenia. Zapis odbywa się atomowo przez B2, a dotychczasowe obserwacje Room aktualizują historię i statystyki.

Testy CI używają syntetycznych plików. Zrzuty podglądu, błędu i wyniku zapisu są zbierane przez ciche testy na API 35 przy jasnym i ciemnym ustawieniu systemu. Ekran używa palety OpenMetronome, która jest ciemna w obu przypadkach.


Ekran historii umożliwia edycję opisu wpisów FIT oraz uzupełnienie podsumowania o ręcznie wskazane przedziały. Ich suma musi odpowiadać raportowanemu czasowi w granicach rozdzielczości. Podgląd prezentuje raportowane czasy i sumę odtworzonych przedziałów. Przerwanie odczytu przekazuje dostawcy SAF sygnał anulowania i próbuje zamknąć strumień w tle. Zachowanie zablokowanego dostawcy zależy od jego implementacji. Każdy odczyt ma własną referencję do strumienia. Jeśli dostawca zwróci strumień dopiero po anulowaniu, aplikacja zamknie go bez parsowania i bez wpływu na kolejny import.


## Odbiór etapu C

- **Testy automatyczne.** Instrumentacja obejmuje anulowanie systemowego selektora, obsługę wielu URI prawdziwego testowego DocumentsProvider, a także błąd otwarcia i zablokowany odczyt z testowego strumienia.
- **Odbiór lokalny.** APK DEV z commita `3bacd92c0ccaa9fc2377732b44ffe100b2522e2d` uzyskał **13 PASS, 0 FAIL, 0 BLOCKED** na izolowanym emulatorze API 35. ADB i UI Automator obsługiwały aplikację oraz rzeczywisty DocumentsUI. Sprawdzono wejście do importu, anulowanie selektora, wybór jednego i wielu dokumentów, mieszaną partię z uszkodzonym FIT, edycję zbiorczą i indywidualną, obrót, anulowanie podglądu, zapis, historię i statystyki, deduplikację, trwałość po zimnym uruchomieniu oraz prezentację strefy. Dwa poprawne pliki dały łącznie 3 min 17 s na pustej historii. Lokalny raport i zrzuty znajdują się w `.tooling/fit-c-emulator-3bacd92/`.
- **Poprawki po odbiorze lokalnym.** Szczegóły dopasowania korzystają z tych samych etykiet kategorii co historia. Karty statystyk wiążą liczbę z jednostką i zachowują skalę czcionki. Testy regresyjne sprawdzają komplet kategorii w podglądzie oraz ułożenie tekstu na wąskiej karcie przy 100% i 150%.
- **Odbiór fizyczny pozostaje otwarty.** Do wykonania są próby z DocumentsUI na telefonie, w tym wybór wielu dokumentów oraz anulowanie. Osobno pozostają próby z rzeczywistym problematycznym dostawcą, który zwraca błąd otwarcia URI, zatrzymuje odczyt lub zwraca strumień z opóźnieniem po anulowaniu.
- **Backlog.** Ręczny wybór strefy czasowej importu jest poza zakresem odbioru etapu C. Podgląd pokazuje strefę systemową i przeliczoną godzinę. Strefę statystyk można ustawić osobno.
