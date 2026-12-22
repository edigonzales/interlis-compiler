# Build und Toolchains

Der Gradle-Wrapper baut alle JVM-Module und die portablen Backends.
Setze `JAVA_HOME` auf ein Java-25-JDK. Unter Windows verwende `gradlew.bat`.

```sh
./gradlew build
./gradlew check
./gradlew :interlis-compiler:test --tests '*SyntaxContractTest'
```

Gradle generiert die ANTLR-Klassen unter `interlis-compiler/build/`. ANTLR
4.13.2 läuft mit separater Generator- und Laufzeitkonfiguration. Das
Compiler-Source-JAR enthält die Grammatikquellen und ihre Lizenz. Die Produkte
starten auf dem Modulpfad. Gradlex patcht Whitebox-Tests in das jeweilige
Produktmodul. Testberichte liegen unter `build/test-results/` und
`build/reports/tests/` des jeweiligen Projekts. `./gradlew clean` entfernt
die Buildausgaben.

## Optionaler Maven-Mirror

Mit Zugangsdaten bezieht Gradle Plugins und Abhängigkeiten aller Teilprojekte
ausschliesslich über den [SOGEO-Mirror](https://jars.sogeo.services/maven-all/).
Ohne Zugangsdaten verwendet Gradle Maven Central und fragt für Plugins
zuerst das Gradle Plugin Portal ab.

Verwende ein Konto mit Leserechten und setze beide Umgebungsvariablen
beispielsweise über einen Secret Manager. Für eine lokale zsh-Sitzung
kannst du die Werte auch interaktiv eingeben.

```zsh
read "SOGEO_MAVEN_MIRROR_USERNAME?Benutzername: "
read -s "SOGEO_MAVEN_MIRROR_PASSWORD?Passwort oder Token: "
echo
export SOGEO_MAVEN_MIRROR_USERNAME SOGEO_MAVEN_MIRROR_PASSWORD
```

Alternativ hinterlege beide Werte in deiner persönlichen
`~/.gradle/gradle.properties`. Halte die Datei nur für dich lesbar.

```properties
sogeoMirrorUsername=dein-benutzer
sogeoMirrorPassword=dein-passwort-oder-token
```

Jede gesetzte Umgebungsvariable hat Vorrang vor der zugehörigen Property.
Zwei leere Werte deaktivieren den Mirror. Fehlt nur ein Wert, bricht Gradle
bei der Konfiguration ab. Bei einem Anmeldefehler wechselt Gradle weder zu
Maven Central noch zum Gradle Plugin Portal. Prüfe den Zugriff mit
`./gradlew :interlis-compiler:compileJava --refresh-dependencies`.

Lege in GitHub unter **Settings → Secrets and variables → Actions → Repository secrets**
die beiden Secrets `SOGEO_MAVEN_MIRROR_USERNAME` und
`SOGEO_MAVEN_MIRROR_PASSWORD` an. Der Workflow verwendet sie in den
Gradle-Schritten. Ohne verfügbare Secrets, etwa bei Fork-PRs, bleiben Maven
Central und das Gradle Plugin Portal aktiv. Die [Zugangsdaten für Snapshot-Veröffentlichungen](release.md#veröffentlichung)
bleiben separat.

## JVM und Auslieferung

| Gradle-Aufgabe | Ausgabe oder Funktion |
|---|---|
| `:interlis-compiler-cli:installDist` | `interlis-compiler-cli/build/install/interlis-compiler/` |
| `compilerZip compilerZipChecksum` | Compiler-ZIP und Prüfsumme unter `build/distributions/compiler/` |
| `compilerAppZip compilerAppZipChecksum` | Compiler mit Java-Laufzeit und zugehörige `SHA256SUMS` unter `build/distributions/apps/` |
| `:interlis-validator-bindist:validatorZip` | Validator für Java 25 ohne Laufzeit unter `interlis-validator-bindist/build/distributions/` |
| `validatorAppZip` | Validator mit Java-Laufzeit unter `build/distributions/apps/` |
| `sdkZip` | `build/distributions/sdk/sdk.zip` als Compiler-SDK mit CLI und Compilerbeispielen |
| `:interlis-lsp:installDist` | Modularer Launcher unter `interlis-lsp/build/install/interlis-lsp/` |
| `:interlis-lsp:distZip` | Plattformunabhängiges LSP-ZIP mit Modulpfad, Wire-Dateien und Lizenzen |
| `packageTest` | Prozessprüfungen für Compiler, SDK, Validator und LSP. Benötigt Node für LSP. |
| `:interlis-compiler-gui:run` | Modularer Desktop-Start |
| `:interlis-compiler-gui:guiRuntime` | Verlinkte Laufzeit unter `interlis-compiler-gui/build/gui/runtime/` |
| `:interlis-compiler-gui:guiApp` | Natives jpackage-App-Image für den Buildrechner unter `interlis-compiler-gui/build/gui/` |
| `compilerGuiZip compilerGuiZipChecksum` | Plattformunabhängige GUI mit Startskripten und Prüfsumme unter `build/distributions/compiler-gui/bindist/` |
| `compilerGuiAppZip compilerGuiAppZipChecksum` | GUI mit Java 25 und Prüfsumme unter `build/distributions/compiler-gui/<classifier>/` |

Die [Desktop-App](../usage/desktop.md) verwendet `jpackage --type app-image`
mit der verlinkten GUI-Laufzeit. Baue jedes Plattform-ZIP auf dem jeweiligen
Zielsystem. Auf macOS archiviert `ditto` das signierte Bundle inklusive
symbolischer Links. Der GUI-Modulpfad enthält den von Gradlex ergänzten
ANTLR-Deskriptor.

`compilerRuntime` verlinkt die CLI und ihre Abhängigkeiten mit `jlink` direkt
in die Java-25-Laufzeit. Bei der CLI erhält ANTLR nur dafür einen Moduldeskriptor.
Damit hängt der Start aus dem entpackten ZIP weder von externen Modulpfaden
noch von den Änderungszeiten entpackter Anwendungs-JARs ab.

`compilerAotCache` führt mit dieser Laufzeit `check --offline --no-cache`
für Legacy, Base, Survey und IlisMeta16 aus. HotSpot erzeugt dabei den
AOT-Cache für genau diese Laufzeit und Plattform. `compilerAppZip` liefert
ihn unter `runtime/lib/compiler.aot` aus. Die plattformunabhängige Bindist
und das SDK enthalten weiterhin die einzelnen JARs und benötigen Java 25.

Die binären JARs von `interlis-compiler` und `interlis-model` speichern ihre
Einträge unkomprimiert. Dadurch entfällt die Dekompression dieser Klassendateien
beim JVM-Start. Die Distributions-ZIPs bleiben komprimiert. Die einzeln
veröffentlichten Maven-JARs benötigen entsprechend mehr Speicherplatz.

Die [Testanleitung](testing.md) beschreibt die separaten Konformitäts- und
Desktopprüfungen. [Packaging](../../packaging/README.md) ordnet die Paketquellen ihren Distributionszielen zu.

## Portable Backends

Verwende Node.js 24.22.0 und setze `INTERLIS_NODE` auf das absolute
Executable. Installiere die gepinnten Abhängigkeiten des Browserpakets mit
`npm ci` in `interlis-wasm-teavm`. GraalVM Web Image benötigt zusätzlich
`GRAALVM_HOME` mit SVM-Wasm und `BINARYEN_HOME` mit `bin/wasm-opt`.
Die [Freigabeprüfung](release.md#plattformen-und-ablauf) beschreibt die CI-Jobs
und die Prüfungen vor einer Browserveröffentlichung.

```sh
export INTERLIS_NODE=/absolute/node-24.22.0/bin/node
export PATH="$(dirname "$INTERLIS_NODE"):$PATH"
npm ci --prefix interlis-wasm-teavm
./gradlew "-PnodeExecutable=$INTERLIS_NODE" \
  :interlis-wasm-teavm:teavmJsTest :interlis-wasm-teavm:teavmWasmTest \
  :interlis-wasm-teavm:browserClientTest
```

TeaVM und Web Image verwenden die Laufzeit ihrer direkten Gradle-Projektabhängigkeiten.
Der Browserharness übernimmt die Versionsangaben der modularen Compiler-CLI.

- `:interlis-wasm-teavm:buildWasmGC` erzeugt die WasmGC-Dateien.
- `:interlis-wasm-teavm:prepareBrowserHarness` baut das Browserpaket.
- `:interlis-wasm-teavm:browserSmoke` prüft dieses Paket mit Chromium.
  `:interlis-wasm-teavm:browserCheck` prüft zusätzlich Firefox und Playwright-WebKit.
- `:interlis-wasm-teavm:safariSmoke` startet die Probe mit installiertem Safari.
- `:interlis-wasm-webimage:webImageSmoke` prüft das experimentelle Web-Image-Backend.

Installiere für Browserproben den entsprechenden gepinnten Playwright-Browser,
beispielsweise mit `npm exec -- playwright install chromium` in
`interlis-wasm-teavm`.
