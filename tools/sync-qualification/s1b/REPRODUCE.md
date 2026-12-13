# Odtworzenie sond S1b

Aktualną kwalifikację połączeń bezpośrednich, DNS-SD, uprawnień Androida i Conscrypt odtwarza [izolowane stanowisko platformowe](platform/README.md).

Sonda działa jako testowa aplikacja `org.openmetronome.s1b` z własnym manifestem, bez zależności od modułów OpenMetronome. Uruchamiaj ją na nowych AVD bez danych użytkownika. Katalog wskazany przez `S1_TOOLS_ROOT` powinien zawierać JDK 21 jako `jdk-21` oraz `android-sdk` z platformą android-37.0, build-tools 36.0.0, emulatorami, ADB i obrazami użytych API. Umieść JAR `org.bouncycastle:bcprov-jdk18on:1.87` w `deps/` i sprawdź jego sumę z `SHA256SUMS`. Sonda bazuje na wektorach z S1a z lokalnego `../sync-s1a/s1a-evidence.zip`.

1. Uruchom `bash build.sh`. Przy pierwszej kompilacji skrypt generuje własny tymczasowy klucz do podpisania testowego APK. To odrębny klucz od kluczy P-256 tworzonych wewnątrz emulatorów.
2. Uruchom `unshare -Urn bash boot.sh 26:5630:x86:default:android-26 35:5632:x86_64:default:android-35 37:5634:x86_64:default:android-37.0`. Zostaw ten proces na czas prób. W przestrzeni sieciowej ma istnieć wyłącznie interfejs loopback. ADB używa dedykowanego portu 5087. Jeżeli PID uruchamiającej powłoki nie jest już widoczny, wybierz PID zweryfikowanego procesu emulatora tej sondy z tej samej przestrzeni.
3. Uruchamiaj kolejne polecenia przez `nsenter -t PID -U -n --preserve-credentials`. Do ADB użyj `ADB_SERVER_SOCKET=tcp:127.0.0.1:5087` i jawnego `-s emulator-PORT`. Sprawdź nazwę AVD i stan rozruchu przed każdą zmianą. Pełny przebieg mostu TCP na TLS 1.2 to `python run.py 5630 5632 final-tls12 --tls TLSv1.2`.
4. W próbie bezpośredniej odczytaj prywatny adres gospodarza z `ip -br address show wlan0` wewnątrz jego AVD. Przykład to `python run.py 5632 5634 final-tls13 --direct 10.0.2.16 10.0.2.16 --tls TLSv1.3`. Dla API 37 potwierdź stan `android.permission.ACCESS_LOCAL_NETWORK`, a dla rzeczywistej próby odmowy dodaj `--denied-lan`. Domyślnie scenariusz sprawdza poprawne i odrzucone połączenia, a `--quick` pomija negatywne warianty. Most ADB służy wyłącznie jako TCP testowy i nie kwalifikuje LAN.
5. Przy włączonym prywatnym Wi-Fi uruchom `bash run-nsd.sh` w tej samej przestrzeni nazw. To sonda rejestracji, wykrywania i rozwiązania adresu. Nie otwiera ona portu podanego w ogłoszeniu. Skrypt domyślnie zmienia uprawnienie LAN wyłącznie na AVD sondy. Parametry to port gospodarza, port urządzenia wykrywającego, nazwa katalogu wyników i opcjonalne `current` dla testu z obecną zgodą.
6. Dla niezależnej sondy cyklu życia zbuduj `bash build-lifecycle.sh`. W dedykowanej przestrzeni sieciowej uruchom `bash run-lifecycle.sh` na prywatnym API 35 z portem 5636, po zakończeniu innych prób korzystających z tego AVD. Skrypt testuje faktyczny port IPv6 loopback i odczytuje powody zamknięcia z logów testowego pakietu.
7. Zatrzymaj wyłącznie zweryfikowane AVD sondy przez `adb -s emulator-PORT emu kill`, potem zatrzymaj dedykowany serwer ADB. Nie kopiuj katalogów AVD, testowej pary podpisującej APK, poświadczeń ADB ani zawartości zaproszeń do archiwum audytowego.

## Granice odtwarzalności

`Runner.java` to sonda protokołu, z argumentami testowymi dla zgody i wstrzykiwania przerwań. Sztuczny most dostarcza zawartość QR pomiędzy procesami testowymi bez skanera. Sonda używa jednego adresu w QR. Tymczasowe preferencje są nośnikiem testowym przy przekazywaniu zaproszeń pomiędzy procesami, zgodnie z ograniczeniem próby, a w projekcie produkcyjnym sekret zaproszenia pozostaje w RAM. `run.py` ma zapisywać logi i przerywać po rzeczywistym niespełnieniu asercji. Próba ścieżki sukcesu ADB nie zastępuje testu DNS-SD, uprawnień LAN ani cyklu życia Activity.


## Próby domykające

Użyj `python3 closure.py 5630 5632 label background screen-off peer-revoked sync-off before-prepared after-prepared after-send-commit before-active after-active same-process --tls TLSv1.2` w prywatnej przestrzeni sieciowej z API 26 oraz 35. Sterownik budzi emulator i używa ekranu domowego, zdarzenia uśpienia oraz jawnych testowych poleceń wyłączania i cofnięcia. Porównuje logi ACK z utrwalonym stanem rekordu. Każdy punkt trwałego zapisu ma marker przed zewnętrznym `am force-stop`. Zamknięcie po utracie Wi-Fi używa przypadku `network-lost` na obrazie, który wspiera polecenie Wi-Fi z powłoki. Przypadek `lan-permission-revoked` wymaga hosta API 37 z przyznanym `ACCESS_LOCAL_NETWORK`, drugiego AVD dostępnego bezpośrednio i parametru `--direct ADRES_HOSTA`. Sterownik cofa zgodę tylko temu testowemu pakietowi. Te próby wykonuj na AVD przeznaczonych wyłącznie dla tej sondy.

## Regresje po audycie

Uruchom `run-audit.sh` w przestrzeni sieciowej z samym loopbackiem i ustawionym `S1_TOOLS_ROOT`. Test JVM zatrzymuje sztuczny zapis lub wysyłkę ACK, sprawdza niedostępny zapis blokady, równoczesne rezerwacje prób PAKE, wolną ramkę, zatrzymany handshake, krzywą P-256 i zaproszenie RAM. Osobna próba faktycznie wznawia lokalną sesję TLS 1.2 z tego samego cache po zamknięciu bramki. Skrypt tworzy certyfikat w katalogu tymczasowym i usuwa go po zakończeniu.

Dla celowanej regresji Android po zbudowaniu APK użyj w prywatnej przestrzeni `python3 closure.py 5630 5632 review sync-off sync-off-write-fail revoke-write-fail peer-revoked same-process --tls TLSv1.2`. Duplikat sygnału nie otwiera ponownie bramki. W przypadku utrwalonego `DISABLED` lub `REVOKED` oraz niejasnego `ARMED` nowa instancja odmawia uruchomienia listenera. Wstrzyknięcia awarii działają wyłącznie w sondzie.

Stara ścieżka `prepareQR/loadQR` używa testowego transferu zaproszeń między procesami instrumentacji. Model docelowego zaproszenia w RAM jest osobno w `RamInvitation`. Kod nie wprowadza produkcyjnego skanera ani zapisu zaproszeń w aplikacji.
