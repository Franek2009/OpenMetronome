# Przygotowanie OpenMetronome do F-Droida

Oficjalny kanał Androida to [GitHub Releases](https://github.com/Franek2009/OpenMetronome/releases).
Wpis w katalogu F-Droida wymaga osobnego zgłoszenia i akceptacji.

## Zachowanie aktualizacji

- Budujemy wyłącznie wariant `prodRelease` pakietu `org.openmetronome`.
  Numer `versionCode` każdej kolejnej wersji musi rosnąć.
- Pole `Binaries` w metadanych F-Droida wskazuje na
  `https://github.com/Franek2009/OpenMetronome/releases/download/v%v/OpenMetronome-%v.apk`.
  F-Droid porównuje własną kompilację z tym APK. Po pomyślnej weryfikacji
  może udostępnić plik podpisany przez projekt.
- W `AllowedAPKSigningKeys` przypinamy SHA-256 certyfikatu PROD
  `563cd960efc3fc5b483ceae4b96e66728af9e2bb0c52d6162fe37cded72ac4a2`.
  Klucz prywatny pozostaje w procesie wydania projektu.
- Odrzucamy tagi wstępne, wariant DEV i zmianę podpisu. Niezgodny certyfikat
  uniemożliwiłby zwykłą aktualizację istniejącej instalacji. W razie problemu
  zachowaj aplikację i dane.

## Wynik lokalnej próby

Próba z `fdroidserver 2.4.6` i `apksigcopier 1.1.1` obejmowała dwie pary plików.
W obu przypadkach odtworzony APK po przeniesieniu podpisu był identyczny
bajt po bajcie z podpisanym wzorcem.

| Wzorzec | Wynik skanowania podpisanego APK |
| --- | --- |
| [Oficjalne 1.5.0](https://github.com/Franek2009/OpenMetronome/releases/tag/v1.5.0) i kompilacja z klonu tagu | 1 problem, blok metadanych zależności |
| Kompilacja z poprawką i jednorazowym podpisem testowym | 0 problemów |

Skaner korzystał z wbudowanej bazy SUSS w trybie offline. W obu drzewach
źródeł zgłosił 0 problemów. Próbę trzeba powtórzyć dla oficjalnie podpisanego
wydania z poprawką i środowiska F-Droida.

## Weryfikacja przed zgłoszeniem

1. Użyj świeżego, pełnego klonu Git ze sprawdzonym tagiem stabilnym. Wersja
   źródeł trafia do `BuildConfig` i do `META-INF/version-control-info.textproto`.
   Dodatkowy katalog utworzony przez `git worktree` może spowodować zapis
   `NO_VALID_GIT_FOUND` zamiast identyfikatora commitu.
2. Przygotuj narzędzia z [instrukcji budowania](BUILDING.md), `apksigcopier`
   i `apksigner` w PATH. Użyj środowiska bez poświadczeń podpisywania.
   W katalogu głównym klonu zbuduj APK i porównaj go z pobranym wcześniej
   publicznym wydaniem. Ustaw `SIGNED_APK` na ścieżkę do tego pliku.

   ```bash
   set -euo pipefail
   ./gradlew --no-daemon --no-build-cache :app:assembleProdRelease
   unsigned=app/build/outputs/apk/prod/release/app-prod-release-unsigned.apk
   apksigner verify --print-certs "$SIGNED_APK"
   apksigcopier compare --unsigned "$SIGNED_APK" "$unsigned"
   ```

3. Porównaj odcisk certyfikatu z wartością PROD oraz SHA-256 pobranego APK
   z manifestem wydania. Bez zgodności wstrzymaj zgłoszenie.
4. Sprawdź źródła i podpisany plik skanerem F-Droida. W 1.5.0 skaner
   wykrył blok `Dependency metadata` (`0x504b4453`). Wyłączenie
   `dependenciesInfo.includeInApk` dotyczy kolejnych kompilacji.
5. Metadane zgłoszenia powinny wskazywać opublikowany tag, wersję, kod,
   podkatalog `app` i wariant `prod`. W repozytorium metadanych uruchom
   `fdroid lint -f org.openmetronome` i `fdroid build --test org.openmetronome`.
   Ostatnią próbę wykonuje się w środowisku budowania F-Droida.
   Lokalne porównanie APK nie zastępuje tej próby.

Opisy po angielsku i polsku znajdują się w [Fastlane](../fastlane/metadata/android).
Aplikacja ma polski interfejs. Kod jest dostępny na [licencji MIT](../LICENSE),
a pochodzenie nagrań opisano w [wykazie źródeł](../assets/samples/PROVENANCE.md).

[Zasady przyjmowania aplikacji](https://f-droid.org/en/docs/Inclusion_Policy/)
· [Powtarzalne kompilacje](https://f-droid.org/en/docs/Reproducible_Builds/)
· [Pola metadanych](https://f-droid.org/docs/Build_Metadata_Reference/)
