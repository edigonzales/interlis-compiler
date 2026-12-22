# Compiler-Freigabeprüfung

## Vertragsversionen

Vergleiche im Freigabereview die öffentlichen Verträge mit der letzten
veröffentlichten Version. Prüfe und dokumentiere die Versionsentscheidung
für jede betroffene Fläche separat.

- Öffentliche Java-SDK-API
- Diagnosekatalog
- Bridge-Protokoll
- Browser-Buildmanifest
- Unterstützte INTERLIS-Sprachprofile
- Quelltextformatierung
- Diagrammschema

Erhöhe bei einem inkompatiblen Bruch die betroffene Vertragsversion im
selben PR und aktualisiere Verbraucher, Vertragstests und Dokumentation.
Begründe bei kompatiblen Änderungen die Versionsentscheidung. Die Tests
prüfen die Übereinstimmung der veröffentlichten Versionsangaben. Das Review
bewertet die Kompatibilität anhand der Verträge und ihrer Verbraucher.

## Plattformen und Ablauf

Der [Workflow](../../.github/workflows/jvm-snapshots.yml) verwendet Temurin
25.0.3. Linux x64 und Windows x64 führen jeweils `packageTest`
und `compilerAppZipChecksum` aus. Sie laden die geprüften Compiler- und
Validator-Anwendungen inklusive Laufzeit sowie die SHA-256-Prüfsumme des
Compiler-ZIPs als Workflow-Artefakte hoch.

Die macOS-CI pausiert. Lokale Builds für Apple Silicon bleiben möglich.
Ein älterer macOS-Classifier in den Maven-Metadaten zählt nicht zur aktuellen Veröffentlichung.

Beide Jobs prüfen zusätzlich die Compiler-GUI mit `guiImageTest` und
`guiAppTest` und erzeugen mit `compilerGuiAppZipChecksum` die Prüfsumme
des getesteten ZIPs. Linux führt auch `guiBindistTest` und
`compilerGuiZipChecksum` aus. Die Fensterprüfungen laufen dort unter Xvfb.
Die GUI-Archive und ihre Prüfsummen liegen in separaten Workflow-Artefakten.
Die [Desktop-Abnahme](testing.md#direkte-prüfungen) prüft den Doppelklick
im jeweiligen Dateimanager.

Linux führt zusätzlich `check`, `compilerZipChecksum`, die
[Tests der Snapshot-Prüfung](testing.md#direkte-prüfungen), die Compiler Test
Suite und die Validator Test Suite aus. Windows prüft gezielt CLI, Repository
und Validator.

Der Portable-Job prüft die erzeugten TeaVM-JS- und WasmGC-Artefakte mit Node
und Chromium. Dazu gehören Client, Worker, Diagrammprojektion und der
Validator-WasmGC-Probe. Für eine Browserveröffentlichung werden die
zugesagten Browser mit den tatsächlichen Browserartefakten geprüft.

## Veröffentlichung

Compiler- und LSP-Artefakte werden ausschliesslich als Maven-Snapshots über die
CI auf `main` veröffentlicht. Dafür werden keine GitHub-Releases oder
Versionstags erstellt.

Nur ein Push auf `main` mit erfolgreichen Jobs für Linux, Windows
und die portablen Backends löst die Veröffentlichung aus. Fehlt ein Runner,
wartet die gesamte Publikation. Pull Requests und manuelle Läufe bleiben
ohne Veröffentlichung.

Der Publish-Job übernimmt die Compiler- und LSP-ZIPs desselben Workflow-Laufs ohne Neubau.
Vor dem ersten Upload prüfen `verifyCompilerCliZips` und `verifyCompilerGuiZips`
die Dateinamen und SHA-256-Prüfsummen der beiden CLI-ZIPs, der beiden GUI-ZIPs
und der GUI-Bindist. Der Job veröffentlicht
zuerst die plattformunabhängige Bindist unter
`guru.interlis:interlis-compiler-bindist` im
[SOGEO-Snapshot-Repository](https://jars.sogeo.services/snapshots/). Das Paket enthält
POSIX- und Windows-Launcher und setzt Java 25 voraus. Der Workflow prüft
auch die Bindist vor und nach dem Upload anhand ihrer Prüfsumme.
Im GitHub-Actions-Environment
`jvm-snapshots` liegen `SOGEO_MAVEN_USERNAME` und
`SOGEO_MAVEN_PASSWORD` für das SOGEO-Konto mit Schreibrechten im
Snapshot-Repository.

Danach veröffentlicht Gradle mit
`publishCompilerCliSnapshotPublicationToJvmSnapshotsRepository` die
[Compiler-CLI mit Laufzeit](../usage/compiler.md#starten) unter
`guru.interlis:interlis-compiler-cli:0.2.0-SNAPSHOT`. Eine Maven-Publikation
enthält ein gemeinsames POM und je ein ZIP für `linux-x64` und `win32-x64`. Die Validator-ZIPs mit Laufzeit bleiben Workflow-Artefakte.

Die [Compiler-GUI](../usage/desktop.md) folgt mit zwei Maven-Publikationen.

- `guru.interlis:interlis-compiler-gui-bindist:0.2.0-SNAPSHOT` enthält ein
  ZIP ohne Classifier mit den Modulen und Startskripten für Java 25.
- `guru.interlis:interlis-compiler-gui:0.2.0-SNAPSHOT` enthält ein gemeinsames
  POM und je ein ZIP mit Laufzeit für `linux-x64` und `win32-x64`.

`tools/release/verify-snapshot.cjs` liest die Maven-Metadaten und verlangt
für jeden Classifier genau ein ZIP mit demselben Zeitstempel und derselben
Buildnummer. Es lädt die ZIPs erneut herunter, vergleicht die SHA-256-Werte
mit den geprüften Eingaben und schreibt Downloadlinks und Prüfsummen in die
Jobzusammenfassung. Bei einem Fehler bricht der Job ab. Bereits hochgeladene
Dateien können im Repository verbleiben.

Das plattformunabhängige LSP-ZIP wird aus demselben Workflow unter
`guru.interlis:interlis-lsp-distribution:0.2.0-SNAPSHOT@zip` veröffentlicht.
Der Workflow vergleicht auch dieses heruntergeladene ZIP mit dem geprüften Input.
Die Editor-Protokoll- und Diagrammversionen stehen im Wire-Inhalt.

`publishValidatorSnapshot` veröffentlicht Java-25-JARs mit POM,
Gradle-Modulmetadaten und Quellen unter `guru.interlis`. Auf die Module
`interlis-model` und `interlis-compiler` folgen Workspace, Transfer, XTF,
Repository und die fünf Validierungsmodule. Abschliessend folgt
`guru.interlis:interlis-validator-bindist:0.2.0-SNAPSHOT@zip` ohne Laufzeit.
Die Linux-Prüfung startet den entpackten Validator. Der Publish-Job
übernimmt dieses ZIP über `-PverifiedValidatorDir=publication/validator`
und prüft seine SHA-256-Prüfsumme vor und nach dem Upload. Die
[SDK-Anleitung](../usage/sdk.md#validator) zeigt die Einbindung.

Für einen lokalen LSP-Producer-/Consumer-Test verwende ein leeres temporäres
Maven-Dateirepository.

```sh
./gradlew :interlis-lsp:distZip packageTest
./gradlew publishLspSnapshotPublicationToLspTestRepository \
  -PlspTestRepository=/absolute/temp/maven
```

In der Extension löst `./gradlew stageLsp -PlspRepository=file:///absolute/temp/maven/`
dieselbe Maven-Koordinate auf. Die normale CI bezieht sie vom Snapshot-Repository.
