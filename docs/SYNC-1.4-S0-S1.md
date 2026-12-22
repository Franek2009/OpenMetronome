# OpenMetronome 1.4 — projekt synchronizacji S0/S1

**Status: do wspólnego przeglądu.** Punkt odniesienia: main `07c7191cf94e8ae5ec472aec1a1813c4649a64a5`, Room 7, min API 26, target API 37. S0 obejmuje audyt i decyzje. S1 definiuje transport i parowanie do późniejszej kwalifikacji. Replikacja danych ma osobną bramkę. [Mapa kodu](CODEBASE_MAP.md)

## ADR

| Decyzja | Uzasadnienie i kompromis | Status |
| --- | --- | --- |
| Local-first, bezpośrednio Android ↔ Android, opt-in | Urządzenia działają bez sieci. LAN jest niezaufany. Nie zależymy od Internetu, konta, serwera, VPN, GMS, UPnP ani przekierowań. | wymaganie |
| DNS-SD przez NsdManager i ręczny adres | Wykrywanie dostarcza adres, nigdy uprawnienia. Ręczne IPv4/IPv6 przy braku multicastu, z obsługą uprawnień systemu. | kierunek |
| Okno po naciśnięciu „Połącz” lub „Synchronizuj”, oba urządzenia dostępne | Domyślnie wyłączone. Krótkie okno w widocznym UI redukuje ekspozycję i problemy pracy w tle. | propozycja |
| Android Keystore P-256 + TLS z dwoma pinami SPKI | Jeden klucz na instalację i wariant. Przypięcie klucza zamiast PKI routera lub nazwy mDNS. Dwa tryby bootstrapu, wspólne uwierzytelnianie po sparowaniu. | propozycja |
| Dziennik zmian obok modeli domenowych | Atomowy zapis do Room i idempotentne porównanie rewizji, z wydzielonym stagingiem plików. Backup pozostaje formatem danych przenośnych. | propozycja |
| Jedna sesja synchronizacji na instalację | Lista może zawierać więcej niż dwóch zaufanych peerów. Uprawnienie, zakres i kursor są osobne dla każdej relacji. Pierwszą kwalifikację można przeprowadzić na dwóch urządzeniach. | kierunek zaakceptowany |

### Granice sieci i cykl życia

`Wyłączona → Gotowa lokalnie → Okno połączeń → Parowanie lub mTLS → Wymiana → Zamknięcie`.
Rejestruj `_openmetronome._tcp` tylko w widocznym oknie „Połącz” lub
„Synchronizuj”. Losowa etykieta instancji, TXT najwyżej wersja i tryb.
Uprawnienie do LAN i trwałe parowanie same nie otwierają gniazd.

| Zdarzenie | Zachowanie w proponowanej wersji |
| --- | --- |
| Jawne otwarcie okna, ekran aktywny | Discovery i listener na wybranym interfejsie. Okno przyjmowania połączenia do 120 s. Pierwsza dopuszczona sesja zajmuje jedno miejsce na instalację. Kolejne połączenia odrzucaj bez kolejki sieciowej; retry wymaga akcji użytkownika. |
| Wejście w tło, opuszczenie ekranu synchronizacji, blokada lub wygaszenie ekranu | Zamknij nasłuch i gniazda, anuluj discovery/resolve i wyrejestruj usługę. Zwolnij multicast lock, usuń zaproszenia i przerwij bieżącą wymianę. Brak usługi w tle i automatycznego wznowienia po powrocie. |
| Utrata lub zmiana sieci, adresów interfejsu albo zgody LAN | Unieważnij bieżące okno. Zamknij stary transport i odrzuć spóźnione callbacki oznaczone jego generacją. Użytkownik otwiera okno ponownie na nowej sieci. Nie przenoś połączeń ani grantów systemowych między sieciami. |
| Wyłączenie synchronizacji | Najpierw zablokuj nowe operacje wysyłania i zapisu, natychmiast zamknij wszystkie zasoby i trwale zapisz stan OFF. Po zatwierdzeniu wyłączenia nic nie nasłuchuje, także po restarcie. Cofnięcie dostępu dla konkretnego peera jest osobną akcją. |

Każde wznowienie transmisji rozpoczyna nowy mTLS. Ostatnie potwierdzone
partie pozostają zapisane. Zatrzymanie unieważnia generację sesji pod tą samą
bramką, która dopuszcza zapis porcji. Transakcja już wcześniej zatwierdzona
pozostaje trwała. Nie rozpocząć kolejnej ani wysyłać nowego ACK po zamknięciu.
Po śmierci procesu gniazda należące do niego znikają, a kolejne uruchomienie
zaczyna bez otwartego okna. Synchronizacja nie używa usługi metronomu.

Wybieraj konkretną lokalną sieć Android i jej adresy, wiąż socket wychodzący z `Network`, listener z konkretnymi adresami interfejsu. Dopuść tylko bezpośrednio osiągalne adresy tej sieci, również lokalne prefiksy IPv6 z poprawnym scope interfejsu dla link-local. Bez wildcard, DNS w ręcznym wpisie, trasy domyślnej, sondowania podsieci lub ponawiania na danych mobilnych. Ręczny format `adres IPv4:port` lub `[adres IPv6%interfejs]:port`; interfejs IPv6 można wybrać z aktywnego połączenia. Izolacja klientów w Wi-Fi może uniemożliwić połączenie także przy ręcznym adresie. Zmiana sieci wymaga ponownego odkrycia adresu i ponownego uwierzytelnienia tym samym kluczem.

Na API 37+ przy target 37 zbadać systemowy picker NSD i dostęp przychodzący, bo grant dla wybranej usługi nie jest ogólnym pozwoleniem na nasłuch i ręczny adres. Wymagać dowodu na API 37+ i sprawdzić tryb ograniczeń API 36. Jeżeli picker nie wystarczy do P2P, proponowany jawny prompt `ACCESS_LOCAL_NETWORK` przy wejściu w synchronizację, z normalnym działaniem offline po odmowie. Kwalifikacja również na sieci z IPv6, na starszych ścieżkach resolve i z multicast lock wyłącznie na czas discovery tam, gdzie konieczny. [NsdManager](https://developer.android.com/reference/android/net/nsd/NsdManager.html) · [Uprawnienie LAN](https://developer.android.com/privacy-and-security/local-network-permission)

### Model zagrożeń

| Zagrożenie | Ochrona i granica |
| --- | --- |
| Podsłuchiwanie, fałszywe ogłoszenia, zmiana DNS-SD, MITM | NSD nie przekazuje zaufania. QR przypina klucz hosta i używa tajnego zaproszenia. Kod używa PAKE. Wymiana danych wymaga mTLS i aktywnej zgody na oba klucze. |
| Kradzież QR lub zgadywanie kodu online, DoS | Zaproszenie jednokrotne, krótkotrwałe, potwierdzenie obu ekranów, ścisły budżet globalny. Przejęcie zaproszenia daje szansę na próbę przed wygaśnięciem. DoS może wymusić odnowienie zaproszenia. |
| Replay, zmiana roli lub wersji, downgrade | Świeże nonces, identyfikator parowania, role i konkretna wersja w kontekście uwierzytelniania. Brak automatycznej zmiany trybu. Ponowienia synchronizacji są idempotentne, TLS early data wyłączone. |
| Utrata, klonowanie lub reset urządzenia | Klucz nieeksportowalny. Brak odtwarzania tożsamości z backupu. Zmiana klucza wymaga ponownego parowania, lokalne cofnięcie zamyka kanał także przy aktywnej sesji. Zapisane wcześniej dane na drugim urządzeniu pozostają tam. |
| Złośliwy sparowany peer | Może przesyłać nieprawdziwe dane i zachować odebrane kopie. Walidacja, limity, widoczne konflikty, brak poleceń wykonawczych, brak automatycznego restore. |
| Ujawnienie na urządzeniu, logi i backup | Brak zapisu kodów, tokenów, pełnych ramek, danych muzycznych, adresów i fingerprintów w logach/telemetrii. Raporty wyłącznie klasy błędów i liczniki. Uprawniona osoba z dostępem do odblokowanego urządzenia pozostaje poza granicą ochrony protokołu. |

## Protokół parowania v1 — propozycja do audytu

**Tożsamość.** Każda instalacja generuje klucz EC secp256r1 w Android Keystore do podpisu ECDSA SHA-256 i prezentuje certyfikat X.509 tej pary. Identyfikator kryptograficzny to SHA-256 nad DER SPKI liścia. Handshake potwierdza posiadanie klucza, walidator porównuje pin w stałym czasie i sprawdza profil klucza, certyfikatu oraz rolę. Brak zaufania do systemowych CA w tym dedykowanym kontekście. Ważność certyfikatu i politykę wznowień opisano niżej. TLS 1.3 preferowany, na starszych urządzeniach TLS 1.2 z ECDHE/ECDSA oraz AES-GCM; zakaz starszych wersji i fallbacku po błędzie autentykacji. S1 ma wykazać interoperacyjność aliasu Keystore, mTLS i wyboru certyfikatu na obu API. [Android Keystore](https://developer.android.com/privacy-and-security/keystore) · [TLS Android](https://developer.android.com/privacy-and-security/security-ssl)

**Ramki.** 4-bajtowa długość big-endian, następnie deterministyczne CBOR (RFC 8949), tablica o stałej arności zaczynająca się od `[version=1,type]`. Wyłącznie postać kanoniczna, bez długości nieokreślonych, tagów i dodatkowych pól. Typy jako liczby całkowite, ID/nonce/piny jako ciągi bajtów. Wstępny limit ramki parowania 4096 B, jeden aktywny handshake parowania, jednocześnie do dwóch gniazd do obsługi wejścia, deadline etapu 10 s i całej interakcji 120 s. Kontroluj długość przed alokacją, przerwij nadmiar i każde nieoczekiwane przejście. To wartości startowe do kwalifikacji, nie wyniki pomiaru. [Deterministyczne CBOR](https://www.rfc-editor.org/rfc/rfc8949.html#section-4.2)

`H` (gospodarz) pokazuje zaproszenie, `J` dołącza. `sid` losowe 16 B, `nJ/nH` losowe po 32 B. Bazowe komunikaty:
- `1 JOIN [mode, inviteHint, nJ, pinJ]`, `2 OFFER [mode, sid, nH, pinH, pairPort]`. W QR `inviteHint=sid`, w PAKE pusty ciąg. `mode=1` oznacza QR, `2` SPAKE2 P-256. `mode=3` to profil Bouncy Castle J-PAKE opisany poniżej.
- Kontekst `C` to deterministyczne CBOR `["org.openmetronome/pair", protocolVersion, variant, mode, sid, nJ, nH, pinJ, pinH, pairPort]`, ze stałą kolejnością ról. Wartość `variant` pochodzi z lokalnego buildu i musi być taka sama.
- `pairPort` jest numerem tymczasowego listenera mTLS H na tym samym adresie i interfejsie co bootstrap. Otwórz go dopiero po poprawnym uwierzytelnieniu bootstrapu. Zamknij po ukończeniu, odmowie lub wygaśnięciu.
- `3 PAKE_SHARE [sid, share]`, `4 PAKE_CONFIRM [sid, confirmation]`. Wyłącznie dla trybu 2. Tryb 3 ma osobne typy 9–11. Kierunek wynika ze stanu połączenia.
- `5 QR_PROOF [sid, proof]`. Tylko na uwierzytelnionym kanale QR.
- `6 PAIR_BIND [sid, SHA256(C)]`, `7 DECISION [sid, SHA256(C), role, accept]`, `8 PAIR_COMMITTED [sid, SHA256(C), role]`. Każdy po obu stronach wyłącznie w mTLS fazy parowania, z kontrolą pinu lokalnego i zdalnego. Nazwa przyjazna użytkownikowi może zostać przekazana dopiero w tym kanale jako ograniczone pole prezentacji, bez wpływu na autoryzację.

### A. QR

Kod zawiera prefiks `omsync:1:` i Base64URL bez dopełnienia dla CBOR `[sid, secret, pinH, endpoints]`. `secret` to 32 losowe bajty; do czterech lokalnych endpointów jako `[ipBytes, port]`, scope link-local rekonstruowany lokalnie. Oprócz skanera można użyć trybu numerycznego w aplikacji. J weryfikuje H przez pin z QR już przy pierwszym TLS. H na tym etapie oferuje wyłącznie endpoint parowania. Po JOIN/OFFER J wysyła `HMAC-SHA256(secret, CBOR(["qr-proof", C]))`; H porównuje w stałym czasie, wiąże próbę z dokładnym pinem J i zużywa token. Token ani proof nie trafiają do mDNS. Następnie nowy handshake mTLS, z dokładnym pinem J po stronie H i dokładnym pinem H po stronie J. Proof nie zastępuje posiadania klucza J. Gospodarz kończy udostępnianie tokenu po pierwszym poprawnym proof. Zdjęcie lub przekazanie QR poza urządzenia traktujemy jak ujawnienie zaproszenia.

### B. Sześć cyfr

H generuje kod CSPRNG równomiernie z 000000–999999. Użytkownik przepisuje
sześć cyfr ASCII z zerami wiodącymi. Bootstrap TCP zawiera wyłącznie
metadane protokołu, elementy grupy, dowody i potwierdzenia. Żaden prefiks,
HMAC ani hash niskiej entropii nie służy do sprawdzania kodu poza PAKE.

**Preferowany profil 3 do kwalifikacji — Bouncy Castle J-PAKE.**
Obie instancje `JPAKEParticipant` używają `NIST_3072`, SHA-256,
systemowego `SecureRandom` i tych samych sześciu znaków jako `char[]`.
Wylicz lokalnie oba oczekiwane identyfikatory
`"omsync-jpake-v1:" + role + ":" + hex-lowercase(SHA256(C))`, gdzie
role to `J` i `H`. Payload musi mieć dokładny oczekiwany identyfikator
nadawcy, sprawdzony przed wywołaniem BC w każdej rundzie. W ten sposób
dowody i MAC R3 BC wiążą oba piny, role, wersję, tryb, wariant, sid,
nonces i port z polem participantId. Różne konteksty są podstawą odrzucenia,
również gdy kod był poprawny.

| Ramka CBOR w trybie 3 | Pola po wersji i typie |
| --- | --- |
| `9 JPAKE_R1` | `[sid, participantId, gx1, gx2, [gv1,r1], [gv2,r2]]` |
| `10 JPAKE_R2` | `[sid, participantId, A, [gv,r]]` |
| `11 JPAKE_R3` | `[sid, participantId, macTag]` |

Elementy grupy jako bajty unsigned big-endian o szerokości modułu grupy,
scalars dowodu o szerokości rzędu, z zakresem `0 <= r < q`. MAC to dokładnie
32 bajty, przy konwersji do signed BigInteger używać uzupełnienia do dwóch
zgodnie z reprezentacją BC. Ścisłe rozmiary i zakresy sprawdź przed wywołaniem
BC, a przynależność do grupy, dowody i obie rundy potwierdzenia sprawdzaj
przez publiczny API biblioteki. Wymuś R1 → R2 → obustronne R3. Twórz świeżego
uczestnika na każdą próbę, pilnuj kolejności i odrzucaj ramki z innego sid.
Po R3 nie używaj materiału J-PAKE jako klucza TLS ani jako poświadczenia
długoterminowego. Klucze sesyjne negocjuje TLS, a klucze urządzeń są trwale
weryfikowane pinami z potwierdzonego kontekstu. Kod i stan próby pozostają
wyłącznie w RAM i są odrzucane po użyciu. RFC 8236 opisuje J-PAKE, podczas gdy
konkretne kodowanie ramek, uczestników i potwierdzenia to profil aplikacji
oparty na BC, wymagający odrębnych wektorów i audytu. [RFC 8236](https://www.rfc-editor.org/rfc/rfc8236.html) · [BC JPAKEParticipant](https://github.com/bcgit/bc-java/blob/r1rv87/core/src/main/java/org/bouncycastle/crypto/agreement/jpake/JPAKEParticipant.java) · [BC JPAKEUtil](https://github.com/bcgit/bc-java/blob/r1rv87/core/src/main/java/org/bouncycastle/crypto/agreement/jpake/JPAKEUtil.java)

**Zarezerwowany profil 2 — SPAKE2.** Gdy wróci do kwalifikacji, jedyną
rozważaną konfiguracją Pakery jest P-256 + SHA-256 + HKDF-SHA-256 +
HMAC-SHA-256. J=A, H=B, tożsamości stron to bajty odpowiednich pinów SPKI,
AAD to `C`. W poprzednim szkicu proponowano
`w = OS2IP(scrypt(sixAsciiDigits, CBOR(["org.openmetronome/pair-code/v1", sid]), N=16384, r=8, p=1, dkLen=40)) mod q`.
To kandydat na mapowanie wyłącznie dla SPAKE2. Wektory RFC weryfikują rdzeń,
oddzielne wektory weryfikują mapowanie i obudowę. [RFC 9382](https://www.rfc-editor.org/rfc/rfc9382.html)

### Budżet PAKE po obu stronach

Jedna kosztowna próba naraz **na instalację**. H zalicza każdą dopuszczoną
próbę przed R1 do limitu pięciu na zaproszenie, niezależnie od adresu J.
J uruchamia jedną próbę na ręczne naciśnięcie „Połącz”, maksymalnie pięć
na jedno okno. Zero automatycznych prób po adresach z listy mDNS i zero
automatycznych retry. Po obu stronach dodatkowy limit 10 kosztownych
prób łącznie w ruchomym oknie 15 minut, także po zmianie adresu, roli,
zaproszenia i restarcie procesu. Przechowuj same dane limitera w prywatnym
magazynie, bez kodów, identyfikatorów i adresów. Przekroczenie limitu odrzuć
przed alokacją uczestnika. Błędy, nieprawidłowy R3, timeout i zerwanie po
dopuszczeniu zużywają próbę. Opóźnienia po kolejnych błędach 1/2/4/8 s,
egzekwowane asynchronicznie. Koszt wczesnego odrzucenia złej ramki objęty
odrębnymi limitami gniazd, bajtów i deadline'em.

Terminy zaproszenia i limiter odnoszą się do zegara monotonicznego.
Po utracie ciągłości tego zegara lub nieczytelnym stanie limitera nie
przyznawaj świeżego budżetu automatycznie. Proponowana blokada kodu na
15 min od wykrycia, z zachowaniem możliwości rozpoczęcia nowego QR.
Brak automatycznej zmiany trybu. Pięć niezależnych prób daje najwyżej
5/1 000 000 szans na odgadnięcie kodu jednego zaproszenia; nie mnoży
entropii kodu. Wartości limitów są projektowe, do kwalifikacji S1b.

### Wymagania potwierdzone w S1b

Conscrypt może żądać podpisania skrótu przez `NONEwithECDSA`. Dedykowany
klucz TLS P-256 w Android Keystore jest nieeksportowalny i dopuszcza
`DIGEST_NONE` oraz `DIGEST_SHA256` potrzebne na kwalifikowanych platformach.
Żaden komunikat ani interfejs aplikacji nie udostępnia prywatnego klucza
lub podpisywania danych dostarczanych na żądanie peera. Inne zastosowania
kryptograficzne wymagają osobnego klucza.

Wycofanie autoryzacji musi przestać dopuszczać zapis i ACK, a następnie
zamknąć listener i każde związane z grantem aktywne gniazdo. Obsługa
zdarzeń cyklu życia nie może wykonywać zamknięcia `SSLSocket` na wątku UI.
Nowy kanał powstaje po ponownym sprawdzeniu zgód i sieci. Po udanym
uwierzytelnieniu bootstrapu gospodarz wiąże port mTLS przed zakończeniem
kanału bootstrapu, a druga strona czeka na zakończenie tego etapu.
Koniec bootstrapu stanowi wyłącznie warunek gotowości transportu.
Piny i wiązanie kontekstu są sprawdzane od nowa przez mTLS.

Przed otwarciem listenera trwały znacznik uzbrajania musi znaleźć się na
dysku. Stan wyłączony, cofnięty, nieczytelny lub niezamknięty po poprzednim
procesie odmawia ponownego nasłuchu. Operacja cofnięcia z błędem zapisu
zamyka bramkę i pokazuje stan niepotwierdzony. Nie wolno wtedy automatycznie
wznowić synchronizacji. Znacznik wolno usunąć dopiero po trwałym
rozstrzygnięciu stanu i zakończeniu pracy starszego pokolenia sesji.
Procedura odzyskania i zakres blokady innych peerów wymagają osobnej decyzji UX.

Zdarzenie cofnięcia atomowo zamyka dopuszczanie zapisów i ACK, a worker
zamyka transport bez użycia wątku UI. Operacja przyjęta przed granicą może
dojść do skutku bez ACK. Ponowienie wymaga idempotentnego identyfikatora
rekordu i ponownej autoryzacji. Po odcięciu nie dopuszczaj kolejnych
zapisów, nowych ACK ani otwierania drugiej sesji pod starym grantem.

Deadline całego parowania i krótszy deadline handshake korzystają z zegara
monotonicznego i zamykają gniazdo niezależnie od pojedynczych odczytów.
Limit ramki obowiązuje przed alokacją. Rezerwuj budżet PAKE transakcyjnie
przed kosztowną operacją. W razie niepewnej epoki rozruchu utrzymaj
wykorzystany budżet przez pełne nowe okno. Trzymaj zaproszenie QR w RAM
właściciela procesu, z wygaśnięciem i jednokrotnym zużyciem. Syntetyczny
most między procesami instrumentacji nie jest częścią implementacji.

Weryfikator liścia sprawdza przypięty SPKI, pole, krzywą, generator, rząd,
kofaktor i poprawność punktu P-256 oraz ważność według lokalnej daty.
Propozycja wydawnicza to ważność najwyżej 365 dni od wydania. Odnowienie
dla tego samego SPKI może być rozpatrywane przy aktywnej relacji i aktualnie
ważnym starym kanale, po kwalifikacji obsługi Keystore i sprawdzeniu
nowego liścia. Wygasła relacja bez zakwalifikowanego odnowienia i zmiana
SPKI wymagają ponownego parowania. Sonda nie implementuje odnowienia.

[Raport kwalifikacji S1b](SYNC-1.4-S1B-QUALIFICATION.md)

Dla izolowanego `syncDevDebug` kwalifikujemy jeden aktywnie obsługiwany kanał
danych, niezależnie od liczby zapamiętanych urządzeń. Nasłuch i gniazda przed
zakończeniem handshake należą do tego samego zakresu co autoryzowany kanał.
Budżet PAKE ma jednego właściciela w domyślnym procesie. PREPARED ma 120 s
od zapisu w zegarze monotonicznym i znika automatycznie przy wygaśnięciu lub
przy następnym uruchomieniu właściciela. Inny rozruch wygasza PREPARED.
Wyniki dla API 35/36/35 oraz odrębne bramki wydania zawiera
[raport izolowanego DEV](SYNC-1.4-S1B-DEV-GATES.md).


### Wznowienie TLS i ponowna autoryzacja

W v1 wymagaj pełnego handshake na **każdym** nowym kanale, również po
zerwaniu, przy przejściu z bootstrapu do mTLS i po zmianie sieci.
Bez TLS 0-RTT, wznowienia przez ID sesji lub ticket, bez cache
dzielonego między relacjami i bez trwałego cache. Proponowane świeże
konteksty TLS ograniczone do pojedynczego połączenia, wyłączenie ticketów
dostępnym API i dowód w S1b na API 26/35/37, że certyfikat i dowód
posiadania klucza są sprawdzane od nowa przez danego providera. Flaga
`setEnableSessionCreation(false)` nie wyłącza wznowień. Gdy nie potrafimy
zagwarantować pełnego handshake dla platformy, transfer zostaje
zablokowany na tej konfiguracji.

Niezależnie od TLS, po każdym połączeniu obie strony sprawdzają żywy grant,
parę pinów, identyfikator relacji, generację cofnięcia i uzgodniony zakres,
zanim odczytają kursor lub przyjmą dane. Sprawdź generację ponownie przed
zatwierdzaniem partii. Wznowienie transferu od ostatniego zatwierdzonego
ACK to wyłącznie funkcja aplikacji. Odłączenie, cofnięcie zgody,
zmiana klucza i zmiana sieci unieważniają transport, nie pozwalają
przejąć uprawnień z poprzedniego kanału. [Android TLS](https://developer.android.com/privacy-and-security/security-ssl) · [API SSLSockets](https://developer.android.com/reference/android/net/ssl/SSLSockets)

### Ważność certyfikatu przy błędnej dacie

W v1 sprawdzaj `notBefore <= teraz <= notAfter` według lokalnej daty
w każdym pełnym handshake, oprócz zgodności przypiętego SPKI i profilu
certyfikatu. Przy podejrzeniu złej daty pokaż komunikat o sprawdzeniu daty
na obu urządzeniach. Nie pobieraj czasu z Internetu, mDNS ani od peera,
nie zmieniaj zegara i nie pomijaj walidacji. Offline i lokalne dane
pozostają dostępne. Wygasły certyfikat nie daje dostępu. Odnowienie
certyfikatu z tym samym kluczem można dopuścić dopiero po kwalifikacji
Keystore i aktualnej walidacji pinu oraz ważności; nowy klucz wymaga
jawnego parowania. Okres ważności i zasady odnowienia są decyzją S1b.
Złe ustawienie daty może utrudnić połączenie, lecz nie zastąpi dowodu
posiadania klucza. Ważność zaproszenia pozostaje monotoniczna.

### Ustanowienie trwałego zaufania

1. **Bootstrap daje wyłącznie uprawnienie do jednego parowania.** QR weryfikuje H
   pinem z zaproszenia, proof wiąże J z kontekstem. W trybie numerycznym
   obustronne potwierdzenie PAKE uwierzytelnia kontekst, w tym oba oczekiwane
   piny. Adres jest wskazówką transportu. H udostępnia dedykowany port
   zaakceptowanemu sid dopiero po poprawnym bootstrapie. Jeden przebieg,
   bez auto-fallbacku. Zamykanie gniazda bootstrapu przed połączeniem mTLS
   zostawia w RAM wyłącznie krótkotrwałe oczekiwanie na ten sid i te piny.
2. **Drugi kanał to ścisły mTLS.** Każda strona sprawdza pin certyfikatu
   liścia drugiej i wymaga prywatnego klucza w handshake. Dopiero wtedy
   wymiana `PAIR_BIND` z sid i hashem `C`. Porównanie krótkiego identyfikatora
   na ekranach jest pomocą dla użytkownika. W żadnej fazie nie ma TOFU,
   trust-all ani dopisywania pierwszego zobaczonego certyfikatu do allowlisty.
3. **Zgody i commit są odrębne.** Po sprawdzeniu kontekstu użytkownik
   wybiera `DECISION`, uwierzytelnione przez mTLS i związane z rolą oraz sid.
   Zgoda jednej strony nie daje dostępu. Dopiero po odebraniu obu zgód
   każda strona zapisuje atomowo oba piny, oba fakty zgody, sid i hash
   kontekstu jako `PREPARED` dla nieaktywnej relacji. Po własnym COMMIT
   wolno wysłać `PAIR_COMMITTED`. Odbiór prawidłowego komunikatu umożliwia
   lokalny atomowy zapis `ACTIVE`. Transakcje obu urządzeń nie są jedną
   operacją atomową. Bezpieczeństwo zapewnia bariera danych po obu stronach:
   osobny kanał sync przyjmuje wyłącznie relację lokalnie `ACTIVE`;
   oba urządzenia muszą wymienić bieżącą deklarację gotowości dla tego
   samego sid, pary pinów i generacji grantu po mTLS przed wymianą rekordów.
4. **Przerwanie.** Zerwanie po jednej zgodzie odrzuca próbę. Oczekujący
   wpis `PREPARED` nigdy nie trafia do allowlisty danych, po zerwaniu lub
   wygaśnięciu jest unieważniany, także po restarcie. Jeżeli ostatnie
   potwierdzenie dotarło tylko do jednej strony, UI może pokazać różne
   stany lokalne, lecz żadna strona nie przejdzie obustronnej bramki.
   UI wyświetla „Dokończ parowanie ponownie”. Nowa próba wymaga świeżego
   sid, zaproszenia, obu zgód i nowego mTLS. Stare ramki i wpis jednej
   strony nie mogą zostać wykorzystane do aktywacji nowego grantu.
5. **Odłączenie.** Piny, stan zgody, nazwę i unieważnienia przechowuj prywatnie
   poza przenośnym backupem. Cofnięcie oznacza trwałą blokadę, zamknięcie
   gniazd i odrzucenie oczekującej pracy. Sprawdzaj uprawnienie przy każdym
   połączeniu i dopuszczeniu następnej porcji zapisu. Ponowne połączenie
   z odłączonym urządzeniem wymaga ponownego parowania oraz jawnego
   odblokowania. Lokalne dane muzyczne pozostają dostępne.

## Biblioteki — kwalifikacja źródeł, bez pomiarów Android

| Kandydat | Wersja, licencja i zależności | Ocena S1 |
| --- | --- | --- |
| Pakery | `pakery-spake2 0.6.2`, pakiety `pakery-core/crypto 0.6.2`, MIT lub Apache-2.0, Rust ≥1.88, backend P-256, `rand_core`, `subtle`, `zeroize`, systemowy RNG oraz JNI/NDK na Androidzie. | Rezerwa bez potwierdzonego niezależnego audytu. Zgodność z API 26/35, dodatkowe ABI, koszty, SBOM i niezależna interoperacyjność wymagają kwalifikacji. [Wydanie](https://docs.rs/crate/pakery-spake2/latest) · [Źródło](https://github.com/djx-y-z/pakery) |
| RustCrypto SPAKE2 | `spake2 0.4.0`, MIT lub Apache-2.0, Rust + JNI, backend zależny od suite. | Repo utrzymywane, ale wskazuje brak niezależnego audytu. Zgłoszenie rozbieżności transkryptu w linii tej biblioteki blokuje przyjęcie zgodności na podstawie nazwy. Wersja 0.4.0 nie jest rekomendowana. [Kod i ostrzeżenia](https://github.com/RustCrypto/PAKEs/tree/master/spake2) · [Zgłoszenie](https://github.com/RustCrypto/PAKEs/issues/186) |
| BoringSSL | Systemowy komponent bez publicznego Android API do tego PAKE. Standalone wymagałby przypięcia commita i JNI, przeglądu wieloskładnikowej licencji i własnej obsługi aktualizacji. | Brak stabilnego API/ABI upstream. Samo wykorzystanie systemowej biblioteki TLS nie dostarcza profilu RFC 9382. TLS PAKE API opisuje odrębne SPAKE2+. Nie kwalifikować jako bezpośredniej implementacji tego profilu. [AOSP Conscrypt](https://source.android.com/docs/core/ota/modular-system/conscrypt) · [BoringSSL API](https://commondatastorage.googleapis.com/chromium-boringssl-docs/ssl.h.html) |
| Bouncy Castle J-PAKE | `org.bouncycastle:bcprov-jdk18on:1.87`, licencja MIT, lekki Java API `JPAKEParticipant`, bez rejestracji providera systemowego, bez JNI lub GMS. | Aktualna sprawdzona linia z [wydaniem bezpieczeństwa](https://www.bouncycastle.org/resources/new-release-bouncy-castle-java-1-87/) (m.in. CVE-2026-103616 w NTRU+, poza ścieżką J-PAKE). R1/R2 i jawne potwierdzenie R3. Kandydat dla API 26/35, wymaga próby D8/R8, runtime i pomiaru rozmiaru APK. Wersja nie dowodzi stałoczasowości operacji BigInteger ani braku luk. Sprawdzić walidację, limity i advisories przed zamrożeniem. [Wydanie](https://www.bouncycastle.org/download/bouncy-castle-java/) · [Kod](https://github.com/bcgit/bc-java/blob/r1rv87/core/src/main/java/org/bouncycastle/crypto/agreement/jpake/JPAKEParticipant.java) · [Licencja](https://github.com/bcgit/bc-java/blob/r1rv87/LICENSE.md) · [Advisories](https://github.com/bcgit/bc-java/security/advisories) |
| QR | `com.google.zxing:core:3.5.4`, Apache-2.0, Java, bez GMS. Kamera przez platformę lub obraz z pliku przez picker, kod numeryczny bez kamery. | Kandydat do skanowania i generowania lokalnie. Zweryfikować API 26/35, wydanie z R8 i limity obrazów. [Metadane ZXing](https://zxing.github.io/zxing/dependency-management.html) |

**Rekomendacja:** najpierw kwalifikować Bouncy Castle J-PAKE `1.87`.
Przejrzano publiczne API i źródła z tagu `r1rv87`. Domyślna grupa to
`NIST_3072`, z SHA-256 używanym w dowodach i potwierdzeniu. Kod zawiera
walidację dowodów, zaślepianie wykładników i porównanie MAC w stałym czasie.
To nie stanowi dowodu stałoczasowości całej biblioteki. Java API pozwala
uniknąć Rust/JNI/NDK i rejestrowania dostawcy JCA. Na kwalifikację zostają
D8/R8, runtime API 26/35, rozmiar, koszt wielu prób, testy niezależne,
SBOM i aktualny przegląd bezpieczeństwa. Sam dokument nie zatwierdza
zależności ani profilu do produkcji.

**Zgodność Pakery.** Wzmianka o 0.4.0 wynikała z wcześniej przejrzanej
strony tego wydania. Nie było technicznego powodu do przypinania tej wersji.
0.6.2 dokumentuje, że wektory Appendix B pokrywają konkretnie
`P256-SHA256-HKDF-SHA256-HMAC-SHA256`. Dla tego zestawu wymagamy
także niezależnej weryfikacji kodowania punktów SEC1, stałych M/N,
transkryptu i potwierdzenia. Przykład `ristretto255` w instrukcji użycia
wykorzystuje własne stałe Pakery. To nie jest zestaw interoperacyjny
RFC 9382. Zgodności innych kombinacji z tabeli RFC (np. P-256/SHA-512
lub CMAC, P-384 czy edwards25519) nie można wywnioskować z API ogólnego
ani z testów P-256/SHA-256. Nie przewidujemy ich w profilu ani
automatycznego fallbacku. SPAKE2+ to odrębny protokół RFC 9383. Przejrzane
materiały Pakery nie wykazują niezależnego audytu. Deklarowane wektory
wydawcy potwierdzają zakres testów wydawcy, a nie bezpieczeństwo integracji.
[0.4.0](https://docs.rs/crate/pakery-spake2/0.4.0) · [0.6.2](https://docs.rs/crate/pakery-spake2/latest) · [Zestawy RFC 9382](https://www.rfc-editor.org/rfc/rfc9382.html#section-6)

## Audyt danych i projekt replikacji

| Obszar | Stan w kodzie | Proponowana granica replikacji i prace |
| --- | --- | --- |
| Room 7 i AppData | `PracticeDatabase` używa trwałych kluczy tekstowych. `AppData` koordynuje start, zapis, FIT i rezerwacje backupu; priorytetyzuje checkpoint/Stop. | Migracja addytywna z tabelami synchronizacji, bez zmiany UUID. Zmiany domeny i rejestr rewizji w tej samej transakcji Room. Zbadanie wszystkich mutatorów, w tym restore i operacji wewnętrznych. |
| Odtworzenia i dniówki | `SessionRecorder` nadaje UUID. `PracticeSession` ma checkpoint, stan zakończenia i timeline; DAO zastępuje dniówki transakcyjnie. `SessionWriteQueue` przechowuje odzyskiwalne dane i ponawia zapis. | Wysyłaj kompletne zakończone lub odzyskane i ostatecznie zamknięte odtworzenia. Bez transferu checkpointów i kolejki lokalnej. Dniówki przenoś jako zwalidowaną część rekordu, z zachowaniem historycznych wartości. Projekcje UI liczone lokalnie. Dane niepełne lub o tym samym UUID i różnej treści do przeglądu. |
| Aktywności muzyczne | UUID, wiersz nadrzędny z czasem usunięcia i znormalizowane przedziały. | Przenoś jeden atomowy agregat z metadanymi, przedziałami, tombstone i powiązanym FIT. Dane czasowe traktuj jako niepodzielny agregat. |
| FIT | `FitActivityOrigin` ma unikalny klucz SHA-256 + ordinal, fingerprint, czasy, rozdzielczość i powód SummaryOnly. Tombstone zachowuje pochodzenie. | Klucz jest logiczną tożsamością dokładnego importu nawet przy dwóch UUID. Trwałe aliasy UUID, brak duplikacji licznika i brak wskrzeszenia wpisu. Szczegóły metadanych i notatki według zgody na zakres. Surowe FIT i dane zdrowotne pozostają poza synchronizacją. |
| Presety i sample | Preset ma UUID i zapis konfiguracji, referencja do własnego sampla po ID. Usunięcia presetów/sampli fizyczne. `CustomSampleRepository` trzyma metadane w Room i plik poza nim. | Tombstones w warstwie sync. Preset z brakującym samplem pozostaje w stagingu do dostarczenia zależności. Blob adresowany SHA-256, weryfikacja formatu i rozmiaru, atomowa publikacja według lokalnych reguł. Zachowaj UUID metadanych, bez łączenia dwóch nazw na podstawie wspólnego bloba. |
| Korekty grupowania | `GroupingCorrectionRow.sequenceNumber` jest lokalny i unikalny; kolejność rozstrzyga priorytet. | Osobny etap po odtworzeniach. Nowe korekty potrzebują kolejności przyczynowej z deterministycznym rozstrzyganiem remisów i referencji UUID. Zachowaj kolejność istniejącej bazy w bootstrapie. Projekcja lokalnej sekwencji z nowych rewizji wymaga migracji i testów zgodności grupowania, resetów i granic. |
| DataStore, widgety, statystyki | Ustawienia i preferencje są poza transakcją Room. Widgety mają lokalne ID i zakres. Wskaźniki są projekcjami. | Pozostaw lokalne BPM, konfigurację odtwarzania, strefę statystyk, cele i widżety w pierwszym etapie. Nic z sieci nie uruchamia odtwarzania ani nie podmienia bieżącej konfiguracji. |
| Backup/restore | Publiczne v1/v2/v3 oraz prywatne wersjonowane dzienniki i migawki przed/po. Restore zastępuje żywe dane, preferencje i pliki. | Nie przenoś credentiali, kursorów, kolejki sync ani SQLite. Pauzuj transfer i zakazuj apply podczas restore/recovery. Po COMMITTED oddzielna uzgodniona rekoncyliacja, bez inferowania usunięć z braku rekordów. |
| PROD/DEV | Oddzielne identyfikatory pakietu, wariant DEV również różni się zależnie od buildu. `allowBackup=false`. | Oddzielne tożsamości i allowlisty; protokół odrzuca mismatch wariantu przy parowaniu i synchronizacji. Testy na syntetycznych bazach. |

### Pierwszy zakres danych

Pierwszy transfer rzeczywistych danych obejmie **presety, których
konfiguracja nie wskazuje własnego sampla**. Replikuj utworzenie, zmiany
nazwy i konfiguracji, usunięcie oraz jawne przywrócenie. Wymagaj
kompatybilnego dekodera konfiguracji, wyświetl podgląd zanim dojdzie do
zapisu i nie aktywuj odebranego presetu automatycznie. Preset spoza zakresu
zostaje lokalnie. Jeżeli wcześniej udostępniony preset zacznie wskazywać
własny sampel, pokaż stan „lokalnie zmieniony, poza zakresem”; nie wysyłaj
konfiguracji ani sztucznego usunięcia. Prawdziwe usunięcie udostępnionego
UUID nadal propaguje tombstone. Przy ponownym wejściu presetu do zakresu
wymagaj zwykłego porównania rewizji.

Rozszerzenia osobnymi etapami: (1) zakończone odtworzenia i grupowanie po
ustaleniu kolejności korekt, (2) aktywności muzyczne i FIT z aliasami
oraz deduplikacją, (3) presety z własnymi samplami po kwalifikacji transferu
blobów. Początkowa zgoda na presety nie obejmuje historii, FIT ani plików.

Jedna instalacja utrzymuje wiele niezależnych relacji. Kursor i grant są
indeksowane relacją, nie globalnym „drugim urządzeniem”. Pilotaż ogranicza
zakres do bezpośrednio udostępnionej biblioteki presetów. Każdy transfer
wymaga zgody dla konkretnego peera. Pilot nie przekazuje dalej cudzych
rekordów jako nowych własnych. Rozszerzenie na propagację wieloskokową
wymaga osobnego modelu provenance, autoryzacji i propagacji usunięć.
W testach modelu co najmniej trzy zapisane tożsamości i nierównoczesne
sesje na osobnych kursorach, nawet jeśli test akceptacyjny obejmie
tylko dwa urządzenia.

### Trwałość i porządek zmian

1. **Model Room następnej wersji.** Proponowane tabele `sync_replica` (instalacja/epoka i licznik), `sync_record` (typ, stabilny klucz, rewizje, tombstones), `sync_outbox` (kolejność lokalnego dziennika, treść lub odwołanie do niezmiennej rewizji), `sync_peer_cursor` (epoka, ostatni potwierdzony ciągły offset), `sync_conflict` i aliasy FIT. Operacja ma identyfikator `(replicaId, counter)`, bazę przyczynową zapisaną jako ograniczony wektor wersji oraz typ i klucz rekordu. Każdy autor ma epokę instalacji i monotonny licznik transakcyjny. Czas odtworzenia pozostaje danymi domeny, czas urządzenia nie decyduje o kolejności ani wygranej. Przywracanie danych nie może cofnąć liczników lub odzyskać starej tożsamości.
2. **Wysyłka.** Po osobnej zgodzie na typy danych pierwsze połączenie pokazuje zakres, liczbę rekordów i konflikty, bez zastępowania bazy. Bootstrap skanuje indeksowane porcje z trwałym punktem wznowienia. Na czas rozpoczęcia backfillu włącz zapis nowych rewizji, odczyt porcji sprawdza istniejącą rewizję w krótkiej transakcji. Dane pobrane lub edytowane w trakcie bootstrapu nie znikają między snapshotem i kolejką. Po bootstrapie wymieniaj tylko rejestr od ostatniego ACK. Bez sieci wewnątrz transakcji i bez długiej transakcji czytającej nad historią.
3. **Komunikacja po mTLS.** `HELLO [protocol, variant, pairingId, replicaEpoch, supportedTypes]` → `SYNC_STATE [ack, resumeInfo]` → `CHANGES [firstOffset, operations]` ↔ `ACK [highestContiguous]`. `BLOB_REQUEST [hash, offset]` i `BLOB_CHUNK [hash, offset, bytes]` tylko dla zaakceptowanego odwołania. `END` / `ERROR [code]` kończą wymianę. Kolejka odrzuca luki i nieoczekiwane epoki. Nie przesyłaj zmian nieobjętych zgodą. Limity wstępne: 256 KiB na ramkę po autoryzacji, 64 rekordy na porcję w ramach budżetu bajtów, 64 KiB na fragment bloba, osobny ścisły limit ważnego rekordu (większy rekord składaj z fragmentów do ograniczonego stagingu z hashem), limit transferu i prywatnego stagingu na sesję oraz per typ ustalony po pomiarach. Bez ekspansji kompresji w v1. Dla wznowienia przyjmuj wyłącznie oczekiwany offset i ten sam hash.
4. **Odbiór i awarie.** Weryfikuj domenę, referencje, rozmiary i przestrzeń przed krótkim apply. Sprawdź grant jeszcze przy zatwierdzeniu porcji, po kolejce oczekujących zapisów odtworzeń. Wpisy domenowe, identyfikatory operacji, zapis konfliktów i kursor są trwałe atomowo. ACK wyślij dopiero po COMMIT. Po utracie ACK wysłanie ponowne rozpoznaje ten sam wpis. Powtórzenie identyfikatora z inną treścią zamyka kanał i pozostawia dowód diagnostyczny bez danych. Po ENOSPC sync wstrzymuje się i wznawia po zwolnieniu miejsca, bez uzależniania zapisu muzycznego od pojemności kolejki. Preferowane indeksowane metadane bieżącej rewizji i kompaktowanie outboxu z wyraźnym `RESYNC_REQUIRED`, gdy nie da się zachować ciągłości. Niespójność sync utrwala marker wymagający rekoncyliacji, nigdy pozorny ACK. Tam gdzie nośnik uniemożliwia jakikolwiek trwały zapis, obowiązuje istniejące recovery.
5. **Kompaktowanie.** Potwierdzony offset pozwala usuwać historię wysyłek. Nie usuwa rejestru skasowanych rekordów. Zbyt stary kursor daje `RESYNC_REQUIRED` i porównanie pełnego zakresu łącznie z rejestrem usunięć.

### Usunięcia po restore, długim offline i ponownym parowaniu

- **Trwały rejestr usunięć.** Dla synchronizowanego klucza zachowaj tombstone
  wraz z rewizją i historią granic przyczynowych niezależnie od kolejki
  wysyłkowej, grantów i przenośnego backupu. Nie stosuj TTL nawet po
  odłączeniu lub zmianie epoki. Policzone ACK skracają outbox, nie rejestr.
  Porównanie po utracie kursora wymienia, uzgadnia i utrwala pełny rejestr
  usunięć dotyczący zaakceptowanego zakresu, przed dopuszczeniem ofert
  żywych rekordów. Zachowuj też aliasy kluczy tam, gdzie później powstaną
  dla FIT. Lepsza retencja wymaga odrębnego protokołu.
- **Reguła odbioru.** Znany nagrobek blokuje każde zwykłe utworzenie,
  podmianę, import kopii czy edycję tego samego klucza. Nowa epoka, starszy
  ACK ani późniejszy zegar nie uchylają tej bariery. Odzyskanie danych
  tego samego klucza wymaga jawnego `RESTORE` bazującego na wszystkich
  znanych rewizjach usunięcia oraz potwierdzonego świadomego działania
  użytkownika. Przy nowym konkurującym nagrobku bez pokrycia przez tę bazę
  rekord pozostanie ukryty i wymaga decyzji. Zachowaj historię nagrobków
  także po przywróceniu. Rejestrowanie usunięć rozpoczyna się przy
  włączeniu synchronizacji i trwa podczas okresów offline.
- **Przywrócenie backupu na tej samej instalacji.** Przed startem zamknij
  sesję i trwale zapisz stan blokady replikacji powiązany z dziennikiem
  restore. Zachowaj rejestr usunięć i bieżące rewizje w prywatnym stanie
  poza zakresem zastępowanym przez restore. Potwierdź to dla ścieżek
  COMMITTED i rollback, także po przerwaniu procesu. Po COMMITTED porównaj
  kopię z zachowanymi rewizjami. Pasującą zachowaną żywą rewizję można
  zachować. Rekord z tombstone, rozbieżnością albo niepewnym źródłem
  trafia do lokalnej kwarantanny do świadomej decyzji. Kopia nie staje się
  serią nowych operacji create i brak wiersza nie staje się delete.
  Dopiero rekoncyliacja odblokowuje sync. Przy braku lub uszkodzeniu
  rejestru pozostaw transfer zablokowany zamiast tworzyć pusty synchronizowany
  zbiór o dotychczasowej tożsamości.
- **Długi offline i ponowne parowanie.** Znane relacje mogą kontynuować
  od potwierdzonego kursora wyłącznie w tej samej epoce i w zachowanym
  zakresie zmian. Przy ponownym parowaniu nowy grant nie usuwa
  tombstones. Nowy grant, epoka lub nieznany kursor oznacza pełne
  porównanie z rejestrem, zanim jakakolwiek zaległa żywa rewizja zostanie
  zapisana. Dane odzyskane ze starego backupu na nowej instalacji nie
  otrzymują automatycznie wiarygodnej historii modyfikacji.
- **Granica gwarancji.** Urządzenia offline nie wiedzą o jeszcze
  niedostarczonych usunięciach. Rozbieżność ustępuje po wymianie nagrobków.
  Jeśli żadna dostępna replika nie zachowała usunięcia, stara kopia
  domenowa nie pozwala go odtworzyć. Przy nowej instalacji ze starej
  kopii i nieudokumentowanej historii domyślnie nie publikuj takich
  rekordów w sync. Podgląd wymaga jawnego dopuszczenia wybranych pozycji
  jako importu po porównaniu. Nie obiecujemy uniwersalnego odtworzenia
  nieznanego nagrobka ani automatycznego wykrycia dwóch różnych UUID.

### Konflikty i pierwsze połączenie

- Identyczny klucz i kanoniczna treść to jeden rekord. Odtworzenia już utrwalone są niezmienne w synchronizacji. Dwie różne treści pod tym samym UUID trafiają do kolejki konfliktów i bieżący rekord pozostaje używalny. Dwa różne UUID historycznie oznaczające potencjalnie to samo ćwiczenie są tylko kandydatami do ręcznego przeglądu.
- Jeżeli jedna rewizja jest przyczynowym następcą drugiej, zastosuj nowszą rewizję. Równoległe edycje zachowaj obie i pokaż podgląd. UI wybiera wersję lub świadomie składa opis; wynik zapisuje nową rewizję, której baza pokrywa obie. Stabilny, deterministyczny wybór widocznej wersji roboczej dla niesprzecznego startowego widoku wymaga akceptacji. Wątpliwe zmiany czasu i metadane FIT nigdy nie są automatycznie składane z dwóch wersji.
- Równoległe usunięcie i edycja: proponowane ukrycie w statystykach przez tombstone z zachowaniem kopii edycji do odzyskania. Świadome przywrócenie musi bazować na nagrobku i zachować ID. Stare operacje go nie uchylają.
- FIT: ten sam identyfikator importu na dwóch urządzeniach prowadzi do jednego aktywnego agregatu, z aliasem i zachowaniem dostępnych rewizji zgody. Zachowaj lokalny UUID istniejącego wpisu i zapisuj odwołania sync do klucza logicznego, aby różne UUID po obu stronach nie naruszyły unikalności. Inne pliki z podobnymi czasami lub fingerprintem pozostają możliwymi duplikatami. Niespójne oryginalne metadane są konfliktem do przeglądu.
- Próba zmiany/usunięcia danych po błędzie autoryzacji nie dociera do DAO. Cofnięcie dostępu nie usuwa już odebranych danych. Opuszczony peer nie może automatycznie wrócić przez stare zaproszenie ani wymusić przesłania pełnej historii.

## Makieta konfiguracji

> - **Ustawienia / Synchronizacja lokalna**
> - Wyłączona · **Włącz synchronizację**
> - **Dodaj urządzenie** → **Pokaż QR lub kod** | **Dołącz**
> - **Dołącz** → urządzenia w pobliżu | **Skanuj QR** | **Wpisz kod** | **Podaj adres**
> - **Potwierdź na obu urządzeniach** → widoczny ten sam identyfikator próby · **Potwierdź** / **Anuluj**
> - **Pierwsza synchronizacja** → typy danych, liczby i podgląd konfliktów · **Synchronizuj**
> - **Sparowane urządzenie** → ostatni wynik, oczekujące zmiany, **Synchronizuj teraz**, **Odłącz**

Odmowa zgody na LAN zostawia widoczną instrukcję i działające lokalne funkcje. Kod wpisuje się w aplikacji, z zachowaniem zer. Ekran wyjaśnia obustronną zgodę, odłączenie i brak sieci. Konflikty pokazują oba warianty i ostrzegają o zmianie czasu/statystyk. Dane diagnostyczne są lokalne i ograniczone.

## Plan po zaakceptowaniu projektu

| Bramka | Zakres i kryteria |
| --- | --- |
| S0 (ten dokument) | Zatwierdzenie zakresu danych, zagrożeń, strategii konfliktów i zezwoleń platformy. |
| S1a, izolowana kwalifikacja po zgodzie | BC 1.87 i niezależne wektory profilu J-PAKE, w tym R3, zera w kodzie i pomylone role; fuzz dekodera i dowodów, zmiana pinu/portu/kontekstu; API 26/35 z D8/R8 oraz pomiary czasu, pamięci i APK. SBOM, licencje i przegląd kryptograficzny przed przyjęciem zależności. Wektory RFC 9382 tylko jeśli wróci decyzja o Pakery. |
| S1b, Android i on-boarding po zgodzie | Keystore/TLS na API 26, 35, 37; obce urządzenie, mDNS spoofing, podszywanie się pod sparowane urządzenie, błędny kod, replay, MITM, cofnięcie, przerwanie i restart każdej fazy, zerwanie drugiego TLS, zerwanie po jednej zgodzie i po jednym commicie, zgon procesu, niepoprawne wznowienie, blokada przed wzajemną gotowością. Przejście w tło, zmiana sieci i wyłączenie muszą zamknąć wszystkie listenery. DHCP, IPv4/IPv6, odmowa i cofnięcie LAN, radio/offline, router z izolacją i bez GMS. Testy dostępności, kamery opcjonalnej i ręcznego adresu. |
| Kolejne etapy replikacji | Najpierw migracja i sztuczny transport. Test trzeciego zapamiętanego peera i niezależnych kursorów, równoległych prób z drugim połączeniem, cofnięcia podczas apply i przerwania zapisu. Pierwsze dane to presety bez sampli, potem historia, FIT i bloby etapami. Regresje: stary backup sprzed delete, zaległe edycje po długim offline, utrata kursora, ponowne sparowanie, brak wszystkich kopii rejestru, ENOSPC oraz restart przed i po COMMITTED. Zachować odczyt starych kopii v1/v2/v3 i brak zagłodzenia checkpointów. |

### Decyzje do akceptacji

1. Decyzja o rozpoczęciu izolowanego S1b po wynikach kwalifikacji preferowanego BC J-PAKE. Zob. [wyniki kwalifikacji S1a](SYNC-1.4-S1A-QUALIFICATION.md). Przegląd profilu przewodowego, powiązania z TLS, polityki ważności certyfikatu przy złym zegarze i limitów przed akceptacją zależności. Pakery jest alternatywą wymagającą osobnej decyzji.
2. Jedna sesja na instalację z wieloma zapamiętanymi urządzeniami. Zatwierdzić okno pracy w widocznym UI oraz decyzję o uprawnieniu LAN po próbach pickera dla obu ról.
3. Zatwierdzić pilotaż presetów bez własnych sampli. Osobne zgody na historię, FIT, bloby i ewentualne przekazywanie cudzych operacji.
4. Równoległe konflikty: podgląd i zachowanie obu wersji, zasada delete-wins w widoku do świadomego przywrócenia oraz wybór widocznej rewizji roboczej.
5. Zatwierdzić model kwarantanny i świadomego importu po utracie rejestru usunięć, brak TTL nagrobków w pierwszej wersji oraz limity stagingu po pomiarach.

**Na tym kończy się analiza.** Wszystkie zgodności bibliotek i platformy są hipotezami do kwalifikacji S1. Rozpoczęcie implementacji wymaga wspólnego przeglądu.
