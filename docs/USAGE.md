# Działanie aplikacji

## Wygląd i dane w 1.4

W **Więcej → Motywy** wybierz paletę lub utwórz własną. W zakładce **Tryb**
włącz „Zgodnie z systemem”, przypisz palety do dnia i nocy i dotknij „Zastosuj”.
Kolor pulsu obowiązuje również na pełnym ekranie. Aplikacja może dostosować
kontrast wyświetlanych kolorów, zachowując oryginalne wartości w pliku motywu.

Kopia `.ombak` nie zawiera własnych motywów ani wyboru palet dzień/noc.
Eksport JSON w opcjach motywu zapisuje jedną paletę. Aby przenieść wygląd,
wyeksportuj każdy własny motyw osobno i po imporcie ponownie przypisz palety.

## Ćwiczenia i statystyki

[Ćwiczenie i pełny ekran](PRACTICE-1.1.md) opisuje procenty, odliczanie,
zmianę tempa od pulsu oraz metra/grupy. [Statystyki 2.0](STATISTICS-2.md)
wyjaśniają progi, historię konfiguracji i zgodność kopii v1/v2.
[DEV](DEV-TRACE-EXPORT.md) ma osobny pakiet i lokalne raporty ZIP.
Przywracanie i eksport są dostępne w Dzienniku. Pozycje niżej pokazują
również funkcje znane ze stabilnego 1.0.0.


Dotknięcie BPM otwiera edycję liczbową; przyciski zmieniają tempo o ±1/±5.
Lampki przełączają zwykły puls → akcent → cisza. Akcent początkowy domyślnie
przechodzi najpierw w ciszę. Cisza lampki obejmuje wszystkie podziały pulsu;
akcent dotyczy jego pierwszego podziału, o ile ten nie jest wyciszony.
Przy zmianie metrum wspólne pozycje wzoru zostają, nowe są zwykłe.
Stare presety i ustawienia bez wzoru zachowują wcześniejsze zachowanie.
Suwak wyciszeń zaokrągla, zamiast obcinać ułamki; przyciski ±1% pozwalają
wybrać dokładnie każdą wartość, w tym zgłoszone 40%.

Zatrzymaj metronom i poczekaj na zapis sesji. Na Androidzie wybierz
**Dziennik → Eksportuj CSV**. Na iPhonie i iPadzie w wersji eksperymentalnej
wybierz **Dziennik → Metronom → Historia → Eksportuj CSV**.
Wskaż miejsce zapisu w systemowym oknie. Eksport obejmuje wszystkie
sesje metronomu niezależnie od filtrów. Pomija wpisy ręczne i aktywności FIT.

Plik ma kodowanie UTF-8 z BOM i separator średnik. Każdy wiersz zawiera ID,
czas rozpoczęcia i ostatniego zapisu, strefę czasową, czas trwania w ms, status,
początkowe BPM, metrum, procent tempa, wynikowe BPM i stan historii konfiguracji.
Jeśli początkowa konfiguracja jest nieczytelna, pola tempa i metrum pozostają
puste. CSV służy do analizy i nie zawiera pełnej historii zmian tempa.
Po błędzie zapisu sprawdź kompletność pliku wyjściowego. Dane aplikacji
pozostają bez zmian.

Na iPhonie i iPadzie w wersji eksperymentalnej zatrzymaj metronom i wybierz
**Dziennik → Metronom → Historia → Kopia zapasowa**.
Aby zapisać kopię, wybierz **Zapisz kopię** i wskaż miejsce w Plikach.
Kopia `.ombak` v3 obejmuje ustawienia metronomu i dziennika, presety, wszystkie
sesje, korekty grup, wpisy ręczne, dane zaimportowane z FIT i własne sample.
Filtry historii nie ograniczają kopii. Jeśli plik sampla jest uszkodzony lub
brakuje danych sesji, aplikacja przerwie eksport. Kopia zawiera prywatne dane
i nie jest szyfrowana.

Przed przywracaniem zapisz bieżące dane w osobnej kopii. Wybierz **Przywróć
kopię**, wskaż plik i sprawdź liczbę zapisanych elementów. **Zastąp dane**
wymienia ustawienia metronomu, presety, dziennik i sample. Wpisy spoza kopii
znikną z widoku, również przy wczytaniu v1 lub v2 bez wpisów ręcznych, FIT
i korekt grup. Motywy i wybór dzień/noc pozostaną bez zmian. Anulowanie albo
błąd odczytu lub zapisu pozostawia aktywne dane bez zmian. iOS odrzuca całą
kopię, gdy nie może zachować wpisu, np. przy braku pochodzenia FIT.
Potrzebne jest miejsce na dodatkowy zestaw danych. Wersja eksperymentalna
zachowuje poprzednie pliki w pamięci aplikacji.

Na Androidzie **Dziennik → Kopia zapasowa** zapisuje plik `.ombak` z ustawieniami,
presetami, całą historią i własnymi samplami. Eksport i przywracanie wymagają
ręcznego Stop oraz zakończenia zapisu sesji i innych operacji. Podczas backupu
Start i zmiany danych są blokowane. Kopie v1 z 0.13.0-beta.1 pozostają obsługiwane.

„Przywróć kopię” otwiera systemowy wybór pliku, następnie prosi o potwierdzenie
zastąpienia bieżących danych. Obrót ekranu zachowuje potwierdzenie. Dopiero po
potwierdzeniu aplikacja sprawdza całe archiwum i rozpoczyna podmianę. Anulowanie
wyboru lub potwierdzenia niczego nie zmienia. Przed przywracaniem warto zapisać
aktualną kopię. Sukces oznacza zapis bazy, ustawień, sampli i zastosowanie
konfiguracji; nie uruchamia dźwięku.

Obsługiwany błąd przywracania cofa zmiany. Jeżeli samo cofnięcie zawiedzie,
komunikat ostrzega o możliwym niepełnym stanie i aplikacja blokuje dalsze zmiany
oraz Start w bieżącym procesie. Zachowuje prywatne materiały odzyskiwania;
nie usuwaj danych aplikacji ani jej nie odinstalowuj. Nie obiecujemy automatycznej
naprawy po ponownym uruchomieniu. Kopia nie jest szyfrowana; przechowuj ją
w miejscu odpowiednim dla prywatnej historii ćwiczeń.

Błąd eksportu może pozostawić niepełny plik docelowy, ale nie zmienia danych
aplikacji. Limit kopii to 16 MiB po rozpakowaniu, maksymalnie 32 sample oraz
100 000 rekordów każdej listy. Eksport stosuje te same wymagania co import.
Od 0.13.0-beta.3 przywracanie zapisuje trwały dziennik przed podmianą danych.
Po przerwaniu procesu aplikacja przy następnym uruchomieniu odtworzy cały
poprzedni zestaw albo dokończy zatwierdzony import. Start i edycja czekają
na zakończenie odzyskiwania. Nieczytelny dziennik pozostaje zachowany i blokuje
pracę. Testowano wymuszone zakończenia procesu; nie przeprowadzano fizycznego
odcięcia zasilania. Mechanizm opiera się na trwałości zapisów systemu i nośnika;
nie naprawia uszkodzeń sprzętowych. Starsza beta.2 nie tworzyła dziennika.
[Szczegóły i ograniczenia](RESTORE-RECOVERY.md).

Weryfikacja i ograniczenia: [raport 0.13](V0.13-VALIDATION.md).

Metronom odtwarza generowany strumień PCM. Ekran pozwala ustawić tempo **20–300 BPM**,
metrum **2/4, 3/4, 4/4 lub 6/8** i akcent pierwszej miary. Domyślne ustawienia:
**120 BPM, 4/4, akcent włączony**. Interfejs jest po polsku i obsługuje
zmianę orientacji.

Start rozpoczyna nowy takt, Stop natychmiast zatrzymuje odtwarzanie. Zmiany
tempa, metrum i akcentu podczas grania wchodzą razem na początku następnego
jeszcze niewyrenderowanego taktu; ostatni wybór wygrywa. W 2/4, 3/4 i 4/4
BPM oznacza ćwierćnuty, w **6/8 — ósemki, sześć kliknięć na takt**.
Akcent ma wyższy ton. „Tap tempo” wyznacza BPM z mediany do czterech ostatnich
odstępów stuknięć, bez uruchamiania odtwarzania. Pierwszy tap zaczyna pomiar,
odstęp poza zakresem 20–300 BPM rozpoczyna go na nowo, a powtórzenia poniżej
100 ms są ignorowane. Poprawny wynik wyłącza rampę tak jak ręczne BPM.
Opuszczenie ekranu metronomu resetuje pomiar, ale nie wybrane tempo.

Start/Stop jest w stałym pasku poza przewijanymi ustawieniami, również na
ekranach Presety, Dziennik i Więcej. Więcej → „Informacje” otwiera lokalną migawkę diagnostyki:
wersję, model telefonu, Android, bieżącą konfigurację, stan/błąd silnika i dostępne
liczniki audio. Raport nie zawiera numeru seryjnego, nazw presetów ani historii.
Nie jest zapisywany w logu ani wysyłany automatycznie; „Kopiuj raport” kopiuje
go do systemowego schowka na wyraźne żądanie użytkownika. Dane to migawka
renderera, nie pomiar rzeczywistego wyjścia głośnika.

Sekcja „Dźwięk” daje niezależną głośność aplikacji 0–100%. W 0.9 dostępne są
„Klasyczny”, „Drewniany”, „Krótki”, „Woodblock”, „Rimshot”, „Cowbell”,
„Klaśnięcie” i „Puls elektroniczny”. Publiczna 0.8 ma tylko pierwsze trzy.
W wersji 0.12 jeden wybór „Brzmienie” zawiera Pełny, Niski, Jasny,
Wysoki, Krótki i Długi oraz własne sample. Dawne numery i eksperymenty
zniknęły z listy; wcześniejsze konfiguracje nadal zachowują swoje brzmienia
archiwalne. Nowe ustawienia używają Pełnego (dawne 06).
„Importuj sample” przygotowuje WAV/MP3/OGG jako klik do 40 ms, bez odsłuchu.
Import wymaga zatrzymania metronomu. [Import i biblioteka](CUSTOM-SAMPLES.md).
Przyciski telefonu nadal regulują
systemowe multimedia. Zmiana głośności dotyczy kolejnych renderowanych próbek,
z przejściem około 5 ms; wcześniej zbuforowane audio nie jest cofane.
Barwa zmienia się od następnego jeszcze niewyrenderowanego taktu.
0% nie zatrzymuje zegara, treningu ani zapisu sesji. Od 0.9 kliki są głośniejsze
domyślnie, także w istniejących presetach: nie ma osobnego trybu wzmocnienia.
Zacznij pierwszy odsłuch od niższej głośności. Wybór barwy przy zatrzymanym
metronomie nie uruchamia dźwięku. Barwy wbudowane są syntetyczne; własne pliki
są kopiowane do prywatnej biblioteki aplikacji.
Głośność i barwa są zapisywane również w presetach; stare konfiguracje
otrzymują swoje wcześniejsze wartości domyślne. W 0.12 migracja Room 1→2
dodaje metadane sampli bez kasowania dotychczasowych tabel.

Właścicielem sesji jest usługa `mediaPlayback`: Home, obrót i blokada nie
powinny przerywać ćwiczenia. Zatrzymanie z aplikacji lub powiadomienia kończy
sesję. Utrata audio focus i odłączenie słuchawek zatrzymują ją bez wznowienia.
Nie ma automatycznego odtwarzania po uruchomieniu aplikacji ani telefonu.

Sekcja „Trening pulsu” udostępnia losowe wyciszenia 0–100%, cykle taktów
słyszalnych/ciszy, progresję wyciszeń, rampy tempa i podziały 1×/2×/3×/4×
oraz punktowany 3:1. Akcenty/pominięcia podziałów edytuje się przyciskami.
Losowe wyciszenie dotyczy całego pulsu razem z jego podziałami. Oba rodzaje
ciszy można łączyć. Zmiana programu resetuje jego postęp na granicy taktu;
ręczna zmiana BPM wyłącza rampę tempa. Nowy Start resetuje cały trening.

Wizualizacja głównego pulsu działa również podczas treningowej ciszy.
Sygnalizacja podąża za licznikiem odtworzonych ramek. Od wersji 1.3.0
metronom nie wibruje. Dawna opcja wibracji w presetach i kopiach jest pomijana.

DataStore przechowuje ostatnie ustawienia. Ekran „Presety” zapisuje, wczytuje,
zmienia nazwy i usuwa konfiguracje (po potwierdzeniu). „Dziennik” pokazuje
karty podsumowania, serie ćwiczeń, wykres 7/30 dni lub 12 tygodni, historię
i zestawienia tygodniowe. Dane są lokalne
w Room; planowana cisza liczy się jako ćwiczenie. Checkpoint co 5 s ogranicza
utratę czasu przy przerwaniu procesu; błędy dysku mogą uniemożliwić zapis.

**To nie jest wydanie 1.0.** Test 30-minutowy został na życzenie użytkownika
odłożony do własnego użytkowania — nie jest zaliczony, ale nie blokuje wersji dev.
Odbiór sprzętowy nowych barw pozostaje osobny. Aktualne wyniki:
[raport 0.8](V0.8-VALIDATION.md); wcześniejsze wyniki:
[historia M2–M5](M2-M5-VALIDATION.md).


## Widgety w eksperymentalnej wersji na iPhone’a i iPada

„Dodaj aktywność” otwiera pusty formularz dziennika. Od iOS 17 możesz też
skonfigurować „Szablon aktywności” albo cztery „Skróty aktywności”. W edycji
widgetu wybierz rodzaj, instrument i czas od 1 do 10080 minut. Sprawdź dane
w formularzu i wybierz **Zapisz**. Anulowanie pozostawia dziennik bez zmian.

Od iOS 17 „Mini Metronom” i „Sterowanie metronomem” otwierają aplikację,
żeby wykonać polecenie. Przyciski **Start** i **Stop** są osobne. Zmiana
tempa o 1 BPM wyłącza rampę. Zmiana procentu zachowuje tempo bazowe.
Pełny ekran blokuje sterowanie z widgetu z wyjątkiem **Stop**.

W „Statystykach ćwiczeń” wybierz metronom albo całą aktywność. Dotknięcie
otwiera podsumowanie w wybranym zakresie. Odświeżanie zależy od systemu.
Widgety pokazują ostatnie dane przekazane przez aplikację. Jeśli są nieaktualne,
otwórz aplikację. Komunikat o braku dostępu do danych może oznaczać, że
aplikacja i rozszerzenie nie dostały wspólnej grupy przy podpisywaniu.

## Objaśnienia przeniesione z ekranów aplikacji

Na ekranach pozostają wartości, statusy, błędy i ostrzeżenia operacji.
Stałe instrukcje są tutaj zamiast pod każdym przyciskiem:

- Tap tempo: stuknij co najmniej dwa razy w rytmie pulsu.
- Lampki przełączają zwykły puls → akcent → cisza.
- Metronom może działać przy zablokowanym ekranie; zatrzymasz go przyciskiem
  Stop lub z powiadomienia.
- Odliczanie nie zwiększa czasu praktyki; jego zmiana dotyczy następnego Start.
- Wybór barwy nie odtwarza dźwięku. Zmiana podczas grania następuje od taktu.
  Głośność zmienia się płynnie; przyciski telefonu sterują głośnością systemową.
  Kliki są głośniejsze niż przed 0.9, więc zaczynaj odsłuch od niższej głośności.
- Import przyjmuje WAV/MP3/OGG do 10 MiB i 10 s, usuwa początkową ciszę,
  skraca klik do 40 ms i tworzy wyższy akcent. Oryginał pozostaje bez zmian.
- Dzisiaj korzysta z zapisów sesji, odświeżanych około co 5 s. Krótkie sesje
  pozostają w historii. Daty sesji zachowują zapisaną strefę czasową.
- Progi przeliczają istniejącą historię bez usuwania sesji. Brak przebiegu
  starszej lub niekompletnej sesji nie jest zerowym czasem ćwiczeń.
- Analiza treningu mierzy czas używania konfiguracji, nie faktyczną długość
  ciszy, jakość gry ani fizyczną precyzję audio.
- CSV służy do analizy; `.ombak` zawiera ustawienia, presety, historię i własne
  sample. Planowana cisza liczy się jako ćwiczenie. Checkpoint co około 5 s
  nie gwarantuje zachowania ostatnich sekund przy awarii lub błędzie dysku.
- Aplikacja działa offline, bez reklam i kont.
