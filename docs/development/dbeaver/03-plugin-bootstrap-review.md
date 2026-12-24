# Unabhängiger Review zu Auftrag 03 – Plugin-Bootstrap

## Geprüfter Stand

- **HEAD:** `7c873b2cd19cf4772c6d7a090025c64ba6e8b601` (`main`, `origin/main` gleichauf)
- **Index:** leer gegenüber HEAD (`git diff --cached --quiet` Exit 0; keine gestagten Änderungen)
- **Arbeitsbaum:** 22 geänderte/entfernte tracked Dateien sowie die ungetrackten DBeaver-Artefakte (`docs/usage/dbeaver.md`, `interlis-dbeaver/`, `interlis-explorer-host/`, `ObjectInspection.*`, `XtfHeaderProbe.*`). Die DBeaver-Arbeiten aus 03 und die späteren Änderungen aus 04–08 liegen uncommittet im Arbeitsbaum.
- **Spätere Änderungen:** Der heutige Plugin-Einstieg wurde geprüft: `plugin.xml` registriert Verbindungstyp, Configurator, Editor, Inspector-View, Property-Tester und `New IQL Script`. Die Übergangsaktion aus 03 ist wie in 04 vorgesehen entfernt. Die späteren Änderungen an `DuckDbStore` (direkter `new DuckDBDriver()` aus dem Bundle-Klassenlader) und an der Sitzungs-/Store-Verwaltung wurden in die Bewertung einbezogen.
- **Eigene Änderungen:** Keine Projektdateien geändert, kein Commit. Temporäre Testinstallationen und Build-Ausgaben liegen ausschließlich unter `build/`.

## Target- und Artefaktversion

- **Target:** DBeaver CE **26.2.4**, Snapshot `26.2.4-202611012052`, Branch `release_26_2_4`, Commit `bd20700`, entpackt unter `build/dbeaver-navigation.wPthGu/target/DBeaver.app/Contents/Eclipse`.
  - Anmerkung: `/Applications/DBeaver.app` ist auf diesem Rechner **26.3.1** und wird vom Build korrekt abgelehnt.
- **Verwendete Target-Bundles:**
  - `org.jkiss.dbeaver.core` `26.2.4.202611012052`
  - `org.jkiss.dbeaver.model` `2.0.50.202611012052`
  - `org.jkiss.dbeaver.ui` `5.1.205.202611012052`
  - `org.jkiss.dbeaver.ui.editors.data` `1.0.190.202611012052`
  - `org.eclipse.osgi` `3.24.300.v20260721-1251`
  - `org.eclipse.swt` `3.135.0.v20260819-1952` (+ Cocoa-Fragment)
  - `org.eclipse.jface.text` `3.31.100.v20260814-0956`
  - `org.eclipse.equinox.p2.publisher.eclipse` `1.6.900.v20260809-0656`
  - Mitgelieferte Laufzeit: Temurin `25.0.5`; `jdk.jfr` und `java.xml` sind vorhanden.
- **Artefakt:** `interlis-dbeaver/build/libs/guru.interlis.dbeaver_0.1.0.jar`
- **p2-Repository:** `interlis-dbeaver/build/repository/`
  - `plugins/guru.interlis.dbeaver_0.1.0.jar`
  - `features/guru.interlis.dbeaver.feature_0.1.0.jar`
  - Bundle- und Feature-Version: **0.1.0**
  - SHA-256: `ec196ed9caa65245e5600b1a0fa0f4eea07945c166a911e0ba6b1c7b80020648`
  - Zwei getrennte `clean bundleJar`-Läufe erzeugten denselben SHA-256.

## Befunde nach Schwere

**Keine hohen oder mittleren Befunde.** Die Kernanforderungen aus 03 sind am aktuellen Arbeitsbaum und am installierten Bundle erfüllt. Es bleiben niedrige Befunde bzw. Härtungspunkte:

### Niedrig – Build-Interna werden ins Bundle und p2-Artefakt verpackt
- **Datei:** `interlis-dbeaver/build.gradle:132` (`from compilePlugin`)
- **Beobachtung:** Im Root des Bundles liegt `previous-compilation-data.bin` (81'402 Bytes), die interne Gradle-Incremental-Compile-Datei. Sie ist auch im p2-Plugin-JAR enthalten.
- **Auswirkung:** Kein Laufzeitfehler, aber unnötiger Build-Ballast und ein Artefakt, das interne Compiler-Metadaten enthält. Die Bundle-Ausgabe sollte nur `.class`-Dateien aus dem Compile-Verzeichnis übernehmen.

### Niedrig – Privates Gson-JAR wird vom Target-Bundle verdeckt
- **Dateien:** `interlis-dbeaver/META-INF/MANIFEST.MF:17` (`Require-Bundle: ... org.jkiss.utils`) und `interlis-dbeaver/build.gradle:134`
- **Beobachtung:** Das Bundle packt `lib/gson-2.14.0.jar` privat ein. Im OSGi-Framework wird `com.google.gson.Gson` über den Klassenlader des Plugins dennoch vom Target-Bundle `com.google.gson` geladen, weil `org.jkiss.utils` `com.google.gson` per `visibility:=reexport` weiterreicht. Die private Gson-Kopie wird dadurch nicht verwendet.
- **Auswirkung:** Aktuell kein Fehler, denn DBeaver 26.2.4 enthält ebenfalls exakt Gson `2.14.0`. Es bleibt aber eine verdeckte Kopplung an das Target; bei einer abweichenden Gson-Version im selben Zielbereich könnte das Plugin unbemerkt die Target-Version verwenden. Die private Einbettung von Gson ist damit nicht wirksam isoliert.

### Niedrig (Härtung) – `org.eclipse.swt.events` wird nur über Require-Bundle-Reexports aufgelöst
- **Dateien:** `interlis-dbeaver/META-INF/MANIFEST.MF:18-40` (kein `org.eclipse.swt.events`) und `interlis-dbeaver/src/main/java/guru/interlis/dbeaver/datasource/InterlisConnectionPage.java:59`
- **Beobachtung:** Die Lambda-Signatur von `Text.addModifyListener` verwendet `org.eclipse.swt.events.ModifyListener`; das Paket ist nicht explizit in `Import-Package`. Es wird in 26.2.4 über die Reexport-Kette `org.jkiss.dbeaver.ui` → `org.eclipse.ui` → `org.eclipse.jface` → `org.eclipse.swt` sichtbar. Im OSGi-Probe wurden alle 50 Plugin-Klassen einschließlich `InterlisConnectionPage` samt Signaturen erfolgreich aufgelöst.
- **Auswirkung:** Kein aktueller Fehler; ein expliziter Import von `org.eclipse.swt.events` würde die Auflösung von der Reexport-Kette entkoppeln.

### Hinweis (nicht blockierend) – Absoluter Pfad in generierten p2-Metadaten
- **Dateien:** `interlis-dbeaver/build/repository/content.jar` und `artifacts.jar`
- **Beobachtung:** Der Repository-Name im generierten p2-Metadatensatz enthält die absolute `file:/.../interlis-dbeaver/build/repository`-URL des Build-Verzeichnisses. Die Installation funktioniert unabhängig davon; im Quellcode und in den Buildskripten gibt es keine fest eingebauten Rechnerpfade. Die Metadaten sind damit nur nicht ortsunabhängig/reproduzierbar.

## Tatsächlich ausgeführte Befehle und Ergebnisse

### 1. Build, Plugin-Test und p2-Paketierung

```sh
TARGET="$PWD/build/dbeaver-navigation.wPthGu/target/DBeaver.app/Contents/Eclipse"
./gradlew -PdbeaverHome="$TARGET" \
  :interlis-dbeaver:clean :interlis-dbeaver:pluginTest :interlis-dbeaver:p2Repository
```

- **Ergebnis:** `BUILD SUCCESSFUL` (8 s); `pluginTest`: 13 Tests, 0 Failures, 0 Errors, 0 Skipped.
- **Spätere Wiederholung ohne `clean`:**
  ```sh
  ./gradlew -PdbeaverHome="$TARGET" \
    :interlis-dbeaver:pluginTest :interlis-dbeaver:p2Repository
  ```
  `BUILD SUCCESSFUL` (6 s), 13/13 Tests bestanden.
- Der Test `opensARealConnectionWithAnotherDuckDbDriverLoaded` prüft die Konfliktlage mit einem bereits geladenen zweiten DuckDB-Treiber; der private Treiber wird dabei dem Bundle `guru.interlis.dbeaver` zugeordnet, und der echte Store-Import sowie die Navigator-Metadaten funktionieren.

### 2. Target-Auflösung und Diagnosen

- Ohne `-PdbeaverHome`:
  ```sh
  ./gradlew :interlis-dbeaver:pluginTest
  ```
  -> `Could not determine the dependencies of task ':interlis-dbeaver:pluginTest'.`
  -> `Set -PdbeaverHome to the DBeaver CE 26.2.4 directory containing plugins/.` (Zeile 45)
- Nicht existierender Pfad:
  ```sh
  ./gradlew -PdbeaverHome="$PWD/build/does-not-exist" :interlis-dbeaver:pluginTest
  ```
  -> `Invalid DBeaver target: .../build/does-not-exist/plugins is not a directory.` (Zeile 49)
- Falsch auf das `plugins`-Unterverzeichnis gezeigt:
  -> `Invalid DBeaver target: .../Eclipse/plugins/plugins is not a directory.`
- `/Applications/DBeaver.app/Contents/Eclipse`:
  -> `DBeaver CE 26.2.4 required at /Applications/DBeaver.app/Contents/Eclipse; org.jkiss.dbeaver.core_26.3.1.202612201820.jar declares 26.3.1.202612201820.` (Zeile 69)

Die Auflösung erfolgt bedarfsgesteuert erst für Plugin-Aufgaben; der Target-Pfad wird kontextbezogen und konkret gemeldet.

### 3. Entkopplung von Root-`check`: Dry-Run und tatsächlicher Check

- **Taskgraph-Dry-Run ohne DBeaver-Property:**
  ```sh
  ./gradlew check --dry-run --console=plain
  ```
  -> `BUILD SUCCESSFUL`; der Graph enthält `:interlis-dbeaver:check SKIPPED`, aber **keine** Aufgaben `compilePlugin`, `bundleJar`, `pluginTest`, `p2Repository` oder `stagePublisherSource`. Der Dry-Run belegt ausschließlich den Taskgraphen, keine Ausführung.
- **Tatsächlich ausgeführter Check ohne DBeaver-Property:**
  ```sh
  ./gradlew check --console=plain
  ```
  -> `BUILD SUCCESSFUL` in 1m 7s; 89 Tasks (39 ausgeführt, 50 up-to-date), einschließlich `:interlis-dbeaver:check UP-TO-DATE`. Es wurde kein Target aufgelöst und kein Plugin-Task ausgeführt.

### 4. OSGi- und Klassenlader-Gegenproben

- **Statisch an der erzeugten Packung:**
  - `Bundle-ClassPath`: `.` plus 12 Laufzeit-JARs: acht eigene INTERLIS-Module (`host`, `explorer`, `model`, `repository`, `transfer`, `compiler`, `workspace`, `xtf`) sowie `duckdb_jdbc-2.0.1.0.jar`, `gson-2.14.0.jar`, `antlr4-runtime-4.13.2.jar`, `error_prone_annotations-2.48.0.jar`.
  - Keine Kopien von Eclipse-/DBeaver-Klassen im äußeren Bundle oder in den verschachtelten JARs.
  - `duckdb_jdbc-2.0.1.0.jar` enthält `libduckdb_java.so_macos_arm64` (und weitere Plattformen).
  - `jdeps` auf die gebündelten JARs fand keine fehlenden externen Pakete außer den erwarteten JDK-/Bundle-Paketen; `org.w3c.dom` wird aus der JVM-Bootstrap-Schicht aufgelöst.
- **OSGi-Probe mit tatsächlich installiertem p2-JAR und der gebündelten Temurin-25.0.5-Laufzeit (JVM-Test, nicht Desktop):**
  - Alle 50 Klassen des äußeren Plugin-Bundles geladen und Signaturen aufgelöst: `scanned=50 failures=0`.
  - `InterlisConnectionPage`, `InterlisProvider`, `ObjectInspectorView`, `IqlEditor`, `IqlResultGrid`, `RepositorySiteReader`, `ResolutionLockCodec` erfolgreich geladen.
  - `org.duckdb.DuckDBDriver` und `org.antlr.v4.runtime.ANTLRInputStream` stammen aus dem Plugin-Bundle; `com.google.gson.Gson` stammt vom Target-Bundle `com.google.gson` (siehe Niedrig-Befund); `org.eclipse.swt.events.ModifyListener` vom Target-Bundle `org.eclipse.swt`.
  - Store-Probe über das installierte Bundle: `models=1`, `model=RelationsDemo`, echte IQL-Abfrage mit `rows=2`, danach `shutdown=true`; `privateDriverBundle=guru.interlis.dbeaver`.
- **JVM-Test-Lauf `pluginTest`:** lief mit dem gepackten Bundle im Equinox-Framework der Target-Plattform (Gradle-JDK 25); darin wird zusätzlich ein zweiter DuckDB-Treiber geladen, geöffnet und der Bundle-Store erfolgreich gelesen.

### 5. p2-Installation und erneute Installation in isolierter Testinstallation

Verwendet wurde eine isolierte Kopie unter `build/dbeaver-review/install1/DBeaver.app`, eigener Workspace/Home/Temp unter demselben Verzeichnis; die persönliche Installation blieb unberührt.

- **Erstinstallation per p2-Director:**
  ```sh
  "$APP/jre/Contents/Home/bin/java" -Duser.home="$TEST/home" -jar "$LAUNCHER" \
    -install "$APP" -configuration "$APP/configuration" -data @none -nosplash -consoleLog \
    -application org.eclipse.equinox.p2.director \
    -repository "file:$PWD/interlis-dbeaver/build/repository" \
    -installIU guru.interlis.dbeaver.feature.feature.group
  ```
  -> `Overall install request is satisfiable`; `Operation completed in 1624 ms`.
  - `bundles.info`: `guru.interlis.dbeaver,0.1.0,configuration/org.eclipse.osgi/109/data/654771562/plugins/guru.interlis.dbeaver_0.1.0.jar,4,false`
  - Installiertes JAR SHA-256: `ec196ed9…` = p2-Repository-JAR.
- **Erneute Installation derselben Version in dieselbe Installation:** `Operation completed in 301 ms`; Hash und Datei-mtime unverändert (p2 behandelt die bereits installierte IU als erfüllt). Die dokumentierte Einschränkung in `docs/usage/dbeaver.md:62-65` ist damit bestätigt; nach Codeänderungen ist für einen neuen Inhalt eine frische Testkopie bzw. eine Versionsänderung erforderlich.
- **Deinstallation und erneute Installation:** `-uninstallIU guru.interlis.dbeaver.feature.feature.group` entfernte den Eintrag aus `bundles.info`; das JAR blieb im Equinox-Konfigurationscache liegen. Anschließendes `-installIU` stellte den Eintrag wieder her; Hash weiterhin `ec196ed9…`.
- **Installationsort:** Das p2-JAR wird in dieser DBeaver-Installation unter `configuration/org.eclipse.osgi/.../plugins/` abgelegt und über `bundles.info` referenziert; das ist die tatsächlich verwendete Installation.

### 6. Echter Store-Zugriff im Desktop-Prozess vor und nach Neustart

Isolierte Desktop-Testinstallation: `build/dbeaver-review/install1/DBeaver.app`; eigener Workspace/Home/Temp. Gestartet wurde die echte DBeaver-Anwendung mit gebündelter Temurin-25.0.5-Laufzeit:

```sh
"$APP/Contents/MacOS/dbeaver" \
  -configuration "$APP/Contents/Eclipse/configuration" \
  -data "$TEST/desktop-workspace" -user "$TEST/desktop-home" -consoleLog \
  --launcher.appendVmargs -vmargs \
  "-Duser.home=$TEST/desktop-home" \
  "-Dproduct.config.disable=true" \
  "-Ddbeaver.debug.skip-version-check=true" \
  "-Djava.io.tmpdir=$TEST/desktop-tmp"
```

Die Verbindung wurde im isolierten Workspace als `interlis-demo` vorkonfiguriert (`guru.interlis.dbeaver.xtf`, Treiber `interlis-xtf`, `relations-demo.xtf` + `RelationsDemo.ili`). Mangels Berechtigung für Screen-Capture/AppleEvents war keine visuelle UI-Klickprüfung möglich; die Verbindung wurde über DBeavers eigenen CLI/RPC-Weg ausgelöst:

```sh
"$APP/Contents/MacOS/dbeaver" -configuration "$APP/Contents/Eclipse/configuration" \
  -data "$TEST/desktop-workspace" -con interlis-demo \
  --launcher.appendVmargs -vmargs "-Duser.home=$TEST/desktop-home" \
  "-Dproduct.config.disable=true" "-Djava.io.tmpdir=$TEST/desktop-tmp"
```

- **Vor Neustart:** DBeaver-Log:
  `Connect with 'INTERLIS demo' (interlis-demo)` und
  `Connected to a datasource: id='interlis-demo', databaseProductName='INTERLIS', databaseProductVersion='XTF 2.3 / 2.4', driverName='INTERLIS XTF'`.
  Im isolierten Temp-Verzeichnis entstanden `libduckdb_java*.so` und `interlis-explorer-13547445080529184038/transfer.duckdb`.
- **Nach Neustart** (gleicher Workspace, neuer DBeaver-Prozess, erneutes `-con interlis-demo`):
  Erneute erfolgreiche Verbindung mit derselben Log-Meldung; neuer Store unter `interlis-explorer-15897948471304155576/transfer.duckdb`. Der alte Store blieb in diesem Versuch liegen, weil DBeavers `-stop` intern `System.exit(-1)` ausführt und damit keine geordnete Abmeldung stattfindet. Mit `-disconnectAll` wurde der aktive Store der laufenden Sitzung entfernt; damit ist das normale Trennen/Aufräumen bestätigt. Der alte Verzeichnisrest ist eine Folge des verwendeten Zwangs-Beendigungswegs, kein Befund gegen den normalen Trennpfad.
- Die Verbindung wurde über DBeavers Extension-Registry aufgelöst; damit ist belegt, dass das installierte Bundle mit seinem heutigen `plugin.xml`-Einstieg geladen und aktiv genutzt wird.

## Offene Grenzen

- **Keine visuelle GUI-Prüfung:** New-Connection-Dialog, Navigator-Darstellung und Klicken in DBeaver konnten wegen fehlender Screen-Capture-/AppleEvents-Berechtigung nicht automatisiert geprüft werden. Geprüft wurden stattdessen echte DBeaver-Workbench-Prozesse mit `-con`, `-disconnectAll` und `-stop`, das tatsächlich installierte p2-Bundle, OSGi-Klassenauflösung und echte Store-Dateien.
- **Kein Test eines Inhaltswechsels bei unveränderter Version 0.1.0:** Die gleiche p2-Version installiert nicht neu; das ist dokumentiert und durch den No-op-Lauf bestätigt. Eine frische Testkopie nach Codeänderung wurde nicht erneut mit einem geänderten Bundle-Inhalt durchgespielt.
- **Kein Test auf weiteren Plattformen:** Die Prüfungen gelten für macOS ARM64 mit DBeaver CE 26.2.4 und Temurin 25.0.5. Die native DuckDB-Bibliothek wurde in dieser Kombination aus dem Bundle geladen und verwendet.
- **`pluginTest` allein prüft nicht die SWT-UI der Verbindungsseite:** Der automatisierte Test umgeht die DBeaver-Extension-Registry und lädt den Provider reflektiv. Die Extension-Registrierung und der Store-Zugriff im installierten Bundle wurden deshalb zusätzlich über den echten Desktop-Prozess verifiziert.
