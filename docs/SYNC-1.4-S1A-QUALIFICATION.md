# OpenMetronome 1.4 — kwalifikacja S1a

**Rekomendacja: GO wyłącznie do izolowanego S1b po akceptacji.**
Próba nie rozstrzyga akceptacji zależności produkcyjnej ani całego
systemu zaufania. Testy nie używały gniazd ani usług LAN. APK
`org.openmetronome.s1a` nie deklarował uprawnień, w tym INTERNET.
[Projekt S0/S1](SYNC-1.4-S0-S1.md)

## Poprawność i niezależne wektory

| Środowisko | Wynik |
| --- | --- |
| Temurin JVM 21.0.13 | PASS, 2172 sprawdzenia; dodatkowo 512 wzorców kodowania |
| Emulator API 26, D8 oraz R8 | PASS, 2172 sprawdzenia w każdym APK |
| Emulator API 35, D8 oraz R8 | PASS, 2172 sprawdzenia w każdym APK |
| TLS, Keystore, stan grantu, limity przychodzące i żywy LAN | Poza S1a, do izolowanej próby S1b |

Oddzielny oracle Python używa `pow`, SHA-256 i HMAC z biblioteki
standardowej, bez wywoływania BC. Z danych syntetycznych liczy trzy
wektory, w tym `000000` i `000042`, dla parametrów publicznej grupy
`NIST_3072` przypiętej do źródła BC 1.87. Sprawdza równanie sekretu,
a następnie wyznacza wyzwania dowodów, R3 w obu kierunkach, kontekst
i identyfikatory ról. Java porównuje wynik kodowania kontekstu,
weryfikuje dowody R1/R2 przez API BC i porównuje obie postacie sekretu
oraz MAC. Osobne żywe przebiegi `JPAKEParticipant` w obu rolach
przesyłają przez enkoder i dekoder wszystkie trzy rundy. Jest to
niezależne porównanie wektorów testowych, bez deklaracji
interoperacyjności z drugim gotowym klientem J-PAKE.

Odrzucono m.in. niepoprawne i źle zapisane kody, podmienione dwa piny,
role, dwa nonces, sid, wersję, tryb, wariant i port. Odrzucono
ponowienie w innej sesji i powtórzenie przyjętych R1/R3 w tym samym
stanie, uszkodzone dowody w R1/R2 i uszkodzone potwierdzenie R3.
Dekoder odrzuca złą długość i kolejność, tagi, niedookreśloną tablicę,
niekanoniczne skróty, pola o złej szerokości, nadmiar 4096 B oraz
wartości na niedozwolonych granicach `p` i `q`. Sprawdzono wiodący
bajt z całego zakresu 0–255, wiele prefiksów i dopełnienia znaku,
przepełnienia, zero, oba znaki MAC oraz na JVM oba ekstrema
signed 256 bitów poprzez wszystkie pojedyncze bity i ich dopełnienia.
To testy granic i reprezentatywne wzorce, bez enumeracji całej
przestrzeni 2²⁵⁶. Fixture Python oraz testy nie pochodzą z danych aplikacji.

## Czas, pamięć i rozmiar

Łączny koszt obu ról w jednym procesie, bez I/O i TLS. Po czterech
próbach rozgrzewających mierzono 20 próbek na scenariusz zegarem
monotonicznym. Podano medianę / P95 w ms.

| Środowisko | Poprawny kod | Błędny kod | Uszkodzony dowód | Ramka ponad limit |
| --- | ---: | ---: | ---: | ---: |
| JVM | 90,72 / 100,31 | 83,90 / 111,36 | 50,42 / 67,35 | 0,030 / 0,059 |
| API 26, D8 | 294,42 / 516,99 | 294,42 / 495,01 | 171,04 / 333,35 | 0,041 / 0,067 |
| API 26, R8 | 289,98 / 305,09 | 292,81 / 302,09 | 171,32 / 179,11 | 0,034 / 0,044 |
| API 35, D8 | 47,35 / 56,35 | 48,77 / 53,51 | 28,79 / 33,57 | 0,040 / 0,089 |
| API 35, R8 | 48,02 / 54,07 | 47,11 / 54,74 | 28,11 / 33,69 | 0,024 / 0,039 |

Osobna seria pamięciowa obejmowała 20 par poprawna/błędna próba.
`Debug.getPss()` i użyta sterta Java próbkują przed każdą przerwą
25 ms. Poniżej stan po rozgrzaniu → obserwowany szczyt; próbkowanie
może pominąć chwilowe maksima. Wyniki nie są gwarancją limitu dla
urządzenia fizycznego ani porównaniem wydajności wersji Androida
w oderwaniu od obrazu, ABI, JIT i obciążenia hosta. Pierwszy D8
na API 26 miał P95 ok. 305 ms, a ponowienie z surowym statusem
systemu ok. 517 ms. Raport zachowuje obie serie.

| Środowisko | PSS, KiB | Użyta sterta Java, bajty |
| --- | ---: | ---: |
| API 26, D8 | 9515 → 10960 | 1120216 → 2114744 |
| API 26, R8 | 6160 → 7837 | 1073288 → 2150792 |
| API 35, D8 | 45664 → 59820 | 35590480 → 49713536 |
| API 35, R8 | 38706 → 54494 | 35495760 → 49848192 |

Host JVM: maksymalny RSS procesu wyniósł 200 164 KiB, z JVM, JIT,
testami i benchmarkiem. Nie mierzono osobno pamięci jednej próby.
Android Build Tools 36.0.0 raportowało D8/R8 8.10.9-dev. Porównano
podpisane APK z tym samym manifestem i pustym runnerem bazowym.
APK po D8: 2 240 909 B, po R8: 53 645 B, oba bazowe: 8589 B.
Przyrost całej sondy z BC to odpowiednio 2 232 320 B i 45 056 B.
Różnica obejmuje runner, kodek i wektory. To porównanie sond,
bez szacowania rozmiaru produkcyjnego APK. R8 nie korzystało z
`-dontwarn` ani z konfiguracji produkcyjnej.

## SBOM, pochodzenie i advisories

| Komponent runtime poza platformą | Wersja i licencja | SHA-256 i zależności |
| --- | --- | --- |
| `pkg:maven/org.bouncycastle/bcprov-jdk18on@1.87` | `1.87`, licencja MIT w `META-INF/LICENSE.md` | `12d2d3dd82a9ec15e92ec7c7943ee64f6097c6dc12c07e984f1693b77565b9aa`, zgodny z sumą Maven Central. POM nie deklaruje zależności runtime. |

CycloneDX 1.5 oraz kopię licencji zachowano z dowodami. Sonda
używa bezpośrednio lekkiego API J-PAKE, bez rejestracji providera.
Zapytanie OSV po dokładnym PURL/wersji (ekosystem Maven, nazwa,
1.87) zwróciło pustą listę zgłoszeń. Przejrzano kartę advisories
wydawcy i notę 1.87, która wymienia naprawy m.in. legacy PBE
i NTRU+ poza badaną ścieżką. Pusta odpowiedź bazy nie wyklucza
nieopublikowanych luk ani ryzyka czasowego operacji BigInteger.
Powtórzyć sprawdzenie przed zamrożeniem zależności.
[Maven Central](https://repo.maven.apache.org/maven2/org/bouncycastle/bcprov-jdk18on/1.87/)
· [Wydanie BC](https://www.bouncycastle.org/resources/new-release-bouncy-castle-java-1-87/)
· [Advisories BC](https://github.com/bcgit/bc-java/security/advisories)

## Rekomendacja kodowania i bramka S1b

Zachować do przeglądu podzbiór CBOR z sondy, obejmujący wyłącznie
ściśle określone tablice, liczby i pola o znanych szerokościach.
Jeżeli ogólny parser okaże się uzasadniony, kandydat
`com.upokecenter:cbor:4.5.6` ma zakres RFC 8949, licencję Unlicense
według POM oraz zależności `numbers:1.8.2` i `datautilities:1.1.0`.
Wymaga osobnej oceny utrzymania, licencji, kosztu, zgodności
deterministycznego kodowania i odrzucania niekanonicznych typów.
Alternatywą jest uproszczona ramka binarna o stałych szerokościach,
z osobnym numerem profilu i nowymi wektorami kontekstu. S1a nie
zatwierdza drugiej biblioteki ani kodeka produkcyjnego.
[POM kandydata CBOR](https://central.sonatype.com/artifact/com.upokecenter/cbor/4.5.6)

Warunki S1b: zweryfikować pełny handshake bez resumption, ścisły pin
obu stron, błędną datę, terminy i obustronne limity PAKE przed
kosztowną rundą oraz przepływ niepełnego zapisu zgody. Różnica
czasu błędnego kodu względem poprawnego nie jest podstawą do
wniosku o odporności na kanały boczne. Przed rozważeniem integracji
produkcyjnej wymagany jest niezależny przegląd profilu i stanów.

## Dowody

Lokalny izolowany projekt: `.tooling/sync-s1a/`. Zestaw
`s1a-evidence.zip` zawiera źródło sondy, niezależny oracle,
wektory, logi wynikowe, SBOM, licencję oraz manifest SHA-256.
Testowe APK są zachowane osobno w tym samym katalogu. Zestaw
pomija klucze i pobrane binaria. Main i wydania pozostają
poza zakresem kwalifikacji.
