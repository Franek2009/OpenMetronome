# OpenMetronome 1.4 — kwalifikacja S1b

Aktualną macierz po zmianie stanowiska oraz plan zamknięcia brakujących bramek zawiera [raport platformowy S1b](SYNC-1.4-S1B-PLATFORM.md).

**NO-GO do S2.** Próby potwierdziły transport i odcięcie danych w kwalifikowanych przypadkach. Do zamknięcia pozostają pełna próba pośrednika z fałszywym ogłoszeniem, przełączenie sieci podczas bezpośredniego mTLS oraz odbiór trybu API 36 i lokalnej topologii API 26.

Projekt odniesienia to [draft PR #66](https://github.com/Franek2009/OpenMetronome/pull/66). Próba używa BC 1.87, J-PAKE NIST_3072/SHA-256 i kodeka S1a. Manifest sondy ma target 37. Testy były wykonywane na osobnych AVD w przestrzeni sieciowej hosta zawierającej tylko loopback. W sieci wirtualnej działały wyłącznie emulatory. Most ADB używał dedykowanego serwera i tymczasowych mapowań. Wymienianym rekordem była liczba `42`. Bez zmian aplikacji i globalnej konfiguracji hosta.

## Platformy i transport

| Scenariusz | Stan | Dowód |
| --- | --- | --- |
| API 26 ↔ 35, most TCP, TLS 1.2 ECDHE/ECDSA + AES-GCM | PASS | `final-tls12-driver.log` oraz `final-tls12/numeric-*.log`. Próba przed zmianą kolejności bindowania listenera. |
| API 26 ↔ 37, most TCP, TLS 1.2 | PASS | `readiness-tls12-driver.log`. Końcowa sonda, wszystkie asercje. |
| API 35 ↔ 35, bezpośrednio IPv4, TLS 1.3 | PASS | `ipv4-tls13-driver.log`. Końcowa sonda, wszystkie asercje. |
| API 35 ↔ 35, bezpośrednio IPv6, TLS 1.3 | PASS | `ipv6-tls13-driver.log`. Ręczny adres w wirtualnej sieci, parowanie numeryczne, QR i ponowne połączenia. Zakres bez IPv6 link-local z identyfikatorem strefy. |
| API 35 ↔ 37, bezpośrednio IPv4, TLS 1.3 | PASS | `ipv4-api37-granted-driver.log`. Końcowa sonda, wszystkie asercje. |
| API 37, cofnięte uprawnienie LAN w aplikacji target 37 | PASS | `ipv4-api37-denied-driver.log` i `api37-fresh-revoked.txt`. Aplikacja nie doszła do PAKE. W tym samym czasie ICMP z powłoki AVD dochodził do hosta. |
| DNS-SD z API 35 i 37, obie role | PASS | `nsd-api37-fresh/` i `nsd-api37-host/`. Rzeczywista rejestracja i rozpoznanie portu przez NsdManager. |
| DNS-SD na API 37 po cofnięciu uprawnienia LAN | PASS | `nsd-api37-permission/`. Rozpoznanie niedostępne po cofnięciu. Ta sama para po przywróceniu zgody rozpoznała ogłoszenie. |
| DNS-SD między dwoma API 35 po wcześniejszym wyłączeniu Wi-Fi na jednym AVD | BLOCKED | `nsd-api35-final/`. Peer nie odzyskał dostępu do Wi-Fi. API 35 zaliczyło obie role w próbie z API 37. |
| DNS-SD na pierwotnym obrazie API 37 | BLOCKED | `nsd/post-attempt.txt`. `system_server` otrzymał SIGABRT w grafice emulatora. Wi-Fi przestało działać. Świeży AVD przeszedł późniejszą próbę. W kolejnych przełączeniach sieć wirtualna ponownie wykazała niestabilność, co zablokowało przygotowanie jednej sprawnej trójki AVD do próby aktywnego pośrednika i fałszywego ogłoszenia. |
| API 26, bezpośrednia sieć i DNS-SD | BLOCKED | Użyty obraz API 26 działał w osobnej podsieci. Pełne połączenie przeszło przez prywatny most TCP. |
| API 36, zachowanie opt-in ochrony LAN | BLOCKED | Zainstalowano obraz API 36. Wynik późniejszej próby opisano w sekcji domknięcia. Udokumentowany tryb testowy Androida 16 i działanie target 37 to odrębne przypadki. [Ochrona LAN w Androidzie](https://developer.android.com/privacy-and-security/local-network-permission) |

## Bezpieczeństwo w pierwszej iteracji S1b

| Scenariusz | Stan | Dowód i granice |
| --- | --- | --- |
| Keystore P-256, nieeksportowalny klucz, poprawny kod z zerami i obustronne R3 | PASS | `numeric-*.log` w końcowych przebiegach. |
| Błędny kod, inny pin ogłoszony w bootstrapie, obce urządzenie | PASS | Błędny kod odpadł przed R3. Pin ogłoszony przez gospodarza w obu kontekstach może przejść PAKE, lecz certyfikat o innym SPKI odrzuca mTLS. Próba bez relacji nie przechodzi lokalnej bramki. |
| Podmiana klucza po sparowaniu w obu rolach | PASS | `changed-host-key` i `changed-client-key`. Rzeczywista próba handshake z innym kluczem, bez przyjętego rekordu. |
| Zmieniony kontekst PAKE i replay ramek PAKE | PASS, S1a | Niezależne wektory i mutacje CBOR w dołączonej kwalifikacji S1a. Pełny pośrednik na połączeniu S1b pozostaje osobną próbą. |
| QR z losowym sekretem 256 bitów, replay zaproszenia i wygaśnięcie | PASS | `qr`, `qr-replay`, `qr-expired`. Wymiana zawartości QR przez testowy sterownik. Jeden endpoint w sondzie. |
| Błędny zegar i nieważny certyfikat o zgodnym SPKI | PASS | `bad-clock` wstrzykuje datę do walidatora, bez zmiany zegara systemowego. `qr-expired-leaf` używa wygasłego certyfikatu przypiętego w zaproszeniu. |
| Budżet PAKE po obu stronach | PASS, bramka wstępna | `host-budget` i `peer-budget`. Zasiano wyczerpany licznik i sprawdzono brak `pake_started`. Licznik jest sprawdzany przed instancją BC. Próba nie kwalifikuje współbieżności, obejść budżetu przy restartach ani wszystkich okien czasowych. |
| Jednostronna zgoda, przerwanie przed mTLS, brak commitu | PASS | `denied`, `before-tls` i `commit-lost`. Nowy proces odczytuje utrwalony stan. Żaden przypadek nie dopuszcza danych. |
| Utrata ostatniego potwierdzenia | PASS | `last-commit-lost`. Po restarcie stan lokalny `ACTIVE/PREPARED`, bez przyjęcia rekordu po żadnej stronie. |
| Rekord przed obustronną autoryzacją | PASS | `early-data`: faktycznie wysłano liczbę w miejscu komunikatu zgody. Peer odrzucił typ ramki. Próby z pominiętą lub niepełną zgodą nie przechodzą bramki sync. |
| Reconnect i cofnięcie dostępu | PASS | Dwa nowe połączenia z pełną walidacją pinu po każdej stronie. Po cofnięciu lokalny grant odrzucił kolejną sesję. Nie kwalifikuje przerwania już trwającej sesji. |
| Pełny handshake w każdym z badanych reconnectów | PASS | Każde gniazdo dostało osobny SSLContext. Na API 29+ sonda wyłączyła tickety przez publiczne API. Na każdym zaakceptowanym mTLS działał callback sprawdzenia certyfikatu po obu stronach. Uzasadnienie ograniczone do kwalifikowanych konfiguracji, bez testu umyślnie ponownie użytego kontekstu lub 0-RTT. |
| Nasłuch przy przejściu w tło, wyłączeniu, uśpieniu i utracie Wi-Fi na API 35 | PASS, odrębna sonda | `lifecycle-ipv6-loopback-driver.log`, `lifecycle-api35/`. Rzeczywiste próby TCP do gniazda zarządzanego przez Activity. Log power wykazał `Dozing`. Brak kwalifikacji zablokowanego ekranu z PIN-em, aktywnego mTLS, portów sparowanych oraz odzyskania sesji na innej sieci. |
| Aktywny pośrednik i fałszywe ogłoszenie z testem całego łańcucha odkrycia i autoryzacji | BLOCKED | Niezależne dowody DNS-SD i odrzucenia fałszywego pinu. Brakuje jednej próby z trzecią instalacją i przepięciem endpointu po discovery. |
| Restart w każdej istotnej fazie i sprzątanie PREPARED po wygaśnięciu | BLOCKED | Zbadano kontrolowane zerwania oraz ponowny odczyt trwałych stanów. Nie wykonano ubicia procesu w każdym punkcie zapisu i testu polityki sprzątania nieaktywnych wpisów. |
| Cykl życia aktywnego szyfrowanego połączenia, blokada ekranu, odnowienie listenerów | BLOCKED | Test Activity obserwuje port na loopback. Nie obejmuje aktywnego gniazda aplikacyjnego ani prawdziwej zmiany identyfikatora sieci. |

## Początkowe niezaliczone próby

- **FAIL, historyczny build sondy:** konfiguracja klucza bez `DIGEST_NONE` kończyła mTLS po poprawnym R3. `alias-verified/numeric-*.log` zachowuje ten wynik.
- **FAIL, historyczny przebieg przez most:** etap po R3 zamknął się przed walidacją pinu. `tls13-bridge/bootstrap-pin-*.log` zachowuje ten wynik. Końcowa kolejność bindowania przeszła pełne przebiegi `readiness-tls12`, `ipv4-tls13` i `ipv4-api37-granted`.
- **FAIL, historyczny sterownik cyklu życia:** sprawdzał IPv4, gdy listener był na `::1`. Zdiagnozowano przez listę nasłuchów. Właściwy test `lifecycle-ipv6-loopback-driver.log` zaliczył kolejne scenariusze.

## Diagnozy i warunki dalszej kwalifikacji

1. **Klucz Keystore musi obsłużyć podpis skrótu obliczonego przez Conscrypt.** Początkowa sonda z samymi digestami SHA zatrzymywała się po obustronnym R3 podczas pierwszego mTLS. Samo odfiltrowanie aliasu dla RSA nie pomogło. Użycie nowego klucza P-256 z `DIGEST_NONE` i `DIGEST_SHA256` umożliwiło handshake bez zmiany kryptografii TLS lub sprawdzania SPKI. To odrębny klucz wyłącznie do tożsamości TLS. Do produkcji trzeba jeszcze przyjąć dokładny profil walidacji liścia, okres ważności i sposób odnowienia. Sonda sprawdza pin, ważność, typ EC i rozmiar pola. Jej własne generowanie wymusza secp256r1. [Conscrypt, upcall podpisu EC](https://android.googlesource.com/platform/prebuilts/fullsdk/sources/%2B/refs/heads/androidx-constraintlayout-release/android-35/com/android/org/conscrypt/CryptoUpcalls.java)
2. **Port mTLS musi istnieć po uwierzytelnieniu bootstrapu, zanim peer podejmie połączenie.** Jeden przebieg przez most zamknął gniazdo z EOF przed callbackiem walidatora. Końcowa sonda wiąże port po uwierzytelnieniu, zanim host zamknie socket bootstrapu. Klient czeka na ten koniec. Połączenie nadal wymaga obustronnych pinów i wiązania sesji. Szczegóły bariery gotowości oraz ramki kontrolne sondy pozostają do przeglądu przed zamrożeniem specyfikacji.
3. **Zgody nie są transakcją rozproszoną.** Każda strona zapisuje stan atomowo lokalnie. Pomyślny commit jednej strony nie daje dostępu. Sonda po ponownym mTLS wymaga lokalnego `ACTIVE` i wzajemnego READY z sid i hashem kontekstu. Docelowy grant wymaga też obu jawnych zgód, obu pinów i pokolenia cofnięcia. Sonda przechowuje jedną relację testową, a nie docelowy rejestr wielu peerów. Działa na preferencjach, bez implementacji polityki retencji, odnowienia i współbieżnych zmian.
4. **Uprawnienie LAN jest niezależne od pozytywnego wyniku TLS.** Sonda potwierdziła odmowę TCP po cofnięciu uprawnienia na API 37 oraz DNS-SD przy zgodzie po odtworzeniu środowiska. W API 36 opt-in był innym mechanizmem. Testowa zgoda była zmieniana przez ADB. Brakuje odbioru systemowego dialogu zgody i zachowania w trakcie już otwartej sesji. [Android LAN](https://developer.android.com/privacy-and-security/local-network-permission)

## Pomiary

Jedna obserwacja na rolę i konfigurację, bez prób estymacji percentyli. `duration_ms` to monotoniczny czas wewnątrz procesu sondy od startu akcji, w tym Keystore, oczekiwanie na drugą stronę, PAKE, TLS i zapisy zgód. Sterownik startuje role z odstępem, dlatego czas gospodarza nie jest niezależną miarą kosztu kryptografii. PSS to `Debug.getPss()` przed i po akcji, bez próbkowania szczytu.

| Poprawne parowanie numeryczne | Gospodarz ms / PSS KiB | Dołączający ms / PSS KiB |
| --- | --- | --- |
| 26 ↔ 37, TLS 1.2 przez most | 787 / 9547 → 11860 | 350 / 24559 → 28409 |
| 35 ↔ 35, bezpośrednie IPv4 | 720 / 25312 → 27883 | 419 / 24375 → 27585 |
| 35 ↔ 35, bezpośrednie IPv6 | 625 / 12861 → 27582 | 293 / 24205 → 27115 |
| 35 ↔ 37, bezpośrednie IPv4 | 583 / 25246 → 27846 | 295 / 24392 → 27824 |

APK sondy D8 ma 2 257 293 B, a osobny APK cyklu życia 12 685 B. To rozmiary testowych APK. Przyrost wynikający z biblioteki i różnicę między D8/R8 zmierzono porównawczo w S1a. W tym etapie nie wyznaczono szczytu PSS ani rozmiaru potencjalnego APK produkcyjnego.

## Następny krok

Dokończyć w izolacji pełny scenariusz fałszywego ogłoszenia z trzecią instalacją oraz próby ubicia i odzyskania na granicach trwałych zapisów. Związać obsługę zmian sieci, stanu ekranu, zgody LAN i cofnięcia dostępu z zamykaniem **wszystkich** gniazd, z dowodem dla już zalogowanego połączenia. Zakwalifikować ponowne parowanie po asymetrycznym stanie, politykę budżetów po restarcie, certyfikaty oraz pozostałe platformy. Dopiero wtedy ponownie ocenić GO do integracji. Presety, historia i dane rzeczywiste pozostają poza sondą.

## Dowody i sprzątanie

`REPRODUCE.md` opisuje uruchomienie. `SHA256SUMS` identyfikuje dokładne APK i bibliotekę, a logi zawierają wyniki pozytywne, odrzucenia i próby zablokowane. Archiwum zawiera źródła, sterowniki, raport i dołączony, wcześniej przygotowany pakiet S1a z wektorami. Klucze, zaproszenia, stan AVD i pliki ADB pozostają poza archiwum. Po próbach zatrzymano wszystkie AVD i oba prywatne serwery ADB sondy.

## Celowane domknięcie S1b

| Scenariusz | Stan | Dowód i granice |
| --- | --- | --- |
| Cofnięcie dostępu do peera i wyłączenie synchronizacji przy aktywnym mTLS | PASS | API 26/35, TLS 1.2. Po odcięciu bramki nie przybyło trwałych zapisów ani ACK. Po cofnięciu grantu kolejne połączenie odrzuciła lokalna autoryzacja. Sterownik dostarcza jawne komendy testowe poza transportem. |
| Przejście w tło i uśpienie przy aktywnym mTLS | PASS | API 26/35. Stan systemu `Asleep`, sygnał Activity, zakończony socket i stabilny licznik utrwalonych rekordów. Próba ekranu z ustawionym PIN-em jest BLOCKED. |
| Utrata Wi-Fi przy aktywnym mTLS | PASS z ograniczeniem | API 35/36, TLS 1.3. Utrata rzeczywistego Wi-Fi zamknęła aplikacyjny kanał mTLS biegnący po prywatnym moście. Dzięki temu peer mógł wykryć aktywne zamknięcie mimo niezależnej łączności TCP. Przełączenie na inną sieć i bezpośredni kanał pozostają BLOCKED. |
| Cofnięcie uprawnienia LAN przy aktywnym mTLS | PASS na API 37 | Bezpośrednie IPv4, TLS 1.3 z API 36. Android zakończył proces hosta, a peer dostał błąd gniazda. Po ponownym uruchomieniu host zachował dokładnie jeden rekord, zgodnie z jedynym odebranym ACK. |
| Zabicie procesu przy trwałych granicach | PASS 5/5 | Zewnętrzny `am force-stop` po markerze sondy. Przed PREPARED zachowano `none/PREPARED`, po PREPARED `PREPARED/PREPARED`, po wysłaniu commitu i przed ACTIVE `PREPARED/ACTIVE`, po ACTIVE z utraconym ostatnim potwierdzeniem `ACTIVE/PREPARED`. Wszystkie konfiguracje odrzuciły próbę wymiany rekordu po nowym uruchomieniu. Próby objęły granice zapisu, bez symulowania awarii nośnika podczas fsync. |
| Ponowna walidacja w tym samym procesie | PASS | API 26/35, TLS 1.2. Dwa nowe połączenia, dwa wywołania walidatora SPKI na stronę i dwie wymiany testowego rekordu dla wciąż aktywnego grantu. Osobna próba cofniętego grantu odrzuciła reconnect. Wariant z wymuszeniem celowo współdzielonego cache biletów nie został zakwalifikowany. |
| Pełna próba MITM z podstawionym ogłoszeniem | BLOCKED | Dostępne są osobne dowody odrzucenia innego SPKI, działania NsdManager i odmowy rekordów przed READY. Brakuje kompletnej próby od wykrywania do odrzucenia podmienionej tożsamości i danych z trzecią instalacją. Dwie z trzech nowszych instancji utraciły połączenie Wi-Fi. Samo przekazanie zaszyfrowanych pakietów nie spełnia warunku złamania mTLS. |
| Bezpośredni LAN i DNS-SD API 26 | BLOCKED | Stary WLAN miał adres w innej wirtualnej podsieci. Prawdziwy ping z API 35 zwrócił `Destination Net Unreachable`. Prywatne przekierowanie TCP potwierdza TLS, a nie wykrywanie multicast. |
| Ochrona LAN API 36 | BLOCKED | Początkowa bezpośrednia łączność działała. Po wymaganym restarcie obraz potwierdził flagę `RESTRICT_LOCAL_NETWORK`, lecz `wlan0` pozostało DOWN także po jednym zimnym starcie. Brak wyniku odmowy i przywrócenia dostępu przez `NEARBY_WIFI_DEVICES`. [Procedura Androida 16](https://developer.android.com/about/versions/16/behavior-changes-16#local-network-protections) |

### Zmiany wynikające z prób

- W początkowej sondzie na API 26 wywołanie `SSLSocket.close()` bezpośrednio w `onPause()` powodowało `NetworkOnMainThreadException`. Po poprawce sonda zamyka bramkę zapisu i ACK przed przekazaniem zamknięcia TLS na wątek roboczy. Ponowiono powiązane próby. Produkcyjny projekt powinien serializować decyzję o zapisie, ACK i cofnięciu dostępu bez blokowania UI dyskiem ani siecią.
- Poświadczenie LAN i stan sparowania to odrębne warunki. Po restarcie procesu grant lokalny nie wystarcza do ponownego otwarcia kanału. Proces ponownie sprawdza dostęp systemowy.
- `DIGEST_NONE` upoważnia do obsługi podpisu skrótu wewnątrz integracji Conscrypt z Keystore. Wymaga osobnego, nieeksportowalnego klucza TLS. Protokół ani lokalny interfejs aplikacji nie udostępniają operacji podpisywania danych dostarczonych przez peera.
- Następne próby wymagają trzech sprawnych instalacji na wspólnej sieci emulatorów, obrazu API 36 zachowującego połączenie po opt-in i środowiska udostępniającego starszemu API 26 multicast i bezpośrednią trasę. Bezpośrednia próba przełączenia sieci powinna obserwować oba gniazda i stan trwały. Próba ma korzystać z jednorazowych danych i być odizolowana od LAN hosta.

Źródła S1a/S1b są dostępne w [draft PR #67](https://github.com/Franek2009/OpenMetronome/pull/67). Zestaw obejmuje oracle, jawnie syntetyczne wektory, kod Java, manifesty sond i sterowniki. Klucze, zaproszenia, stan AVD, raporty zawierające lokalne ścieżki i testowe binaria pozostają poza repozytorium.

## Regresje po audycie kodu

| Próba | Stan | Wynik |
| --- | --- | --- |
| Zamknięcie bramki przy zatrzymanym zapisie i zatrzymanym ACK | PASS, JVM | Deterministyczne bariery zatrzymały worker przed zakończeniem operacji. Wątek zamykający i przerwanie transportu nie czekały na worker. Nie przyjęto po zamknięciu żadnej nowej operacji zapisu ani ACK. Zapis przyjęty przed zamknięciem może się zakończyć bez potwierdzenia. Bajtów już wysłanych nie można wycofać. |
| Wyłączenie synchronizacji i cofnięcie dostępu, także przy błędzie trwałego zapisu | PASS, JVM i API 26/35 | Przed otwarciem listenera gospodarz utrwalał `ARMED`. Po udanej zmianie nowy proces widział `DISABLED` albo `REVOKED`. Po wstrzykniętej awarii widział `ARMED`. We wszystkich czterech wariantach odmówił otwarcia listenera po restarcie. To test kontrolowanej odmowy zapisu, bez symulowania fizycznej awarii systemu plików. |
| Timeout całej wolnej ramki i handshake | PASS, JVM | Rzeczywiste gniazda w izolowanym loopbackie. Limit 500 ms przerwał wolną ramkę oraz handshake po około 0,5 s przy `SO_TIMEOUT` ustawionym na 2,5 s. Sonda Android dodaje absolutny deadline i ponownie przechodzi parowanie. Brak celowanej próby powolnego ruchu na Conscrypt. |
| Równoległy budżet PAKE i restart | PASS, JVM | Z 32 żądań dopuszczono 5 w jednym oknie zaproszenia. Nowa instancja zachowała stan. Zmiana licznika rozruchu nie odnowiła dostępu przy wyczerpanym budżecie globalnym. Uprawnienie do PAKE wymaga udanego trwałego zapisu przed obliczeniami. Brak próby wyścigu dwóch procesów Android. |
| Rzeczywiste wznowienie TLS 1.2 ze współdzielonym cache | PASS, JVM | Wymuszono użycie istniejącej sesji i potwierdzono jej ID po obu stronach. Zamknięty grant nie dopuścił rekordu. Sonda Android nadal używa świeżego kontekstu. Wymuszanie wznowienia na Conscrypt i TLS 1.3 pozostają odrębnymi próbami. |
| Ścisły profil P-256, zaproszenie RAM | PASS, JVM | Odrzucono drugą krzywą 256-bitową i punkt poza krzywą. Zaproszenie wygasa na monotonicznej granicy, jest jednokrotne i nie utrzymuje sekretu po zużyciu. Test transportowy QR nadal używa osobnej syntetycznej ścieżki przenoszenia zaproszenia między procesami. |

### Granice i decyzje przed S2

- **Błędy sondy.** Stara bramka trzymała monitor podczas zapisu i wysyłki. Blokada uprawnień jest teraz niezależna od tych operacji, a zamykanie transportu odbywa się poza wątkiem UI. Niepewnego zapisu cofnięcia nie wolno oznaczać jako trwałego sukcesu. W sondzie nieoczekiwane zakończenie pozostawia `ARMED` i wymaga jawnego odzyskania. Próba nie kwalifikuje docelowego UI ani atomowości wielourządzeniowej.
- **Ograniczenia sondy.** Otwarte są testy z aktywnym pośrednikiem TCP i złożony scenariusz fałszywego ogłoszenia DNS-SD. Poprzednie odrzucenia fałszywego SPKI i pozytywne discovery są niezależnymi testami. Otwarte są też limit wolnych handshake na Conscrypt oraz wymuszone wznowienie w tym providerze. W kolejnym izolowanym odbiorze należy sprawdzić, czy kandydat z nieufnego wykrywania nie może uzyskać danych ani wpłynąć na utrwalony stan. Weryfikacja obejmuje oba prawdziwe endpointy i rejestrowanie odmów bez logowania danych sesji.
- **Ograniczenia środowiska.** Nie powtarzano topologii z niedostępnym API 26 ani niestabilnym Wi-Fi API 36. Minimalny odbiór fizyczny po osobnej zgodzie wymaga urządzenia API 26, urządzenia API 36 z obrazem obsługującym opt-in, drugiej bezpiecznej sieci testowej i sparowanego peera. Na API 26 sprawdzić bezpośrednie IP i NsdManager, a na API 36 porównać odmowę surowego TCP po opt-in i restarcie z działaniem po przyznaniu `NEARBY_WIFI_DEVICES`. Na oddzielonym od produkcji zestawie sprawdzić PIN i przełączenie między dwiema sieciami w trakcie aktywnego mTLS, z porównaniem ACK i trwałych danych.
- **NO-GO do S2.** Zaliczono celowane regresje bramki i trwałości. Zakończenie kwalifikacji wymaga brakujących dowodów dotyczących aktywnego pośrednika, fałszywego DNS-SD i platform. Kryptografia i architektura główna pozostają bez zmian.

## Celowana próba TCP po audycie

**PASS w izolowanym układzie OpenSSL 4.1.1.** Dwie nogi TCP na loopbackie w prywatnej przestrzeni nazw połączyły kontrolowane endpointy z wzajemnym TLS 1.3 i odrębnymi certyfikatami. Przezroczyste przekazanie poprawnego, syntetycznego rekordu zakończyło się ACK. Pośrednik zmienił bit następnego zaszyfrowanego rekordu. Odbiorca zgłosił błąd warstwy rekordów przed dostarczeniem danych, a nadawca odebrał fatalny alert `bad_record_mac` bez ACK. Sonda używała wyłącznie własnych endpointów i jednorazowych danych.

**BLOCKED dla pełnego scenariusza Android/Conscrypt.** Powyższy wynik dowodzi integralności badanego przepływu OpenSSL. Nie zamyka próby w tym samym przebiegu od fałszywego DNS-SD przez podmianę tożsamości i kwalifikację Conscrypt aż do odmowy zapisu przez aplikację. Wcześniejsze, oddzielne testy Conscrypt zachowują własne wyniki. Nie powtarzano topologii emulatorów. Pozostałe warunki S1b i NO-GO do integracji sieciowej oraz produkcyjnej pozostają w mocy. Dozwolony izolowany S2 korzysta wyłącznie z transportu pamięciowego.
