# Mapa kodu OpenMetronome

Mapa wejść do kodu; przed zmianą sprawdź wskazaną implementację.
Nie zastępuje wyników testów ani aktualnego stanu wydania.

| Obszar | Najważniejsze miejsca i granice |
| --- | --- |
| Kompozycja aplikacji | `app/src/main/kotlin/org/openmetronome/OpenMetronomeApplication.kt` tworzy silnik i AppData. Fabryki `diagnostics/EngineDiagnosticsFactory.kt` w source set prod/dev rozdzielają obserwatory. |
| Wspólna logika KMP | W `shared/src/commonMain/kotlin/org/openmetronome/domain/` pakiet `model` zawiera `MetronomeConfig`, tempo, metrum, akcenty, podziały, ustawienia treningu i brzmień oraz `TapTempoEstimator`. Pakiet `audio` zawiera `CountInPlan`, `TrainingController` i `SilencePlanner`. Android używa wariantu JVM. Testy `shared/src/commonTest/` uruchamiamy na JVM i w symulatorze iOS. |
| Audio | W `:shared` pliki `domain/audio/BeatScheduler.kt` i `FrameTimeline.kt` planują pozycje w ramkach. `PcmRenderer.kt` renderuje PCM z użyciem `ClickGenerator`, `SampleResampler` i `VolumeEnvelope`. Wygenerowany `SampledClickBank.kt` zawiera pary CC0 dekodowane przed renderowaniem. W `:app` pozostają `SamplePcm` (WAV), `PcmTrace` (implementacja `PcmTraceSink`) oraz `audio/PcmAudioEngine.kt` (wątek, wyjście, konfiguracja i stan końcowy). |
| Android i tło | `platform/audio/MetronomeService.kt` zarządza foreground, rezerwacją i finalizacją; `PlaybackClient.kt` wiąże UI z usługą. `AndroidPcmSink.kt` i `AndroidAudioFocusGate.kt` są granicami platformy. |
| UI | `ui/AppScreens.kt`, `MetronomeScreen.kt`, `FullscreenPractice.kt`, `StatisticsPanels.kt`; `CurrentPracticeDate.kt` obserwuje datę tylko dla widocznych Statystyk; anulowanie nie zamyka równolegle kanału tickera. Stan i polecenia przez `MetronomeViewModel.kt` i `audio/MetronomeController.kt`. Pełny ekran nie tworzy nowego silnika. |
| Motywy | `ui/theme/Palettes.kt` zawiera rejestr, kontrast i mieszanie kolorów. `ThemeCodec.kt` obsługuje JSON, `ThemePicker.kt` edytuje kopię wyboru, a `Theme.kt` przekazuje kolory Compose. `SettingsRepository` zapisuje osobną preferencję `appearance_v1`. |
| Widgety | `widget/WidgetModel.kt` projektuje stan bez pulsu, `WidgetHost.kt` odświeża RemoteViews i wspólne projekcje statystyk (`WidgetStatistics.kt`), `WidgetReceivers.kt` odbiera akcje. `WidgetConfiguration.kt` przechowuje ustawienia per ID, a `WidgetConfigureActivity.kt` obsługuje konfigurację; skróty otwierają istniejący formularz. Polecenia metronomu przechodzą przez binder istniejącego `MetronomeService`, bez drugiego silnika. [Zakres i ograniczenia](WIDGETS.md). |
| Zapis i odzyskiwanie | `data/AppData.kt` koordynuje operacje, DataStore, import/eksport i blokady. `SessionRecorder.kt` tworzy checkpointy; `SessionWriteQueue.kt` utrwala kolejkę ponowień. Nie zwalniać bezpieczeństwa eksportu przy zaległym zapisie. |
| Presety | W `:shared` pakiet `org.openmetronome.data` zawiera `ConfigCodec` (format v1) oraz `PresetRules` (nazwa przy zapisie i walidacja oryginalnej nazwy przy odtwarzaniu kopii). `AppData` zachowuje blokady zapisu i sprawdza obecność sampla w transakcji Room. |
| Historia/statystyki | `data/PracticeDatabase.kt` (Room 7), `PracticeTimeline.kt`, `SessionTimelineCodec.kt`. Progi statystyk definiuje `shared/src/commonMain/kotlin/org/openmetronome/data/StatisticsPreferences.kt`. `PracticeStatisticsReader.kt` czyta lekkie podsumowanie i osobną analizę otwieraną na żądanie; Historia ładuje konfigurację pojedynczego odtworzenia w szczegółach. W `:shared` klasy `PracticeStatsCore` i `PracticeAnalysisAccumulator` liczą serie, wykresy i rozkład czasu według tempa oraz metrum. Przebieg starych sesji pozostaje nieznany. [Semantyka](STATISTICS-2.md). |
| Aktywności muzyczne | `domain/model/MusicActivity.kt`, `data/MusicActivityStorage.kt` i operacje w `AppData.kt`. [Schemat i odzyskiwanie](ACTIVITY-FOUNDATIONS-1.3.md). |
| Garmin FIT | `domain/fit/FitBinaryReader.kt` waliduje strumień i jego integralność, `FitActivityReader.kt` rozpoznaje sesje i paruje zdarzenia timera. [Zakres etapu A](FIT-IMPORT-1.3.md). `ui/FitImportViewModel.kt` i `ui/FitImportUi.kt` obsługują [wybór plików i podgląd etapu C](FIT-IMPORT-UI-C.md). |
| Statystyki muzyczne | `MusicStatisticsCore` w `:shared` liczy unię przedziałów, sumy, cele i serie. Android przez `data/MusicStatistics.kt` podaje granice lokalnych dni i zmian strefy, a `AppData.observeMusicStatistics` dostarcza wyniki UI. [Semantyka i ograniczenia](MUSIC-STATISTICS-1.3.md). |
| Grupowanie ćwiczeń | `PracticeGroupingRules` w `:shared` wylicza grupy i korekty. Android w `data/PracticeGrouping.kt` zachowuje czas podglądu, `data/PracticeGroupingStorage.kt` zapisuje korekty. `AppData.observePracticeGrouping()` dostarcza wspólną projekcję dla UI i odświeża ją po zmianach oraz po przekroczeniu progu tylko podczas obserwacji. [Granice, reset i kopie](PRACTICE-GROUPING-1.3.md). |
| Dane przenośne | `StreamingBackupWriter.kt` i `StreamingBackupValidator.kt` strumieniują publiczne kopie v1/v2/v3. `RestoreDiskSnapshot.kt` i `DiskRestoreJournal.kt` przechowują dyskowe migawki i markery restore v2–v4. `RestoreJournal.kt` i `BackupArchive.kt` zapewniają odczyt dawnych dzienników. `SessionCsv.kt` obsługuje eksport analityczny. [Backup](BACKUP-STREAMING-B1.2.md). [Restore](BACKUP-RESTORE-B1.3.md). [Pochodzenie FIT i FIT1](FIT-PERSISTENCE-B2.md). |
| DEV | `app/src/dev/kotlin/org/openmetronome/diagnostics/`: ograniczony bufor, TraceSessionStore, TraceJournal, TraceReports i fabryka. Implementacja magazynu nie należy do PROD. Pełna rejestracja wyłączona w beta. [Zakres i wyniki](V1.1-DEV-INTEGRATION-VALIDATION.md). |
| Warianty/podpis | `app/build.gradle.kts`: prod/dev × debug/release, pakiety i oddzielne klucze. `scripts/package-release.sh` rozpoznaje DEV wyłącznie przez jawne `--dev`, metadane i certyfikat. [Konfiguracja](BUILD-VARIANTS.md). |
| CI/wydanie | `.github/workflows/android.yml` i `scripts/ci-policy.py`: docs/full oraz reuse po zweryfikowanym scaleniu, lokalne linki i stała bramka CI result; full obejmuje także kompilację iOS i testy KMP na symulatorze, JVM/Lint/PCM/buildy, ciche API26/35, izolację i aktualizacje. [Polityka](CI.md). `release.yml`: podpisanie PROD, opcjonalnie DEV (`include_dev`), przed draftem wywołuje `official-upgrade.yml` (1.3.0 i RC1 → 1.4.0 na API 26/35); `scripts/create-release-draft.sh` sprawdza sumy i dobiera pliki/status. `dev-qualification.yml`: oddzielna ścisła kwalifikacja nieaktywnego rejestratora. |

## Weryfikacja zależna od zmiany

- Logika: testy KMP w `shared/src/commonTest/`, wzorzec harmonogramu 1.4.0 w `shared/src/jvmTest/`, testy JVM Androida w `app/src/test/`; implementacja DEV także `app/src/testDev/`.
- UI, Room, recovery i izolacja: `app/src/androidTest/` oraz `androidTestDev/`,
  zawsze na izolowanych danych. `OpenMetronomeTestRunner` blokuje audio. CI sprawdza brak uprawnienia `VIBRATE` w APK.
- PCM offline: `scripts/analyze-click-bank.py`; nigdy nie oznacza fizycznego pomiaru audio.
- Zakres CI: identyczny merge po pełnym CI PR może użyć reuse, zamknięta lista Markdown daje docs; aplikacja/skrypty/workflow i nieznane zmiany dają full. Ręczne uruchomienie zawsze full. Przed tagiem pełna regresja dokładnego main; zielone docs nie zastępuje tego wyniku. [Procedura](CI.md).
- Regresja wydania jawnie wyklucza oznaczony benchmark DEV; nie zalicza go jako PASS.
  Osobne `scripts/qualify-dev-emulator.sh` zachowuje budżet +10% i kończy się błędem przy FAIL.
- Oryginalne podpisane APK: `scripts/verify-upgrade.sh --official-1.3.0` / `--official-1.4.0-rc.1` / `--official` / `--official-beta` / `--official-dev`,
  tylko świeże emulatory, znane hashe/certyfikaty i `install -r`, bez przepodpisywania.

Nie uruchamiać audio/wibracji ani operacji na telefonach bez zgody. Nie czyścić
ani nie odinstalowywać istniejących aplikacji. Manualny odbiór oraz niezmierzony
jitter/latencja są oddzielne od testów automatycznych: [M6](M6-ACCEPTANCE.md).
