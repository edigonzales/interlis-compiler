# Tests

Wähle Prüfungen anhand der betroffenen [Anforderungen](../contracts/requirements.md),
Verbraucher und Risiken. Ein JVM-Test belegt weder einen Browserlauf noch einen
CLI-Prozess. Ein erfolgreicher Parserlauf belegt keine vollständige semantische
Abdeckung. Wiederverwendbare Belege brauchen identische relevante Eingaben,
ausgeführte Prozesse, Rohberichte und bekannte Skips.

## Direkte Prüfungen

Führe JVM-Tests mit einem normalen Benutzerkonto aus. Die Dateirechtetests
prüfen tatsächliche Schreibverbote des Betriebssystems.

- `./gradlew test` oder `./gradlew check` führt die regulären JVM-Tests aus.
- `./gradlew :interlis-compiler:test --tests '*SyntaxContractTest'` wählt eine
  JUnit-Klasse. `--tests '*SyntaxContractTest.rejectsTrailingContentAndUnsupportedVersion'`
  wählt eine Methode.
- `./gradlew packageTest` prüft die entpackten CLI- und SDK-Pakete und die
  SDK-Beispiele. Die Compiler-Anwendung
  muss ohne System-Java die erwartete Version und den Git-Commit melden.
- `node --test tools/release/verify-snapshot.test.cjs` prüft die Zuordnung
  der Maven-Classifiers und die gemeinsame Snapshot-Version der ZIPs.
- `./gradlew compilerTestSuite` führt die gepinnte Compiler Test Suite für
  INTERLIS 2.3 und 2.4. Der Build prüft die SHA-256 des Archivs vom GitHub-Spiegel.
  `-PcompilerTestSuiteFilter='^ili23\.Class23Test\.classComplete$'` wählt einen Fall.
  Die [Baseline](../../testdata/conformance/compiler-test-suite-baseline.json) enthält die fachlichen
  Abweichungen. Der Runner speichert die Antwort jedes Originalfalls im nativen
  Report. Der gepinnte Runner fragt die Version mit `-version` ab. Für die
  Identifikation eines Laufs verwende den Launcher aus `run-config.json`,
  seine Ausgabe von `version --json`, das verwendete JDK sowie die SHA-256
  des Launchers und seiner JARs. Die [direkten JVM-Tests](../../interlis-compiler-cli/src/test/java/guru/interlis/cli/LanguageDecisionTest.java)
  prüfen die konkreten Diagnosen und Kontrollen. Die Berichte liegen unter
  `build/conformance/compiler-test-suite/`.
- `./gradlew :interlis-compiler-gui:test` prüft Modellimporte mit lokalen
  HTTP-Gegenstellen, Compilerentscheidungen, Einstellungen, Syntaxfarben und
  Quellpositionen ohne Desktop. `./gradlew guiImageTest` prüft das Laufzeitimage.
- `./gradlew guiShellTest` prüft das Hauptfenster auf einem Desktop.
  `./gradlew :interlis-compiler-gui:guiProbe -PguiProbe=compile` prüft
  Dateiauswahl, manuelle Prüfung und Abbruch. Mit `-PguiProbe=diagnostics`
  prüft dieselbe Aufgabe Sortierung, Quellnavigation, Sprach- und Themenwechsel
  und schreibt Fensteraufnahmen für 1000 × 690 und 640 × 470 unter
  `interlis-compiler-gui/build/gui/probes/diagnostics/`. Das Profil
  `-PguiProbe=lifecycle` prüft Tastaturbedienung, Einstellungen und Schliessen
  während eines laufenden Auftrags.
- `./gradlew guiBindistTest` entpackt die GUI-Bindist, prüft den Start über
  das plattformeigene Skript mit `--dry-run` und öffnet das Hauptfenster
  mit den entpackten Modulen und einem externen JDK 25.
- `./gradlew guiAppTest` entpackt das native ZIP ausserhalb des Checkouts.
  Der Test vergleicht Launcher und Laufzeit mit dem Build und prüft die
  Lizenzen. Über den nativen Launcher einer temporären Testkopie prüft er
  Fenster, About-Dialog samt Git-SHA, Schrift, Fehlerstelle, Modellimport
  und reguläres Schliessen. Auf macOS ARM64 prüft er zusätzlich Signatur,
  Fenster und Beenden der unveränderten App mit Swift. Fensterprüfungen
  brauchen einen Desktop. Unter Linux genügt
  `xvfb-run -a ./gradlew guiBindistTest guiAppTest`.
- Für die Desktop-Abnahme auf jedem Zielsystem das heruntergeladene
  [Plattform-ZIP](../usage/desktop.md#herunterladen-und-starten) vollständig
  entpacken und den Launcher aus dem Dateimanager doppelklicken. Prüfe auf
  einem Rechner ohne System-Java, dass das Hauptfenster ohne Terminal oder
  Installer erscheint und sich regulär schliessen lässt. Halte Betriebssystem,
  Dateimanager, Commit und allfällige Startbeschränkungen fest.

- Die [Web-Tests](https://github.com/edigonzales/interlis-web/blob/main/docs/development/build.md) prüfen JS und WasmGC mit Node,
  den Worker und die separate Validatorprobe mit Chromium.

## Testinhalte

Quelltexttests decken exakte Revisionen, UTF-16, astrale Zeichen, CR/LF,
Kommentare, Recovery und vollständigen Dateiverbrauch ab. Compilerprüfungen
unterscheiden gültige Closure, partielle Analyse, fehlende Eingaben,
abgelehnte Warnungen, Abbruch und interne Fehler. Semantische Goldens halten
Typen, Referenzen, effektive Reihenfolge, Übersetzungen, Rollen und Projektionen
fest. Nur Akzeptanz oder Exitcode genügen dafür nicht.

Der Compiler-Regressionstest verwendet [IlisMeta16, Version 2022-10-10](../../testdata/conformance/metamodel/IlisMeta16.ili)
aus dem [INTERLIS-Modellrepository](https://models.interlis.ch/core/IlisMeta16.ili)
bytegetreu (SHA-256 `a6aecc507b8000f3cead3ae593200491153540ae4c74e033a4af4af8e3935dda`).
Derselbe Modelltext liegt mit LF-Zeilenenden im
[ili2c-Quellstand b93884b](https://github.com/claeis/ili2c/blob/b93884b2a12ce294e563738c7e901f800e3719b5/standard/IlisMeta16.ili).
Die [LGPL 2.1](../../testdata/conformance/metamodel/LICENSE.lgpl) liegt bei der Fixture.
Der Test prüft die Bindung von `BASKET OID AS` an die Modelldomäne und
die Rollen der gleichnamigen Topic-Assoziation.

### DatasetIdx16

Der [Compiler-Test](../../interlis-compiler/src/test/java/guru/interlis/compiler/ScopeNamespaceContractTest.java)
liest dieselben unveränderten Ressourcen wie der Katalogleser.
Die Modellversionen sind unabhängig von der Version des Datensatzes.

| Version | Quelle | SHA-256 |
|---|---|---|
| [2018-11-21](../../interlis-repository/src/main/resources/guru/interlis/repository/2018-11-21/DatasetIdx16.ili) | [ili2c, Stand 0c442db](https://github.com/claeis/ili2c/blob/0c442db37e4cf3979ea1eb415de33dd91c05721e/standard/DatasetIdx16.ili) | `aa1fd3c72a2a94cdb2b64275b9092c2409023c21ccfa7152fa64167c96866388` |
| [2022-10-10](../../interlis-repository/src/main/resources/guru/interlis/repository/2022-10-10/DatasetIdx16.ili) | [INTERLIS-Modellrepository](https://models.interlis.ch/core/DatasetIdx16.ili) | `6669a63a45eb217f363d9003ba9904b7793906844d732530a1f679eeecd17569` |

Die [Katalogtests](../../interlis-repository/src/test/java/guru/interlis/repository/DatasetIndexTest.java)
prüfen Versionsauswahl, wiederverwendete Pläne, isolierte Indexstände,
Reihenfolge der Dateien und fehlerhafte Transfers. `DatasetIndex` akzeptiert
zusätzlich eine Zuordnung von ursprünglichen HTTPS-Katalogadressen zu
lokalen Kopien. `resources` und `resource` liefern Kennung, Version und URI.
Die bisherigen Pfadmethoden bleiben für lokale Aufrufer bestehen. Die
Erweiterung ist additiv. Die Auflösung bleibt auf das Repository beschränkt
und führt keinen Netzabruf durch. Abruf, Freigabe und Cache liegen beim Host.

### Weitere Integrationsprüfungen

Workspace- und Editorprüfungen vergleichen frische und wiederverwendete
Analyse, späte Abhängigkeiten, Unicode-Deltas, Abbruch, stale Resultate,
Cachegrenzen und dokumentübergreifende Edits. Projektionsprüfungen kontrollieren
Identitäten, Filter, Budgetgrenzen und getrennte Layout-/Navigationseffekte.
Diagnosetests prüfen stabile Codes, strukturierte Argumente, Quellbereiche und
unterschiedliche Renderer. Laufbeobachtung muss deterministisch und isoliert
bleiben, auch bei einer fehlerhaften Senke.

Repositoryprüfungen verwenden lokale HTTP-Gegenstellen und feste Uhren.
Wichtige Gegenproben betreffen selektierte Version, negativen Treffer,
MD5-/SHA-Integrität, Fristgrenze, Offlinecache, Proxy, Redirect und Fehler.
CLI-Verträge prüfen tatsächliche Streams, Status, Prozessabschluss,
Ausgabeatomizität, Revisionen und veröffentlichte Diagnosen.

Differentialtests unterscheiden normativ bestätigte Abweichungen,
Implementierungsunterschiede und Defekte der Referenzwerkzeuge. Die
[Sprachentscheidungen und ihre Normquellen](../contracts/norm-decisions.md)
geben den Massstab.
Robustheitsläufe brauchen begrenzte Eingaben, Zeit- und Ressourcenbudgets,
reproduzierbare Seeds sowie explizite Grenzen für Exits und Skips.

## Prüfergebnisse

JUnit-XML und Prozesslogs liegen in den Buildausgaben. Halte für eine Prüfung
Toolchain, Plattform, relevante Eingaben, Commit, Befehle, Exits und Skips fest.
Die [Freigabeprüfung](release.md) beschreibt die Auslieferungsprüfungen.
Die [Messanleitung](benchmarks.md) beschreibt Compiler- und Validatorvergleiche.

[Validator Test Suite und Abweichungen](https://github.com/edigonzales/interlis-validator/blob/main/docs/development/testing.md#validator-test-suite) werden beim Validator gepflegt.
