# Izolowana integracja sieciowa syncDevDebug
> Raport historyczny dla #72 (526888c). Aktualny zakres i położenie kodu opisuje [odbiór ekranu DEV](SCREEN-LAB.md).


Punkt wyjścia to silnik Kotlin/Room z PR #71 (`43f9fe6`) oraz kwalifikacja
transportu S1b z PR #67 (`3f502f2`). Te PR-y pozostają niezależnymi draftami.
Ta gałąź obejmuje próbę 25 syntetycznych presetów z identycznym ConfigCodec.
Każdy emulator posiada osobną bazę Room w katalogu wyłączonym z backupu.
Adapter nie czyta AppData ani rzeczywistej biblioteki presetów.

## Zakres integracji

AndroidTest wariantu `syncDevDebug` zawiera adaptację zakwalifikowanych
elementów sondy S1b oraz Bouncy Castle 1.87. Sama aplikacja eksperymentalna
ma uprawnienia LAN i nieeksportowane okno do testu cyklu życia. Wejście
sieciowe wymaga jawnego uruchomienia instrumentacji, zgody na obu końcach
przy parowaniu oraz AVD API 35/36 na dwóch adresach kwalifikowanego segmentu.
Połączenia z dowolnym adresem i zwykłe instalacje są poza obwiednią.
Potwierdzenie kodem numerycznym jest zakwalifikowanym profilem J-PAKE z R3.
Odkrywanie DNS-SD i parowanie QR zachowują dowody w sondach S1b. Ten adapter
używa ręcznego adresu testowego i nie dodaje ekranu parowania dla użytkowników.

Oba końce tworzą nowy kontekst mTLS i wymagają callbacku walidacji pinów.
Identyfikator aktora pochodzi z walidowanego SPKI, a zakres komunikatów jest
powiązany z identyfikatorem parowania. Ramki po fazie gotowości mają długość
do 32 KiB i ścisłe kodowanie UTF-8. Silnik sprawdza adresata, autora,
grant i zakres. Dopuszczono jeden kanał i jeden transfer na urządzenie,
do 2 MiB stagingu z rezerwą dysku. Użyto limitu całkowitego 45 s dla kanału
danych, z osobnym limitem handshake. Rezerwacja PAKE i PREPARED pozostają
pod kontrolą jednego właściciela procesu.

Zamknięcie bramki rozstrzyga dostęp przed zamknięciem gniazd. Foreground,
blokada ekranu, utrata Wi-Fi, utrata uprawnienia i wyłączenie kończą sesję.
Stan niepewny utrzymuje trwały marker ARMED. Sprawdzenie przed COMMIT odbywa
się wewnątrz wcześniej zakwalifikowanej atomowej transakcji Room. Zapis
trwałego COMMITTED i wysłanie pokwitowania przechodzą osobne granice.
Jeśli zapis został przyjęty przed odcięciem, pokwitowanie można odtworzyć
na ponownie uwierzytelnionym kanale. Bez poprawnego COMMIT_ACK kursor
nadawcy nie jest przesuwany.

## Odtworzenie

Zbuduj APK aplikacji i testów przez
`./gradlew -PexperimentalSync=true :app:assembleSyncDevDebug :app:assembleSyncDevDebugAndroidTest`.
W prywatnym namespace z samym `lo` uruchom wcześniej kwalifikowane AVD
`35:5680:x86_64:android-35` i `36:5682:x86_64:android-36`. Używaj ich prywatnego
ADB na porcie 5089. Zainstaluj oba debug APK na każdym gościu. Na API 36
włącz per pakiet `RESTRICT_LOCAL_NETWORK`, zrestartuj gościa i sprawdź Wi-Fi.
Przyznaj testowemu pakietowi `android.permission.NEARBY_WIFI_DEVICES`.
Uruchom w tym samym namespace `python3 tools/sync-room/qualify-network.py <katalog-wyników>`.
Sterownik sprawdza nazwy AVD, API, adresy i flagę opt-in. Parowanie używa
jednorazowego kodu testowego, którego sterownik nie zapisuje w raporcie.

## Wyniki na API 35 → 36

| Próba | Wynik |
| --- | --- |
| Transfer bez relacji | **PASS.** Oba końce odmówiły przed otwarciem kanału danych. |
| J-PAKE, R3 i obustronna zgoda | **PASS.** Na obu urządzeniach odczytano ACTIVE po trwałym PREPARED, z poprawną walidacją pinu. |
| Zapis z utratą COMMIT_ACK przez TLS 1.2 | **PASS.** Odbiorca utrwalił i zweryfikował komplet 25 presetów, kursor 25 i pokwitowanie. Nadawca zachował własny kursor 0 i OUTBOUND_SNAPSHOT. |
| Ponowne połączenie po zatrzymaniu obu procesów | **PASS.** TLS 1.3 ponownie zwalidował piny. Odbiorca zwrócił pokwitowanie, a nadawca przesunął kursor do 25. Po obu stronach było po 25 zgodnych rekordów i rewizji, bez ponownego zapisu. |
| Odebranie Nearby podczas końcowej transakcji | **PASS.** Na API 36 z aktywnym opt-in odnotowano wejście do transakcji przed jej zakończeniem. Cofnięcie uprawnienia zakończyło proces odbiorcy. Po restarcie odczytano 0 rekordów, kursor 0, brak pokwitowania i ARMED. Nadawca zachował OUTBOUND_SNAPSHOT i kursor 0. |
| Ponowne otwarcie po przerwaniu COMMIT | **PASS.** Próba bez uprawnienia została odrzucona. Ponowne nadanie Nearby zachowało odmowę przez ARMED. |
| Izolacja wariantów | **PASS.** Zbudowano eksperymentalny APK i APK instrumentacji. Manifesty PROD i zwykłego DEV w debug i release nie zawierają nowych uprawnień ani aktywności sondy. |

Logi, APK i ich sumy SHA-256 zachowano w lokalnym
`.tooling/sync-dev-network/`. Pole SOURCE_REVISION w APK wskazuje bazę
`43f9fe6`, ponieważ kompilację kwalifikacyjną wykonano z lokalnymi zmianami
integracyjnymi przed commitem. Sonda używała wyłącznie instalacji testowych,
bez audio i wibracji.

## Granice wydania

**NO-GO do produkcji, sieci użytkownika i jego danych.** Nadal potrzebne są:
bezpośredni LAN i DNS-SD na API 26, ponowne przyznanie LAN na API 37,
przełączenie między dwiema działającymi sieciami oraz wymuszone wznowienie
TLS 1.2 na Conscrypt. Nie zmieniano wersji minimalnej, produkcyjnej
konfiguracji sieciowej ani profilu kryptograficznego.
