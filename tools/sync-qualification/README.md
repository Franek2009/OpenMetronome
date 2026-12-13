# OpenMetronome 1.4 — izolowane sondy S1

S1a zawiera niezależny oracle Python, syntetyczne wektory i sondę JVM/Android. S1b zawiera sondy Android–Android dla mTLS, zgód oraz DNS-SD, a także sterownik testujący aktywną sesję i zachowanie po zabiciu procesu. Testy nie używają żadnego modułu aplikacji ani danych użytkownika.

## Wymagania

- JDK 21, Android SDK z platformą android-37.0, build-tools 36.0.0, ADB, emulator i obrazy opisane w instrukcjach.
- Zmienna `S1_TOOLS_ROOT` wskazuje katalog zawierający `jdk-21` i `android-sdk`.
- JAR `org.bouncycastle:bcprov-jdk18on:1.87` należy pobrać osobno do katalogów `s1a/deps` i `s1b/deps`. Oczekiwany SHA-256 to `12d2d3dd82a9ec15e92ec7c7943ee64f6097c6dc12c07e984f1693b77565b9aa`. [Maven Central](https://repo.maven.apache.org/maven2/org/bouncycastle/bcprov-jdk18on/1.87/)
- `S1_APK_PASSWORD` jest lokalnym hasłem do klucza podpisującego APK. Wygeneruj odrębne lokalne hasło. Skrypt tworzy klucz przy pierwszej kompilacji. Klucze urządzeń powstają oddzielnie w Android Keystore w AVD. Repozytorium zawiera wyłącznie publiczne dane grupy, syntetyczne wzorce i źródła.

Instrukcje znajdują się w [S1a](s1a/REPRODUCE.md) i [S1b](s1b/REPRODUCE.md). Kolejne połączenia i awarie testuj w prywatnej przestrzeni nazw przez `nsenter`, używając AVD przypisanych w skryptach. Nie uruchamiaj prób z fizycznymi urządzeniami ani rzeczywistą siecią LAN.
