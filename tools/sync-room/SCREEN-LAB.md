# Synchronizacja w syncDevDebug

Poniższa procedura dotyczy izolowanych emulatorów API 35 i 36.
[Osobny plan prób fizycznych](FIELD-READINESS.md) wymaga osobnej zgody. Aplikacja zawiera ekran
„Synchronizacja LAN” dostępny z aktywności eksperymentu, kod DNS-SD, J-PAKE, QR,
mTLS i replikację. Instrumentacja operuje na elementach ekranu. Do projektu
produkcyjnego nie dodano uprawnień, zależności ani podłączenia danych.

[Ponowny odbiór funkcjonalny](SCREEN-REVIEW.md)

## Granice zaufania

- Uruchomienie wymaga prywatnej przestrzeni sieciowej hosta z samym lo, osobnego ADB
  i dwóch świeżych AVD. Instrumentacja włącza zgodę na ekranie na jeden rozruch.
  Kontrola Wi-Fi i podsieci nie dowodzi izolacji hosta.
- Adresy stanowiska to 10.0.2.16 i 10.0.2.17. Odkrycie usługi jedynie wypełnia
  adres. Można go wpisać ręcznie. Porty, profil kryptograficzny i rozmiary ramek
  pozostają ograniczone. Każda sesja wymaga jawnego uruchomienia po obu stronach.
- Kod jest sześciocyfrowy. Alternatywny QR zawiera prefiks OMDEV1 i Base64URL
  z 16 bajtami sid, 32 bajtami skrótu SPKI gospodarza i 32 bajtami losowego sekretu.
  ZXing Core 3.5.3 (Apache 2.0) koduje i odczytuje obraz tylko w wariancie eksperymentalnym.
  W testach dwa prywatne FIFO zastępują optyczny kanał odczytu. Aktualny wariant zawiera dodatkowo skaner z podglądem.
  Ekran jest chroniony przez FLAG_SECURE. Oba urządzenia potwierdzają skrót kontekstu.
- Operacje danych używają pary pinów, bieżącej zgody i nowego mTLS. Każdy kierunek
  zatwierdza własny FINISH w Room. Zerwanie pomiędzy kierunkami może pozostawić
  pierwszy z nich zatwierdzony. Nie ma rozproszonej transakcji dwóch urządzeń.
- Jeden lokalny plik screen-library.sqlite na instalację, niezależny od sid.
  Dla tej próby grant obejmuje 50 z góry określonych syntetycznych UUID.
  Na stanowisku API 35/36 obie strony mają rozłączne pule nowych identyfikatorów. Ekran pamięta wiele urządzeń i
  wykorzystuje jeden wybrany grant jednocześnie.
- Zatwierdzenie transferu sprawdzamy na podstawie liczby rewizji z BEGIN,
  zatwierdzonych pokwitowań oraz ponownego odczytu lokalnej biblioteki.
  Liczba rewizji w przyroście nie jest miarą całkowitej pracy SQLite.

## Uruchomienie

Zbuduj :app:assembleSyncDevDebug oraz :app:assembleSyncDevDebugAndroidTest
z -PexperimentalSync=true. W izolowanym stanowisku #72 z ochroną LAN na API 36
uruchom bash tools/sync-room/screen-lab.sh KATALOG number first delta empty verify.
Użyj nowych katalogów wynikowych. Nie podłączaj ADB fizycznych urządzeń.

Do badania ponownego parowania z tymi samymi kluczami i czterema istniejącymi
rekordami użyj osobnego katalogu z akcjami forget qr regrant empty verify.
Po zmianie grantu pierwsze porównanie wymienia dwie lokalne rewizje w każdym
kierunku. Stare kursory pozostają poza nowym zakresem. Kolejne porównanie
powinno wysłać zero rewizji. Każdy krok uruchamia nową instrumentację.
W trybie forget oba ekrany potwierdzają odłączenie. Nie usuwaj danych aplikacji.

### Ograniczenia

- Automatyczne potwierdzenie dialogów na stanowisku testuje przepływ zgody.
  Ocena wizualna zgodności skrótu przez człowieka i odczyt kamerą pozostają otwarte.
- Po niepewnym zakończeniu ARMED wymaga jawnego cofnięcia zaufania i ponownego
  parowania. Odłączenie nie zeruje budżetu PAKE ani biblioteki.
- Nie kwalifikowano sieci użytkownika, rzeczywistych presetów, sampli,
  historii, FIT ani synchronizacji w tle. PRODUCTION NO-GO.
- Nadal BLOCKED pozostają bezpośredni LAN i DNS-SD API 26, ponowne przyznanie
  LAN API 37, zmiana dwóch działających sieci i wymuszone wznowienie
  TLS 1.2 na Conscrypt. Nie zastępuj tych prób testem syntetycznym.

## Pierwszy audyt b6c2b64. Wyniki stanowiska 35 ↔ 36

Oba emulatory miały Wi-Fi netsim oraz osobny ADB w przestrzeni z samym lo.
Na API 36 potwierdzono override RESTRICT_LOCAL_NETWORK dla eksperymentalnego pakietu.
Każdy wynik liczymy osobno na obu urządzeniach.

| Próba | API 35 | API 36 |
| --- | --- | --- |
| DNS-SD, kod, dialog zgody na obu ekranach | PASS | PASS |
| Nowa biblioteka, pierwszy transfer 1 → i 1 ← | PASS | PASS |
| Przyrost po kolejnym dodaniu 1 → i 1 ←, razem cztery | PASS | PASS |
| Odłączenie, QR przez prywatny kanał obrazu, zachowanie biblioteki | PASS | PASS |
| Nowy grant QR, pełne porównanie 2 → i 2 ←, później 0/0 | PASS | PASS |
| Kolejne odłączenie, kod, nowy grant 2/2 i 0/0 | PASS | PASS |
| Ponowne otwarcie, nazwy czterech presetów i liczba czterech rewizji | PASS | PASS |
| Negatywne testy wiązania ramki z grantem, zakresem i stronami | PASS | PASS |

Pierwsza próba automatyzacji utknęła przy wejściu odbiorcy. Kontrolny test
z przesłaniem neutralnego tekstu przez adb shell -T potwierdził działanie
poprawionego kanału FIFO. Przerwany gospodarz pozostał ARMED. Jawne
odłączenie umożliwiło nowe parowanie. Nie usuwano biblioteki.

Przed dodaniem kontroli trasy przeprowadzono 18 udanych uruchomień
(katalogi two i three), w tym pierwszy transfer, przyrost i parowanie QR.
Po dodaniu kontroli trasy przeprowadzono 20 udanych uruchomień
(final-qr i final-number). Pierwsza seria końcowa używała utrwalonej pary QR.
Druga ponownie parowała kodem. Pierwszej biblioteki nie zerowano do powtórki.
Dla końcowego lokalnego APK SHA-256 wynosi
`435dbee22b7790f94c634e50bad9e88dc9ba351d1e88ab59cbe4cadc1c0c5e25`.
