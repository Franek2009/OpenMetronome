# Pierwszy odbiór fizyczny syncDevDebug · kandydat lokalny

Baza przeglądu #73: e98cbc8. Zmiany lokalne e076c84 i 8436176.
Wynik dotyczy przygotowania stanowiska. Nie instalowano APK, nie uruchamiano
ADB ani połączeń w LAN użytkownika. Dawne PASS z emulatorów dotyczą
[poprzedniej wersji](SCREEN-REVIEW.md).

## Zakres i kryteria

| Próba | Wynik | Co sprawdzono |
|---|---|---|
| Kompilacja offline | PASS | assembleSyncDevDebug i assembleSyncDevDebugAndroidTest. Bez instalacji. |
| Profil APK | PASS | org.openmetronome.dev.sync.debug, kod 24, 1.3.0-rc.2-sync-experiment, podpis laboratoryjny v2 |
| Adresy IPv4 | PASS JVM | Trzy zakresy RFC1918, /25, odrzucenie nazwy DNS, nietypowych zapisów, adresów własnych, sieci, rozgłoszeniowych i spoza podsieci |
| Cofnięcie i wyłączenie po przerwaniu | PASS JVM | Dwa przypadki odzyskania oraz dwa uszkodzenia wpisu. Każda faza w oddzielnej JVM. |
| Android Network, mDNS, Android Keystore, SharedPreferences i rzeczywiste przerwanie | BLOCKED | Wymagana zgoda na instalację i test. JVM używa syntetycznego magazynu i nie otwiera kanału. |
| Optyczny QR, dwa i trzy urządzenia | BLOCKED | Oczekują na zgodę oraz zgodne urządzenia. |

Odtworzenie prób lokalnych z JDK 21 w katalogu projektu:

```sh
bash tools/sync-room/field/test.sh
./gradlew --offline -PexperimentalSync=true :app:assembleSyncDevDebug :app:assembleSyncDevDebugAndroidTest
```

Dostarczony APK ma SHA-256
`95a2e4638c0efeec586b7522ada0d4e05f51093dd2cc0d215108595ad8779a05`.
Odcisk SHA-256 certyfikatu debug
`ccb33533fc4f9062242acb9366d1a9fca317fe95eb1e0f0e9cdf25319c1903d0`.
To niezależny podpis testowy. Zachować lokalne środowisko podpisu do aktualizacji.
Pliki podpisu pozostają poza pakietem odbiorowym i Git.

## Zasady dopuszczenia

- Pierwsze stanowisko obejmuje Androida 14–16 (API 34–36). Minimalne API
  całej aplikacji pozostaje 26. Wymagany jeden prywatny adres IPv4 na domyślnym
  Wi-Fi bez VPN. Brak automatycznego przełączania na Internet, sieć komórkową,
  inny interfejs lub IPv6. To ograniczenie próby. Adres prywatny nie dowodzi izolacji.
- Po rozruchu trzeba wybrać „Włącz synchronizację”. Wyłączenie usuwa zgodę
  rozruchową. Samo włączenie nie otwiera portu. Wyszukiwanie i rejestracja
  DNS-SD używają wybranego Network. Pierwsze zgodne ogłoszenie podpowiada adres.
  Przy wielu urządzeniach uruchamiać jednego gospodarza naraz.
- Walidacja sprawdza aktualny Network, interfejs, adres, prefiks, trasę
  bez bramy oraz źródło przyjętego połączenia. Kolejne połączenie w ramach
  parowania musi pochodzić z tego samego adresu. Bramka kontroluje ścieżkę
  także podczas sesji. Piny, kontekst, grant i potwierdzenia pozostają wymagane.
- Decyzja administracyjna blokuje nowe działania. Oddzielny wykonawca zapisuje
  w noBackupFilesDir polecenie z konkretnym pinem lub wyłączenie, dodaje sumę
  integralności i wykonuje sync pliku. Zwykła ścieżka zamknięcia administracyjnego
  następuje po tym zapisie. Utrata sieci lub tło mogą zamknąć kanał wcześniej.
  Znacznik jest usuwany dopiero po trwałym wykonaniu decyzji. Przy ponownym
  otwarciu ekranu następuje idempotentne odtworzenie przed dopuszczeniem sieci.
  Uszkodzenie blokuje sieć. Nie usuwać znacznika ręcznie.
- Test JVM przerywa proces przez Runtime.halt po przygotowaniu decyzji,
  w punkcie odpowiadającym zamknięciu kanału, a następnie po pierwszym zapisie.
  Sprawdza też wyjątek zapisu, ponowienie i zachowanie drugiego grantu.
  Nie dowodzi odporności na utratę zasilania ani zapisu kliknięcia przed
  utrwaleniem zamiaru. Przed komunikatem sukcesu wynik wymaga sprawdzenia.
- Prawdziwe presety i AppData pozostają poza replikacją. Wspólny zbiór obejmuje
  50 syntetycznych identyfikatorów. Generator rozdziela pule według API 35
  i pozostałych API, więc dwa urządzenia z tej samej puli mogą niezależnie
  wybrać ten sam UUID. W teście trzech urządzeń tworzyć nowe rekordy na A14,
  a przypadek kolizji sprawdzać jawnie jako konflikt. Nie wolno automatycznie
  przekazywać zmian trzeciego autora.

## Plan po osobnej zgodzie

1. Użytkownik podłącza odblokowane A14 i A56 przez USB i autoryzuje ADB.
   Używamy uzgodnionego, odizolowanego Wi-Fi testowego bez innych klientów,
   z komunikacją bezpośrednią i multicastem. Bez zmian routera i zapory.
   Opcjonalny Lenovo dopuszczamy po sprawdzeniu wersji Androida. Jeżeli
   nie spełnia minimum stanowiska, trzecią rolę przejmuje zgodny Android
   po osobnej zgodzie. Brak trzeciego urządzenia daje BLOCKED dla tego punktu.
2. Automatycznie przypisać A/B/C po modelu i API. Każde polecenie przez
   adb -s z lokalnym identyfikatorem. Sprawdzić pakiet, sumę, certyfikat,
   podsieć i istniejącą instalację. Instalować wyłącznie powyższy APK.
   Gdy pakiet już istnieje, przerwać przy obcym podpisie lub nieznanym stanie.
   Bez odinstalowania i czyszczenia. Nie otwierać MainActivity. Użyć jawnego
   komponentu org.openmetronome.sync.experiment.SyncExperimentActivity.
3. Sterowanie przez ADB i UI Automator ograniczyć do właściwego pakietu.
   „Synchronizacja LAN” → „Włącz synchronizację” na obu urządzeniach.
   Na API 36 wymagana zgoda na urządzenia w pobliżu. Przed próbą optyczną
   przyznać uprawnienie aparatu wyłącznie skanerowi tego pakietu.
   Użytkownik ustawia aparaty naprzeciw ekranu. A14 pokazuje QR, A56
   wybiera „Znajdź w sieci” i „Połącz przez QR”. Sprawdzić też zamianę ról.
   Porównać skróty lokalnie i potwierdzić na obu urządzeniach po zgodzie.
   Nie zapisywać kodów, zaproszeń, pełnego drzewa ekranu parowania ani
   danych identyfikujących urządzenie. Gdy system chroni widok, porównanie
   i zgodę wykonać ręcznie. Bez obchodzenia FLAG_SECURE.
4. Najpierw odmówić po jednej stronie i sprawdzić brak transferu. Potem
   poprawnie sparować. A dodaje syntetyczny preset, A przyjmuje, B
   synchronizuje. Oczekiwany jeden nowy rekord i zero przy powtórzeniu.
   Sprawdzić dwukierunkową edycję i powrót po anulowaniu bez nowego parowania.
5. Sparować A–C kodem bez aparatu. Sprawdzić niezależny wybór grantu,
   brak propagacji edycji B do C przez A i brak dostępu B–C bez ich zgody.
   Cofnąć A–B po zamknięciu kanału i po restarcie wymagać odmowy A–B oraz
   sukcesu A–C. Wyłączyć globalnie na A, ponownie uruchomić i sprawdzić
   brak nasłuchu i discovery. Włączyć ręcznie i ponowić A–C bez reaktywacji B.
6. Osobno sprawdzić przerwanie procesu. W izolowanym środowisku testowym
   zatrzymać wykonanie debuggerem przy wejściu do replay po zamknięciu kanału,
   zakończyć wyłącznie proces testowy, otworzyć ekran ponownie i sprawdzić
   wykonanie właściwej decyzji oraz niezmienność drugiego grantu. Nie przypisywać
   wyniku konkretnej granicy przypadkowemu force-stop bez obserwacji punktu.
7. Zamknąć sesje, wyłączyć testową synchronizację, sprawdzić brak nasłuchu,
   zachować wyłącznie zanonimizowane liczniki i statusy. Bez testów audio.
   Żaden z punktów nie upoważnia do synchronizacji rzeczywistych danych.

## Zależności i dalsze bramki

15 grudnia 2026 zapytanie do [OSV querybatch](https://google.github.io/osv.dev/post-v1-querybatch/)
dla dokładnych wersji Maven org.bouncycastle:bcprov-jdk18on 1.87 oraz
com.google.zxing:core 3.5.3 zwróciło dwa puste wyniki. [Bouncy Castle](https://www.bouncycastle.org/download/bouncy-castle-java/)
opisuje poprawki bezpieczeństwa 1.87. [ZXing](https://github.com/zxing/zxing/security/advisories)
nie publikował ostrzeżeń w sprawdzonym widoku. Dostępne jest też
[3.5.4](https://zxing.github.io/zxing/dependency-management.html).
Nie zmieniamy zależności. Brak wpisów nie gwarantuje braku podatności.

Pozostają BLOCKED produkcyjne bramki S1b: bezpośredni LAN i DNS-SD na API 26,
ponowne przyznanie LAN na API 37, przełączenie między dwiema działającymi
sieciami i wymuszone wznowienie TLS 1.2 na Conscrypt. NO-GO dla produkcji.
