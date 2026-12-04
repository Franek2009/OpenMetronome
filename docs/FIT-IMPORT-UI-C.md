# Import plików Garmin FIT

Historia w zakresie „Cała aktywność” udostępnia wybór wielu plików przez systemowy selektor dokumentów. Import rozpoznaje zawartość FIT niezależnie od rozszerzenia i typu MIME dostawcy. Pliki pozostają u dostawcy. Aplikacja odczytuje je jednokrotnie i zachowuje w pamięci dane potrzebne do podglądu oraz zapisu. Nie zapisuje oryginałów, identyfikatorów zegarka, GPS ani danych zdrowotnych.

Jedna partia korzysta z limitów czytnika FIT. Obejmuje do 20 plików, 8 MiB na plik, 32 MiB łącznego odczytu i 100 sesji. Podgląd przechowuje maksymalnie 16 384 zrekonstruowane przedziały. Odmowa odczytu lub niepoprawny plik pojawiają się osobno na liście podglądu.

Podgląd domyślnie wybiera poprawne nowe aktywności. Kategorię i instrument można zastosować do zaznaczonych nowych aktywności albo zmienić indywidualnie. Dokładne duplikaty są pomijane. Możliwe duplikaty, zapis samego podsumowania oraz przywrócenie usuniętej aktywności wymagają świadomego wyboru. Podsumowanie pozostaje widoczne w historii poza łącznym czasem ćwiczeń.

Zapis używa tej samej sparsowanej partii i zaakceptowanych wyników deduplikacji. Obrót zachowuje podgląd w pamięci. Utrata procesu wymaga nowego podglądu. Po konflikcie dopasowań aplikacja odświeża dane i resetuje potwierdzenia. Zapis odbywa się atomowo przez B2, a dotychczasowe obserwacje Room aktualizują historię i statystyki.

Testy CI używają syntetycznych plików. Zrzuty podglądu, błędu i wyniku zapisu są zbierane przez ciche testy na API 35 przy jasnym i ciemnym ustawieniu systemu. Ekran używa palety OpenMetronome, która jest ciemna w obu przypadkach.


Ekran historii umożliwia edycję opisu wpisów FIT oraz uzupełnienie podsumowania o ręcznie wskazane przedziały. Ich suma musi odpowiadać raportowanemu czasowi w granicach rozdzielczości. Podgląd prezentuje raportowane czasy i sumę odtworzonych przedziałów. Przerwanie odczytu przekazuje dostawcy SAF sygnał anulowania i próbuje zamknąć strumień w tle. Zachowanie zablokowanego dostawcy zależy od jego implementacji. Każdy odczyt ma własną referencję do strumienia. Jeśli dostawca zwróci strumień dopiero po anulowaniu, aplikacja zamknie go bez parsowania i bez wpływu na kolejny import.


Automatyczne testy obejmują anulowanie systemowego selektora oraz wynik wieloplikowy dostarczony przez monitor instrumentacji z URI prawdziwego testowego DocumentsProvider. Ten drugi scenariusz sprawdza obsługę zwróconych URI i odczyt dostawcy. Nie stanowi automatycznego potwierdzenia zaznaczania wielu pozycji w interfejsie DocumentsUI. Błąd oraz blokada odczytu są symulowane przez testowy strumień.

Do odbioru pozostają ręczny wybór strefy czasowej oraz próby fizyczne w DocumentsUI, w tym zaznaczanie wielu dokumentów, anulowanie i reakcja na błędy lub blokadę dostawcy.
