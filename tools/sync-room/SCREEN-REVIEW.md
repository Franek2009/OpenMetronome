# Odbiór funkcjonalny DEV po przeglądzie #73

Zakres obejmuje dwa odizolowane emulatory w przestrzeni sieciowej z samym
interfejsem lo. Na API 36 włączono RESTRICT_LOCAL_NETWORK. Adresy laboratoryjne,
tryb opt-in i reguły kryptograficzne opisuje [instrukcja](SCREEN-LAB.md).
To nie są wyniki sieci użytkownika. Nie używano telefonu ani głośnika.

## Zasady po przeglądzie

- Klient wiąże niezestawione gniazdo TCP z wybranym Network oraz lokalnym
  adresem Wi-Fi przed connect. Serwer wiąże BOOT, PAIR i SYNC z konkretnym
  adresem. Sprawdza Network, LinkProperties, nazwę NetworkInterface oraz
  adres nasłuchu i zaakceptowanego połączenia. DNS-SD jest wskazówką.
- GrantBook przenosi poprzedni ACTIVE do wpisu indeksowanego pinem SPKI.
  Każdy wpis ma swój sid, rolę i skrót kontekstu. Wybór urządzenia nie
  nadaje nowych praw. Globalny budżet PAKE jest wspólny dla instalacji.
  Nowe parowanie z tym samym kluczem zastępuje grant. Ramki muszą mieć
  dokładnie trasę wybranego grantu, zakres i strony.
- Anulowanie zamyka kanał, zachowuje zgodę i pozwala ponowić operację.
  Wyłączenie trwa do jawnego włączenia. Cofnięcie zaufania usuwa wybrany
  grant. Decyzje administracyjne wykonuje pojedyncza kolejka poza UI,
  również po wcześniejszym zamknięciu bramki. Wynik pozytywny wymaga
  potwierdzenia zapisu. Niepewne ARMED po śmierci procesu nadal wymaga
  świadomego rozstrzygnięcia. Nie wolno traktować go jak zwykłego anulowania.
- Ponowienie na ekranie usuwa niedokończony staging przy nowej wymianie.
  Zatwierdzone dane, kursory i pokwitowania pozostają w Room. Przy różnicy
  potwierdzonych prefiksów silnik ponawia porównanie. Koszt to potencjalnie
  pełna retransmisja. Sam PAGE_ACK nie przesuwa kursora końcowego.
- Edycja nazwy i BPM używa ConfigCodec i oczekiwanej rewizji. Po konflikcie
  użytkownik wybiera jawnie wariant lub usunięcie. Odzyskanie wariantu po
  konflikcie z usunięciem ma osobną akcję. Nie ma automatycznego wygasania
  tombstones. Baza syntetyczna pozostaje oddzielona od AppData.
- Zaproszenia są przetwarzane w RAM. Opcjonalny skaner wykorzystuje podgląd
  NV21 i ZXing w aplikacji DEV. Uprawnienie CAMERA dotyczy wyłącznie
  syncDevDebug. Ekran kodu nie wymaga aparatu. Obraz nie jest zapisywany.

## Macierz odbioru

Wyniki 35 ↔ 36 dotyczą wspólnej sesji obu emulatorów. Przerwania inicjowano
na odbiorcy API 36. Scenariusze sprawdzają stan po obu stronach.

| Przypadek | Wynik | Dowód |
| --- | --- | --- |
| DNS-SD, kod, zgoda po obu stronach, przyrost i ponowne otwarcie | PASS | 1/1, następnie 1/1, 0/0 i cztery rewizje |
| Równoległa edycja tego samego UUID | PASS | Obie strony pokazują Alfa 81 BPM i Beta 92 BPM |
| Jawny wybór Alfa na API 35 | PASS | Po wymianie obie strony mają jedną widoczną wersję |
| Usunięcie na API 36 i kolejna synchronizacja | PASS | Tombstone 0064 po obu stronach, przyrost 0/0 |
| Awaria przed COMMIT_ACK, po COMMIT odbiorcy | PASS | Przerwanie wysyłki potwierdzenia, obie strony sygnalizują błąd, po ponowieniu 3 widoczne wpisy i nadal 9 rewizji |
| Metronom na API 35 podczas mTLS | PASS | Prawdziwy kontroler, usługa, PCM i izolowany zapis w Room. 360005 ramek w pamięci, Stop przy oczekującym ACK, jeden zakończony rekord i zwolnienie rezerwacji po 50 ms w tej próbie |
| Anulowanie i przejście Activity w tło | PASS | Zamknięcie przed potwierdzeniem, nadawca nie uznaje transferu za udany |
| Utrata Wi-Fi na API 36 podczas mTLS | PASS | network_cut_ready, network-lost, brak adresu WLAN po odłączeniu, odmowa ACK i ponowne połączenie po powrocie sieci |
| Trwałe wyłączenie i jawne włączenie | PASS | Odmowa nasłuchu, po ponownym uruchomieniu i włączeniu 0/0 bez parowania |
| Anulowanie, następnie cofnięcie zaufania | PASS | Po ponownym uruchomieniu API 36 odrzuca synchronizację, grant odtworzono dopiero przez nowe parowanie |
| Dwa niezależne granty | PASS | GrantBookTest na obu API, syntetyczny magazyn, wybór, cofnięcie i wymiana jednego grantu bez zmiany drugiego. Próba trzech urządzeń pozostaje poza zakresem |
| QR i ponowne porównanie po nowym grancie | PASS | Obraz w FIFO, nowy mTLS, nadal 3 wpisy, 10 rewizji i tombstone |
| Podgląd aparatu | PASS | Obie emulowane kamery przekazały ramki do skanera |
| Optyczne odczytanie QR wyświetlonego na drugim ekranie | BLOCKED | Kamera emulowana nie widzi ekranu drugiego AVD. Dekoder zweryfikowano przez obraz przekazany w RAM |

### Dowody wizualne

Pełne widoki przewijanej zawartości renderowane przez Android View.draw
po usunięciu zaproszeń i zamknięciu dialogów. W pierwszych dwóch zrzutach
część poza wysokością okna ma przezroczyste tło, najlepiej oglądać na ciemnym tle.
Widoczne identyfikatory są skrótami publicznych kluczy emulatorów.

[Konflikt API 35](screens/conflict-api35.png) ·
[Rozwiązanie API 36](screens/resolution-api36.png) ·
[Po nowym grancie API 36](screens/reconciled-api36.png)

## Odtworzenie

Na świeżych AVD z instrukcji SCREEN-LAB wykonuj w podanej kolejności,
bez czyszczenia danych między seriami, w osobnych katalogach wyników.

```sh
bash tools/sync-room/screen-lab.sh numeric number first delta empty verify
bash tools/sync-room/screen-lab.sh flows conflict resolve delete tomb lost retry pcm cancel background disabled resume
bash tools/sync-room/screen-lab.sh netcut offline
# Poczekaj na przywrócenie adresu Wi-Fi 10.0.2.17 na API 36.
bash tools/sync-room/screen-lab.sh controls camera disabled resume lateRevoke revoked qr reconcile
```

Dodatkowy test rejestru urządzeń to s1a.GrantBookTest.
Zestawy były uruchamiane etapami. Po SIGTERM procesu sterującego zachowano
dwa wyniki OK dla delete, a od tomb wznowiono w katalogu continued. Po
przerwaniu kompilacji zachowano log i ukończono build offline. Końcowy
APK objął dodatkową kontrolę zmiany aktywnej sieci, powiązanie również starszej
ścieżki #72 i blokowanie discovery po wyłączeniu. Na nim wykonano serię controls
i test rejestru. Wcześniejsze wyniki nie są pełnym ponowieniem na końcowym APK.

SHA-256 końcowego lokalnego syncDevDebug
`ba3f64ff316ced42f9d247def843dedfe5e2f5612ee15b54b0922051351a7836`.

Pozostają otwarte produkcyjne bramki S1b z SCREEN-LAB. Bez zgody na rzeczywistą
sieć użytkownika, prawdziwe dane lub integrację produkcyjną.

### Kontrola po odtworzeniu stanowiska

Ponowny build offline miał inne sumy APK, lecz identyczne bajty wszystkich
14 plików DEX aplikacji i 11 plików DEX instrumentacji względem zachowanych
artefaktów. Na świeżej parze API 35/36 wykonano kontrolę powiązania sieci
i regresję Lab.cut_during_commit z qualify-network.py (ścieżka #72).

PASS — cofnięcie uprawnienia LAN na API 36 po room_before_commit.
Po restarcie zero rekordów odbiorcy, oba kursory zerowe, brak pokwitowania
i COMMIT_ACK, nadawca zachował oczekujący transfer. Stan ARMED zablokował
ponowienie również po oddaniu uprawnienia. To kontrola celowana, bez
powtarzania całej macierzy.
