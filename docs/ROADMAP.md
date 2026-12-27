# Roadmapa

Każdy etap kończy się weryfikacją i wspólnym przeglądem. Samo przygotowanie
plików nie oznacza przejścia testów ani ukończenia etapu.

## Aktualne wydanie stabilne — 1.4.0

[OpenMetronome 1.4.0 na Androida](https://github.com/Franek2009/OpenMetronome/releases/tag/v1.4.0)
wprowadza nową nawigację, podziałkę tempa, szybkie wpisy w Dzienniku i motywy.
[Testy podpisanych aktualizacji](https://github.com/Franek2009/OpenMetronome/actions/runs/52091233760)
z 1.3.0 i 1.4.0-rc.1 przeszły na API 26 i 35.

## Plan 1.5 — Android, iPhone i iPad

[Plan migracji i warunki wydania](MULTIPLATFORM-1.5.md) obejmują wspólny
silnik Kotlin Multiplatform, interfejs Compose Multiplatform i natywne
integracje systemowe. Zachowujemy zakres funkcji 1.4.0. Stroik i synchronizacja
pozostają poza zakresem 1.5.

## Po wydaniu 1.5.0 — F-Droid

Po zakończeniu migracji i wydaniu 1.5.0 zajmiemy się dystrybucją Androida
przez F-Droid, o ile nie pojawi się ważniejsze zadanie. Najpierw sprawdzimy
powtarzalność kompilacji APK i możliwość zachowania podpisu z GitHub Releases,
żeby obecni użytkownicy mogli aktualizować aplikację bez jej odinstalowywania.

## Historia 1.3 i 1.4

[OpenMetronome 1.3.0](https://github.com/Franek2009/OpenMetronome/releases/tag/v1.3.0)
obejmuje aktywności muzyczne, statystyki, grupowanie sesji, Widgety 2.0,
lokalny import Garmin FIT i pełne kopie v3. Usunięto wibracje metronomu.
[Raport odbioru](V1.3-VALIDATION.md) opisuje sześć aktualizacji z oficjalnych
APK i kontrolę publicznych plików.

- **1.3:** fundament danych aktywności, silnik statystyk muzycznych, grupowanie
  odtworzeń, interfejs aktywności i grupowania oraz Widgety 2.0 są na main.
  Widgety statystyk umożliwiają wybór zakresu, a skróty aktywności otwierają
  formularz wymagający potwierdzenia. [PR #48](https://github.com/Franek2009/OpenMetronome/pull/48)
  przeszedł pełne CI 7/7 na zatwierdzonym commicie.
  Interfejs przeszedł automatyczne testy i audyt zrzutów w PR #46; nie oznacza
  to zakończenia odbioru fizycznego ani gotowości całego wydania 1.3.
  [Etap A Garmin FIT](FIT-IMPORT-1.3.md) jest na main. Czytnik Kotlin
  odtwarza przedziały timera z lokalnych plików Activity. PR #49 przeszedł
  audyt i pełne CI 7/7. B1.1 dostarczył [pomiary bazowe](BACKUP-BASELINE-B1.1.md),
  a B1.2 wprowadził [strumieniowy eksport i walidację](BACKUP-STREAMING-B1.2.md)
  w publicznym formacie v3. [PR #50](https://github.com/Franek2009/OpenMetronome/pull/50)
  jest scalony po audycie i CI 7/7 na zatwierdzonym HEAD.
  B1.3 zakończył implementację [skalowalnego przywracania i odzyskiwania](BACKUP-RESTORE-B1.3.md)
  przy publicznych limitach 16/17 MiB. [PR #51](https://github.com/Franek2009/OpenMetronome/pull/51)
  scalono po audycie, CI 7/7 i 622/622 testach emulatorowych.
  [Kwalifikacja B1.4](BACKUP-CAPACITY-B1.4.md) potwierdziła pełny
  round-trip dwóch profili 100 tys. odtworzeń na obu API w obwiedni
  eksperymentalnej. Rekomendacja utrzymuje limity 16/17 MiB przed 1.3.
  Kontrola pojemności na żądanie pozostaje osobnym zadaniem. Poprawkę
  komunikatu o limicie eksportu [P2 #58](https://github.com/Franek2009/OpenMetronome/issues/58)
  zamknięto po scaleniu i pełnym CI na main.
  [Optymalizacja Statystyk Metronomu](STATISTICS-PERFORMANCE-1.3.md)
  zamknęła P1 przed RC. [PR #59](https://github.com/Franek2009/OpenMetronome/pull/59)
  jest na main po akceptacji i CI 7/7. Przy 100 tys. odtworzeń na obu API
  lokalna regresja potwierdziła trwały zapis i gotowość do Startu po Stop
  w Analizie w czasie poniżej 1 s. Kwalifikacja FIT potwierdziła limity, anulowanie
  i atomowość zapisu. Optymalizacja dekodera FIT zostaje w backlogu.
  [B2](FIT-PERSISTENCE-B2.md) zakończono. [PR #52](https://github.com/Franek2009/OpenMetronome/pull/52)
  dostarczył migrację Room, trwałą deduplikację FIT i backup metadanych.
  Zatwierdzony HEAD przeszedł CI 7/7 oraz 12/12 aktualizacji APK z dziennikami v1–v3.
  [Etap C](FIT-IMPORT-UI-C.md) zakończył integrację lokalnego importu.
  [PR #56](https://github.com/Franek2009/OpenMetronome/pull/56) domyka poprawkę
  P1 zgodności z Garmin Forerunner 55. Użytkownik zaakceptował końcowy odbiór
  rzeczywistych plików na Samsungu A14 (11 PASS, 0 FAIL, 0 BLOCKED).
  Ręczny wybór strefy importu i próby problematycznych dostawców na
  fizycznym telefonie pozostają otwarte. Automatyczna synchronizacja jest
  osobnym tematem.
  W 1.3.0 usunięto wibracje metronomu. Wyniki wcześniejszych prób na
  Samsungu A14 zachowano w [raporcie RC2](V1.3-RC2-VALIDATION.md).
- **1.3.1:** zaplanowano diagnostykę sporadycznego przekroczenia czasu testu
  `statisticsWidgetInstancesOpenTheirOwnScope` i automatyzację aktualizacji z RC2.
  Po wydaniu 1.3.0 można równolegle rozpocząć audyt ergonomii i projekt UI.
- **1.4:** nowa nawigacja, podziałka tempa, szybki wpis w Dzienniku oraz
  motywy z wyborem dnia i nocy. [Zakres 1.4.0](releases/1.4.0.md).
- **Osobny prototyp:** opcjonalna synchronizacja local-first pozostaje poza
  wydaniem 1.4.0.

Planowane funkcje nie są deklaracją ich implementacji ani terminu wydania.
Parametry fizycznego audio pozostają oddzielone od testów oprogramowania;
aktualny zakres odbioru opisuje [M6](M6-ACCEPTANCE.md).

Poniżej historyczne etapy; ich otwarte bramki nie zastępują aktualnego
udokumentowanego zakresu manualnego odbioru.

| Etap | Zakres | Kryterium odbioru |
| --- | --- | --- |
| M0 — Fundament | Narzędzia, jeden moduł Android, Compose, modele, testy, dokumentacja, CI | Testy JVM i Lint przechodzą, oba debug APK się budują, ekran działa na urządzeniu |
| M1 — Metronom | Scheduler w ramkach audio, PCM, AudioTrack, BPM, metrum, akcenty i start/stop | Brak narastającego dryfu harmonogramu, poprawne akcenty i zmiany BPM na granicy taktu, powtarzalny start/stop, jawne błędy audio |
| M2 — Trening pulsu | Niezależne losowe wyciszenia i cykle taktów słyszalnych/ciszy | Scenariusze 0%, 50%, 100%; poprawne cykle, zegar działa podczas ciszy |
| M3 — Android | Odtwarzanie w tle, powiadomienie, audio focus, wizualny puls i opcjonalne wibracje | Odtwarzanie po blokadzie ekranu, stop z powiadomienia, poprawny cykl życia i obsługa przerwań |
| M4 — Zaawansowany trening | Narastające wyciszenia, zwiększanie i zmniejszanie tempa, podziały rytmiczne i własne akcenty | Np. +10 p.p. wyciszeń/min oraz 60→120 BPM o 5 co 4 takty; jawne rozdzielenie pulsu i podziałów |
| M5 — Dane | DataStore, Room, presety, sesje i dzienne/tygodniowe zestawienia | Lokalny zapis i przywracanie konfiguracji, poprawny czas ćwiczenia i agregacje |
| M6 — Stabilizacja | Pomiary audio, długie sesje, optymalizacja i wydanie 1.0 | Weryfikacja na obu urządzeniach, stabilność BPM i praca bez usług Google, udokumentowane ograniczenia |

## Stan pakietu M2–M5

Zaimplementowano trening ciszy, usługę mediaPlayback, wizualizację i opcjonalne
wibracje, progresję, rampy, podziały/akcenty oraz lokalne dane. W 6/8 BPM
nadal oznacza ósemki, sześć głównych pulsów na takt. Nie ma automatycznego
odtwarzania po ponownym uruchomieniu aplikacji.

Wyniki oraz otwarte próby: [weryfikacja M2–M5](M2-M5-VALIDATION.md).
Kod i testy lokalne nie oznaczają odbioru sprzętowego. Otwarte problemy UI M1,
próby blokady, foreground service i sesja 30-minutowa wymagają osobnego odbioru.
Zatwierdzono przygotowanie odbioru M6, bez nowych funkcji i bez deklaracji
gotowości wydania 1.0. [Checklista odbioru M6](M6-ACCEPTANCE.md).
Plan i przebieg: [implementacja pakietu](IMPLEMENTATION-M2-M5.md).
Użytkownik potwierdził podstawowy odsłuch: dźwięk działa. W tamtym historycznym przebiegu pełny odbiór audio,
praca po blokadzie i długi test pozostawały otwarte; bieżące potwierdzenia są wyżej. Zgoda na automatyczne audio
oraz osobno wibracje pozostaje wymagana. [Cicha stabilizacja](QUIET-STABILIZATION.md).
Domyślne testy urządzeniowe nie mogą uruchamiać dźwięku ani wibracji.
Na Samsungu zaliczono pełny dostępny cichy zestaw: 14 testów, w tym 7 UI;
4 testy audio pominięte zgodnie z ograniczeniem. Nie jest to odbiór audio.
Następnie, po osobnej zgodzie, zaliczono dwa krótkie testy z dźwiękiem:
5 cykli Start/Stop oraz obrót/krótkie tło. Bez błędów i pominięć, 9,311 s.
Nie zastępuje to długiej sesji z blokadą, pomiarów ani odbioru na Lenovo.
Historyczny raport fundamentu: [weryfikacja M0](M0-VALIDATION.md).

## Pakiet 0.6 — domknięcie podstaw

Tap tempo, niezależna głośność PCM i trzy syntetyczne barwy; zapis w ustawieniach
i presetach z zachowaniem konfiguracji wersji 1 i schematu Room 1.
Weryfikacja: [raport 0.6](V0.6-VALIDATION.md).
Zaliczono 75 testów JVM, 16 cichych testów Samsunga, Lint bez błędów (4
ostrzeżenia); oba APK zbudowane i zainstalowane bez kasowania danych.
4 testy audio pominięto; odbiór nowych barw pozostaje otwarty.
Test 30-minutowy użytkownik odłożył do własnego użytkowania. Nie jest zaliczony
i nie będzie uruchamiany automatycznie; nie blokuje wersji rozwojowej.
Nowe funkcje nie oznaczają ukończenia M6 ani wydania 1.0.

## Pakiet 0.6.1 — wygoda i diagnostyka

Stały Start/Stop na wszystkich zakładkach, lokalna migawka diagnostyczna kopiowana
wyłącznie na żądanie, skrypt cichej weryfikacji i regresja trwałości plikowej bazy
Room. Bez zmian zegara, formatu ustawień ani migracji. Wyniki:
[raport 0.6.1](V0.6.1-VALIDATION.md). Nie oznacza ukończenia M6.
Lokalnie zaliczono 79 JVM, 7 scenariuszy parsera, Lint bez błędów i oba APK.
Samsung SM-A145R z Androidem 15 zaktualizowany bez kasowania danych:
21 cichych testów zaliczonych, 4 audio pominięte, zero błędów i innych pominięć.
Nie uruchamiano dźwięku ani wibracji; odbiór sprzętowy pozostaje oddzielny.

## Pakiet 0.7 — panel ćwiczeń

Ciemny grafitowo-zielony interfejs na podstawie referencji Metronome Beats,
osobne Ustawienia, Presety z paska, główny ekran z treningiem i układ od 600 dp.
Lampki edytują akcent/ciszę całego pulsu, BPM ma ±1/±5 i edycję liczbową.
Poprawione zaokrąglanie suwaka wyciszeń oraz dokładne ±1%.
Eksport całej historii sesji do lokalnego CSV przez systemowy wybór pliku.
Kodek nadal w wersji 1 z opcjonalnym `beatAccents`; bez migracji Room.
Aktualne wyniki: [raport 0.7](V0.7-VALIDATION.md).
93 JVM PASS, Lint 0/0 w offline, oba APK zbudowane i zainstalowane na Lenovo.
Lenovo po odblokowaniu: 26 cichych testów PASS, 4 audio pominięte,
zero innych pominięć i błędów. Oceniono zrzut UI, poprawiono paletę zaznaczeń,
sprawdzono otwarcie/anulowanie systemowego okna CSV. Testy mają tymczasowe
podtrzymanie ekranu po sprawdzeniu odblokowania; bez zmian ustawień systemu.
Nie zamyka to odbioru M6 ani otwartych testów sprzętowego audio.

## Pakiet 0.7.1 — adaptacyjny tablet i telefon

Cztery układy zależne od okna: telefon pion/poziom, tablet pion/poziom.
Większy instrument i rozwinięty trening na tablecie, kompaktowy nagłówek
telefonu w poziomie. Edycja BPM zachowuje szkic przy klawiaturze i obrocie.
98 JVM, Lint 0/0, parser 7/7, oba APK podpisane i zainstalowane bez kasowania
danych. Samsung i Lenovo: po 28 cichych PASS, 5 audio pominiętych, zero błędów
i innych pominięć. Zrzuty ocenione w obu orientacjach. W kontynuacji nie
uruchamiano audio ani wibracji. Historyczne krótkie audio i otwarte ograniczenia
są oddzielone w [raporcie 0.7.1](V0.7.1-VALIDATION.md). Nie zamyka M6.

## Pakiet 0.8 — publikacja beta

Przygotowane publiczne źródła MIT na GitHubie, krótszy pasek bez nazwy,
README dla użytkowników, stały klucz wydawniczy i ręczny proces tworzący
draft prerelease. Bez sklepów, nowego silnika ani deklaracji M6/1.0.
98 JVM i po 29 cichych testów Samsunga/Lenovo PASS, po 5 audio pominiętych.
Lokalnie offline Lint debug/release 0/0; zdalnie brak błędów i po 3 ostrzeżenia
o nowszych zależnościach. CI i proces wydawniczy zielone, podpisany APK przeszedł
cichą próbę świeżego emulatora API 35 oraz ponowną instalację z zachowaniem BPM.
Po potwierdzeniu kopii klucza przez użytkownika beta została opublikowana
2026-10-20. Publiczny APK jest tym samym sprawdzonym plikiem z draftu.
Stan: [raport 0.8](V0.8-VALIDATION.md).

## Pakiet 0.9 — głośność i barwy, draft do odsłuchu

Głośniej domyślnie bez osobnego trybu; szczyty PCM około 89% zakresu.
Osiem własnych barw z wariantami akcentowanymi, bez cudzych sampli i migracji
Room. 104 JVM PASS, lokalnie offline Lint debug/release 0/0, oba warianty
i instrumentacja zbudowane. Poziom starych barw cyfrowo wzrósł o 10,177–14,065 dB;
nie jest to pomiar fizycznego wyjścia. CI i proces wydania zielone, emulator
zaliczył 30 cichych testów z 5 pominięciami audio oraz osobną próbę instalacji
podpisanego APK. Nowa beta pozostaje niepublicznym draftem do ręcznego odsłuchu
Lenovo podczas grania. Po podłączeniu zaktualizowano oba urządzenia do 0.9:
Samsung zaliczył 30 cichych testów, Lenovo początkowo 29 z jednym błędem
asercji wyboru metrum. Osobna powtórka przypadku oraz pełna powtórka Lenovo
(30 PASS) przeszły bez zmian w kodzie. Na każdym pominięto 5 prób audio;
przyczyna sporadycznego błędu Lenovo pozostaje do wyjaśnienia.
[Raport 0.9](V0.9-VALIDATION.md).

## Pakiet 0.10 — laboratorium 20 nowych barw

20 numerowanych barw eksperymentalnych (28 łącznie), niezależna synteza,
przewijany wybór bez automatycznego odsłuchu. Dotychczasowy bank zachowany;
domyślny dźwięk i scheduler bez zmian. Bez publikacji nowego wydania.
108 JVM PASS, Lint debug/release bez uwag. Samsung: 31 cichych PASS i 5
pominięć audio. APK zaktualizowano także na Lenovo, lecz raport cichych
testów pozostaje nieodebrany z powodu zrywania USB; nie liczymy go jako PASS.
Selekcja zwycięzców dopiero po ręcznym odsłuchu użytkownika podczas grania.
[Katalog](SOUND-LAB.md), [weryfikacja](V0.10-VALIDATION.md).

## Pakiet 0.11 — rodzina wybranego 06

Użytkownik wybrał 06 jako bazę następnej serii. Dodano 15 krewnych o numerach
21–35, oddzielny wybór ze wzorcem 06 oraz eksport porównawczy PCM.
Oryginalny 06 i wcześniejsze numery niezmienione; bez usuwania presetów
i publikacji wydania. Selekcja nowych wariantów po odsłuchu użytkownika.
110 JVM PASS, Lint debug/release bez uwag. Samsung zaktualizowany do 0.11:
32 ciche PASS, 5 pominięć audio, bez innych pominięć/błędów. Lenovo nie było
podłączone; jego aktualizacja i weryfikacja 0.11 pozostają otwarte.
[Raport](V0.11-VALIDATION.md), [katalog](SOUND-LAB.md).

## Pakiet 0.12 — bank docelowy i własne sample

Wybrane sześć barw rodziny 06 pod zwykłymi nazwami zamiast list eksperymentalnych.
Własna biblioteka WAV/MP3/OGG: przygotowanie kliku do 40 ms, akcent, zapis
lokalny, nazwy i chronione usuwanie. Stare identyfikatory i presety zachowane;
Room 1→2 dodaje tylko metadane sampli. Domyślnie Pełny dla nowych ustawień.
119 JVM PASS, Lint debug/release bez uwag. Samsung: 38 cichych PASS i 6
pominiętych prób audio; osobno 4 krótkie testy audio PASS (27,790 s), bez
wibracji. Migracja Android Room, kodeki i UI zaliczone na Samsungu.
Lenovo: brak pełnego odbioru po utracie USB; nie deklarujemy jego PASS.
Opublikowano [betę 0.12](https://github.com/Franek2009/OpenMetronome/releases/tag/v0.12.0-beta.1)
po zaliczeniu CI, obu emulatorów, podpisu oraz kontroli pobranych plików.
[Instrukcja](CUSTOM-SAMPLES.md), [weryfikacja](V0.12-VALIDATION.md).

## Pakiet 0.13 — statystyki i kopie zapasowe

0.13.0-beta.1 opublikowano 2026-10-30: wykresy, serie i wersjonowane kopie
`.ombak`. Zaliczone: 124 JVM, ciche zestawy Samsung/Lenovo po 38 PASS i 6
pominięć audio oraz CI, emulator i smoke podpisanego wydania. Instrumentacja
fizycznych urządzeń używała osobnej kopii validation z powodu innego podpisu
instalacji debug. [Raport 0.13](V0.13-VALIDATION.md).

0.13.0-beta.2 opublikowano 2026-10-30: zabezpieczenie eksportu i cofanie
obsługiwanych błędów przywracania, testy trwałości i systemowego pickera.
131 JVM, Samsung i lokalny/emulator wydawniczy po 53 ciche PASS i 6 pominięć
audio, CI, podpis i smoke PASS. Odbiór Lenovo pominięto na polecenie użytkownika;
wcześniejsza nieudana instrumentacja tabletu nie jest PASS.
[Raport beta.2](V0.13-BETA2-VALIDATION.md).
To nie zamyka odbioru audio, M6 ani gotowości 1.0; brak gwarancji odzyskiwania
po przerwaniu procesu lub utracie zasilania.

## Pakiet 0.13.0-beta.3 — odzyskiwanie i zgodność

Dziennik przywracania wybiera kompletny poprzedni albo zatwierdzony nowy
zestaw przed odblokowaniem Start i edycji. Testy zabijają oddzielny proces
na izolowanych danych, także podczas odzyskiwania. Format `.ombak` v1
oraz schemat Room 2 pozostają bez zmian.

CI rozszerzone o ciche testy i aktualizację beta.2→kandydat na API 26 i 35.
Szczegóły oraz aktualny stan walidacji: [raport beta.3](V0.13-BETA3-VALIDATION.md),
[protokół odzyskiwania](RESTORE-RECOVERY.md). [Beta.3 opublikowana](https://github.com/Franek2009/OpenMetronome/releases/tag/v0.13.0-beta.3);
nie zamyka M6, długich sesji ani odbioru audio. Zabicie procesu nie zastępuje
sprzętowego testu odcięcia zasilania.

## Urządzenia testowe

- Samsung SM-A145R, Android 15 / API 35: dotychczasowy telefon testowy.
- Samsung Galaxy A56 5G: główny telefon; użytkownik potwierdził zachowanie danych
  przy aktualizacji oficjalna beta.3→RC1; później potwierdził wybrane próby RC2,
  opisane w [M6](M6-ACCEPTANCE.md).
- Lenovo TB-X505F: podłączone urządzenie raportuje TrebleDroid_vanilla,
  Android 13 / API 33; pakietu Google Play Services nie wykryto. Wstępnie
  wskazany LineageOS 20 nie jest potwierdzoną nazwą aktualnego obrazu systemu.

Przy testach zapisywać model, wersję Androida, wersję aplikacji i warunki
pomiaru. W późniejszych etapach odróżniać testy PCM/WAV od pomiaru fizycznego
wyjścia audio.
