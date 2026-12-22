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
- `./gradlew packageTest` prüft die entpackten CLI- und SDK-Pakete, die
  SDK-Beispiele und den installierten LSP-Prozess. Die Compiler-Anwendung
  muss ohne System-Java die erwartete Version und den Git-Commit melden.
  Der LSP-Check braucht Node.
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
- `./gradlew validatorTestSuite -PvalidatorTestSuiteDir=../suite-interlis` führt
  die Validator Test Suite gegen die modulare Validator-Installation aus. Gradle gibt den Commit
  des Suite-Checkouts aus. Die Ergebnisse liegen unter
  `build/conformance/validator-test-suite/` und `build/test-results/validatorTestSuiteAdapterTest/`.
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

- Die [Buildanleitung](build.md#portable-backends) zeigt die Node-Smokes für die
  erzeugten JS-/WasmGC-Artefakte. Der Portable-CI-Job führt `browserSmoke`
  und `validationBrowserSmoke` mit Chromium aus. Die Validatorprobe
  kompiliert ihr Modell und prüft neutrale Transferwerte im WasmGC-Artefakt.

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
Reihenfolge der Dateien und fehlerhafte Transfers.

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
CLI- und LSP-Verträge prüfen tatsächliche Streams, Status, Prozessabschluss,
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

## Validator Test Suite

Die Klasse `GebaeudeRegister` darf den Namen ihres Topics tragen.
Der Compiler akzeptiert diese Modellierung in 2.3 und 2.4 gemäss
[Entscheidung 09](../contracts/norm-decisions.md#decision-09).
Gradle kompiliert die unveränderten Originaltests zusammen mit dem
Validatoradapter. Die Suite prüft INTERLIS 2.3 und XTF 2.3 über den Launcher aus
der mit `installDist` gebauten Installation. Bei `RHE.T05a/b` und `RSU.T17a/d` übergibt
der Adapter die Suite-Modelle explizit, damit der XTF-Reader den abweichenden
Modellnamen oder die Version im Header diagnostiziert. Für einen Einzelfall
verwende beispielsweise `-PvalidatorTestSuiteFilter='.*ConstraintTest\.RKo_T09a'`.

Die [Abweichungsliste](../../testdata/conformance/validator-test-suite-deviations.tsv)
dokumentiert die erwarteten Befunde. Technische Fehler, unerwartete Failures,
ein inzwischen bestandener Baselinefall und eine leere Auswahl lassen die
Prüfung fehlschlagen.

Am Upstream-Stand `f307111` bestehen 222 von 223 Originaltests.
`RKo.T09a` prüft UNIQUE über Rollenpfade eingebetteter Beziehungen.
`RSU.T05a/b` prüfen Aussenrand und berührende Enklave in einem Randzug
(INTERLIS 2.3 §2.8.13.1, Figur 22).
`RPO.T02a/b` prüfen unzulässige Überlagerungen und Schnitte im
Segmentinneren. Bei `RPO.T02c` ist die Kreuzung zulässig, weil beide
Durchgänge dort einen Segmentendpunkt haben. Die
[Normauslegung](../contracts/norm-decisions.md#gemeinsame-segmentendpunkte-bei-linienzügen)
dokumentiert diese Kompatibilitätsregel.

`RSU.T18a–e` prüfen `INTERLIS_ext.areAreas2` pro Objekt und `RSU.T19a–e`
prüfen `INTERLIS_ext.areAreas3` über eine Objektmenge. Beide Reihen
verwenden den TEXT-Pfad `Geom->Geom1->Geom2`. `T18d` und `T19e` sind
die positiven Originalfälle. ilivalidator 1.15.1 bestätigt die zehn Erwartungen.

Bei `RSU.T16a` akzeptieren
der native Validator und ilivalidator 1.15.1 den gelieferten Kurvenrand,
für den das Original einen Fehler erwartet.
Die [Abweichungen im Detail](validator-test-suite-deviations.md)
beschreiben die Originalerwartungen und die beobachteten Befunde.

`RAt.T09e/g` prüfen die numerische Bereichsprüfung nach Rundung auf
die Modellpräzision. `RAt.T11a/b` prüfen, dass der Validator ungültige BID und TID bei einem
wirksamen `UUIDOID`-Wertebereich auch in XTF 2.3 FULL ohne `OIDSPACES` meldet.
