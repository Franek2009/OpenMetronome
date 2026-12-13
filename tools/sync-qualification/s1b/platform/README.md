# Izolowane stanowisko platformowe S1b

Sonda TCP i DNS-SD ma własny pakiet `org.openmetronome.s1blab`. Wymiana obejmuje wyłącznie losowo oznaczone bajty i nazwy syntetycznych usług. Właściwe sondy S1b uruchamiamy dopiero po zaliczeniu sieci. Wersję emulatora, obrazy, wariant renderera i dowody należy przypisać do każdego przebiegu.

Z katalogu tego pliku, z lokalnym SDK/JDK i obrazami API 26, 35, 36 i 37:

```bash
export S1_TOOLS_ROOT=/sciezka/do/narzedzi
lab=/sciezka/do/prywatnego-katalogu
unshare -Urn bash boot.sh "$lab" \
  35:5680:x86_64:android-35 36:5682:x86_64:android-36 \
  37:5684:x86_64:android-37.0 26:5686:x86:android-26
```

Użyj osobnego terminala. Ustaw jednorazowe `S1_APK_PASSWORD` i zbuduj sondę przez `bash build.sh "$lab/probe"`. Każde uruchomienie skryptu sprawdza własny port ADB 5089, obecność wyłącznie `lo`, brak trasy domyślnej hosta, nazwę i API gościa. Sterowniki oczekują świeżych AVD. Starszy APK podpisany innym kluczem może wymagać usunięcia poprzedniej **syntetycznej** instalacji z prawidłowo rozpoznanego AVD. Zachowaj logi przed jej wymianą.

```bash
nsenter -t "$(cat "$lab/namespace.pid")" -U -n --preserve-credentials \
  python3 check.py "$lab/probe/platform.apk" "$lab/results/topology" topology
```

API 37 można zastąpić świeżym API 35 na porcie 5690 i wybrać `topology --third-port 5690`. Jeżeli sonda API 36 została przeinstalowana po teście opt-in, sprawdź stan Nearby przed dodatnią próbą topologii. Ponowna instalacja może usunąć grant przy zachowanym opt-in.

Zaliczenie kwalifikacji wymaga trzech różnych adresów w tej samej podsieci, echo TCP we wszystkich kierunkach i rozwiązania każdej z trzech reklam DNS-SD przez dwóch pozostałych uczestników. Echo trafia bezpośrednio pod adres gościa. ADB dostarcza tylko polecenia sterujące i logi. Tryb `api26` odrębnie sprawdza przynależność do segmentu. `permissions36` włącza opt-in wyłącznie sondzie i restartuje zweryfikowany AVD. `resume36` wykonuje jedną celowaną asocjację z widocznym testowym AndroidWifi po restarcie i kontynuuje bez ponownego rebootu. `permissions37` sprawdza odmowę i powrót dostępu.

`transport.py` przyjmuje APK właściwej sondy z [katalogu nadrzędnego](../REPRODUCE.md). Tryb `provider` sprawdza odcięcie po deadline, granicę ramki, izolowaną integralność rekordów na Conscrypt, próby wznowienia oraz trwałość budżetu przy restartach. Kod sondy rozróżnia odmowę przeniesienia rekordu od potwierdzenia samego wznowienia przez provider. Tryb `direct` wymaga udowodnionej łączności między 5680 i `--peer`. Odtwarza niesymetryczne parowanie, zamyka procesy, sprawdza odzyskanie przez jawne ponowne parowanie i weryfikuje cykl życia mTLS pod testowym PIN-em. Celowana powtórka `pin` wymaga aktywnej pary i stanu STOPPED na gospodarzu. Blokada ekranu i PIN są ograniczone do świeżego emulatora i przywracane w `finally`. Tryb `candidate` wymaga trzech sprawnych AVD, istniejącej syntetycznej pary oraz `--lab-apk`. Powiązanie adresu rozwiązanego z DNS-SD z odrębnym, nieprzypiętym certyfikatem musi zakończyć się odmową rekordu.

### Bramki izolowanego DEV

Użyj zakwalifikowanych portów 5680/5682/5690 dla API 35/36/35. Wskaż
`probe.apk` sondy S1b i osobny `platform.apk` z kwalifikacji DNS-SD.
Przed `dev-live` na zweryfikowanym gościu 5682 zainstaluj sondę
`org.openmetronome.s1b`, włącz `am compat enable RESTRICT_LOCAL_NETWORK
org.openmetronome.s1b`, zrestartuj AVD i sprawdź jego obecność w testowym
AndroidWifi. Przyznaj Nearby pakietowi sondy przed próbą `dev-chain`.
Wykonuj te polecenia przez dedykowane ADB w tym samym namespace.

Uruchom warianty kolejno i użyj odrębnych katalogów raportów:

```bash
nsenter -t "$(cat "$lab/namespace.pid")" -U -n --preserve-credentials \
  python3 transport.py "$probe" "$lab/results/dev-owner" dev-owner
nsenter -t "$(cat "$lab/namespace.pid")" -U -n --preserve-credentials \
  python3 transport.py "$probe" "$lab/results/dev-chain" dev-chain \
  --candidate 5690 --lab-apk "$platform_apk"
nsenter -t "$(cat "$lab/namespace.pid")" -U -n --preserve-credentials \
  python3 transport.py "$probe" "$lab/results/dev-live" dev-live
```

`dev-owner` sprawdza właściciela, budżet PAKE i automatyczne wygasanie
PREPARED przy działającym procesie oraz po restarcie. `dev-chain` wykorzystuje
skończoną sondę trzeciego AVD wyłącznie w prywatnym segmencie emulatorów.
Zaliczenie wymaga rzeczywistego DNS-SD, kontrolnego zapisu i ACK, odmowy
zmienionej ramki i obcej tożsamości oraz zachowania licznika zapisanych
rekordów. `dev-live` weryfikuje przyjęcie maksymalnie jednego handshake
i odcięcie aktywnego kanału. Opcja `--cut network` lub `--cut permission`
pozwala powtórzyć tylko konkretny scenariusz. Każdy scenariusz cyklu życia
tworzy nową syntetyczną parę. Stan ARMED z poprzedniej próby wymaga jawnego
odzyskania. Sonda zachowuje go do sprawdzenia przed rozpoczęciem kolejnej
syntetycznej próby.

Zakończ AVD przez `emu kill` dla zweryfikowanych portów i zatrzymaj dedykowany serwer ADB. Raporty mogą zawierać dane generowanych AVD. Nie dołączaj kluczy, stanu emulatorów ani binariów do Git.
