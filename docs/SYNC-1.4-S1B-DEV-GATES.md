# S1b — bramki izolowanej integracji DEV

Poniższy odbiór obejmuje osobny APK sondy S1b i syntetyczne rekordy. Silnik replikacji oraz wydania OpenMetronome pozostały poza testem. Ponowne połączenie obu komponentów w `syncDevDebug` wymaga osobnej decyzji. Obowiązuje **NO-GO do produkcji, sieci użytkownika i jego danych**.

## Środowisko i dowody

Użyto trzech nazwanych AVD w kolejności API 35/36/35. Każdy miał osobny adres testowego Wi-Fi. Przestrzeń hosta zawierała tylko interfejs loopback, prywatny ADB i środowisko emulatorów, bez trasy do LAN użytkownika. Na API 36 włączono opt-in ochrony LAN dla pakietu sondy, zrestartowano testowy system i potwierdzono ponownie skojarzenie z testowym AP. Nie ponawiano problematycznych konfiguracji API 26 i 37. [Konfiguracja i źródła sond](https://github.com/Franek2009/OpenMetronome/pull/67)

| Próba | Wynik | Dowód |
| --- | --- | --- |
| DNS-SD, aktywny pośrednik, integralność i podstawiona tożsamość w jednym przebiegu | PASS | API 36 rozwiązało adres trzeciego API 35 przez systemowe DNS-SD. Pośrednik przeniósł kontrolny mTLS 1.2 między sparowanymi końcami z jednym trwałym zapisem i ACK. Ograniczony bodziec uszkodzenia pojedynczej ramki po uwierzytelnieniu zakończył się `SSLProtocolException` na obu końcach, bez kolejnego zapisu ani ACK. Pod tym samym odkrytym adresem niezależny klucz Android Keystore otrzymał `SPKI rejected` przy TLS 1.3. |
| Limit aktywnie obsługiwanych połączeń | PASS | Trzeci AVD utrzymał jeden rozpoczęty handshake. Drugi klient został odrzucony. Ślad odbiorcy zawiera dokładnie jedno `handshake_tcp_admitted`, bez przejścia do `data_ready` i z zerowym licznikiem zapisów. Pierwsze gniazdo zamknięto po terminie handshake. Bufor TCP ma głębokość 1 i sam kontakt TCP nie przyznaje dostępu. |
| Automatyczne wygasanie PREPARED | PASS | Sonda z krótkim zegarem usunęła nieukończoną relację wraz z kontekstem i pinem. Po prawdziwym niepełnym parowaniu i zatrzymaniu procesu następny właściciel zalogował `expired_prepared_removed`, bez uprawnień po stronie PREPARED. Zachowano wcześniejszy dowód jawnego ponownego parowania po utracie ostatniego potwierdzenia. |
| Trwały budżet PAKE i jeden właściciel | PASS | Dwa API 35 odmówiły drugiego właściciela. Z 24 współbieżnych żądań dopuszczono 5. Po `force-stop` następne 24 dały 0 rezerwacji i zachowały oba liczniki 5/5. Właściciela wymuszają nazwa domyślnego procesu, blokada w procesie i wyłączna blokada prywatnego pliku. |
| Pełne uwierzytelnienie i aktualny grant przy ponownych połączeniach | PASS | Kolejne kanały tworzyły świeże konteksty, oba walidatory raportowały `pin_checks=1`. Zmiana grantu na REVOKED z zachowaniem tych samych certyfikatów zakończyła się odmową. Granica przyjęcia danych i granica ACK są niezależne od decyzji biblioteki TLS. |
| Utrata jedynego połączenia Wi-Fi w aktywnym mTLS | PASS | API 35: `gate_closed network-lost`, bez dopuszczenia nowego ACK po tej granicy. Nadawca odebrał ACK 1, a odbiorca zachował 2 wcześniejsze zapisy i znacznik ARMED. Po drugiej stronie kanał zakończył się w czasie ustawionego timeoutu odczytu. |
| Cofnięcie dostępu LAN w aktywnym mTLS | PASS | API 36 z rzeczywistym opt-in ochrony LAN: cofnięto Nearby na pakiecie sondy. Android zakończył jej proces. Nadawca odebrał ostatni ACK 2, po restarcie odczytano ten sam licznik 2 i ARMED. Nowa próba została odrzucona przed otwarciem listenera. |

Nieukończona relacja ma 120 s od zapisu i używa czasu monotonicznego właściwego dla rozruchu. Właściciel usuwa wygasły zapis w trakcie pracy lub przy następnym uruchomieniu, zanim zacznie korzystać z uprawnień. Zmiana numeru rozruchu unieważnia PREPARED. Gdy proces nie działa, nie wykonuje sprzątania ani nie nasłuchuje. Nie dodano usługi działającej w tle ani obsługi współdzielonego właściciela w wielu procesach.

Pierwszy przebieg skryptu próbował po teście limitu użyć ponownie odbiorcy
z trwałym `ARMED`. Sonda prawidłowo odmówiła otwarcia. Sterownik od tej
pory tworzy nową syntetyczną relację dla każdego odcięcia, po odczytaniu
dowodów poprzedniej próby. Po włączeniu Wi-Fi jeden gość wymagał jawnego
skojarzenia z testowym AP. W próbie utraty Wi-Fi pierwszy przebieg podał
`network-lost`, a w kolejnym wyjątek gniazda mógł dotrzeć przed zdarzeniem
sieci i zamknąć bramkę jako `transport-ended`. Sterownik potwierdza osobno
stan wyłączonego Wi-Fi, zamknięcie obu stron, liczbę ACK i trwałe ARMED.

## TLS 1.2 i wznowienie

W zwykłej ścieżce każda próba konfiguruje nowy `SSLContext` i nowe walidatory po obu stronach, bez jawnie współdzielonego cache. Wymaga mTLS i co najmniej jednego poprawnego callbacku walidacji na obu końcach przed przyjęciem kanału. Walidator wymaga pojedynczego certyfikatu, zgodnego pinu SPKI, ważnych dat i profilu P-256. Dla gniazd obsługiwanych przez publiczne API Androida 29+ wyłącza session tickets przed handshake. Wyłączenie ticketów dotyczy jednego mechanizmu wznowienia. Skrócony handshake TLS 1.2 może korzystać także z identyfikatora sesji i nie wymienia wtedy certyfikatów. Świeże konteksty ograniczają wykorzystanie cache, a brak bieżącego callbacku walidacji blokuje dopuszczenie kanału nawet wtedy, gdy provider zgłosi sukces handshake. [Android SSLSockets](https://developer.android.com/reference/android/net/ssl/SSLSockets) · [RFC 5246, §7.3 i §7.4.1.2](https://www.rfc-editor.org/rfc/rfc5246.html#section-7.3)

Po TLS sonda ponownie sprawdza aktualny stan lokalny, wiąże gotowość obu stron z identyfikatorem parowania, skrótem kontekstu i rolami oraz osobno dopuszcza zapis i ACK. Cofnięcie uprawnień zamyka bramkę przed asynchronicznym zamknięciem gniazd. Zapis rozpoczęty przed odcięciem może zakończyć się bez ACK. Ponowienie wymaga deduplikacji, a zamknięty grant nie dopuszcza kolejnego zapisu. Wcześniejsza próba współdzielonego cache na Conscrypt potwierdziła faktyczne wznowienie TLS 1.3 bez nowych walidacji pinów oraz odmowę zapisu przy zamkniętym grancie. Przy TLS 1.2 nie udało się wymusić skróconego handshake na Androidzie. Pozytywnej kontroli z nowymi kontekstami ani wznowienia na JVM nie przenosimy na tę próbę.

## Rekomendacja

**GO do pierwszej izolowanej integracji w `syncDevDebug` po osobnej akceptacji.** Zakres to syntetyczna biblioteka i zakwalifikowane emulatory API 35/36, w prywatnej przestrzeni sieciowej. Pierwsza integracja powinna przenieść obserwację cyklu życia i zamykanie zakresu gniazd do tej samej ścieżki, która otwiera kanał danych. Osobna akcja `sync` w sondzie służy wyłącznie do kwalifikacji handshake i pinu, a akcja `live` do obserwacji cyklu życia oraz blokady zapisu i ACK. Przed demonstracją należy celowo odciąć aktywny transfer z rzeczywistym, syntetycznym COMMIT i sprawdzić, czy zaakceptowana operacja bez ACK daje się bezpiecznie ponowić.

## Wymagania produkcyjne

| Próba | Stan | Następna próba |
| --- | --- | --- |
| Bezpośredni LAN i DNS-SD na API 26 | BLOCKED | Stanowisko z Androidem 8, który rzeczywiście uczestniczy w tym samym wydzielonym segmencie multicastu. |
| Ponowne nadanie LAN na API 37 | BLOCKED | Stabilny obraz lub osobno zatwierdzony telefon. Użyć pełnego cyklu cofnięcie, ponowne nadanie i pozytywna kontrola bezpośrednio po nim. |
| Przełączenie między dwiema działającymi sieciami przy mTLS | BLOCKED | Dwa odseparowane AP i potwierdzenie wymiany w obu. Utrata jedynego połączenia nie obejmuje przełączenia. |
| Wymuszone wznowienie TLS 1.2 na Conscrypt | BLOCKED | Użyć instrumentowanego cache na wydzielonym stanowisku, potwierdzić skrócony handshake z niedopuszczonym grantem i sprawdzić brak nowego zapisu i ACK. |

Lokalne dowody w `.tooling/sync-s1b-dev-gates/results/` obejmują
`final-owner`, `final-chain`, `live` (limit), `permission` i
`network-verified`. Katalog `live-cut` zachowuje wcześniejszy ślad
`network-lost`. `APK-SHA256SUMS` rozróżnia finalny i wcześniejszy APK
sondy oraz niezależny APK platformy. Finalne źródła sond są w commicie
`3f502f2b987724c2fabdb7f0ab9dd57f6237fe49`. Publikowane są raport
i odtwarzalne źródła. Binariów, kluczy i danych użytkownika do nich nie dołączono.
