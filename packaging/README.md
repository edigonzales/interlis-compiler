# Distributionsdateien

Baue die Pakete mit dem Gradle-Wrapper und einem Java-25-JDK. Die Quellen
in diesem Verzeichnis liefern Pakettexte, Lizenzen und Windows-Launcher.

| Quelle | Gradle-Aufgabe | Distributionsziel |
|---|---|---|
| `compiler/`, `windows/interlis-compiler.bat` | `compilerZip` | Compiler-Snapshot-ZIP mit `cli/` unter `build/distributions/compiler/` |
| `compiler-gui/`, GUI-Installation und `guiLicenses` | `compilerGuiZip` | GUI-Bindist mit `gui/bin/`, `gui/lib/` und `Licenses/` für Java 25 |
| `:interlis-compiler-gui:guiApp` | `compilerGuiAppZip` | Installerfreie [Desktop-App](../docs/usage/desktop.md) mit Laufzeit unter `build/distributions/compiler-gui/<classifier>/` |
| Compiler-Installation und `examples/sdk/` | `sdkZip` | Compiler-SDK unter `build/distributions/sdk/sdk.zip` |
| Compiler-Installation und `licenses/` | `compilerAppZip` | Compiler-Anwendung mit Laufzeit unter `build/distributions/apps/` |
| `validator/`, `windows/interlis-validator.bat`, `licenses/` | `:interlis-validator-cli:installDist`, `validatorAppZip` | Lokale Installation und Validator-Anwendung mit Laufzeit unter `build/distributions/apps/` |
| `lsp/`, `windows/interlis-lsp.bat`, `licenses/` | `:interlis-lsp:distZip` | Plattformunabhängiges LSP-ZIP unter `interlis-lsp/build/distributions/` |

Die [GUI-Icons](../interlis-compiler-gui/src/main/icons/) enthalten die
SVG-Vorlage und die fertigen Formate. `jpackage` verwendet ICNS auf macOS,
ICO auf Windows und PNG auf Linux. Dasselbe PNG liegt als Fenster- und
Dock-Icon im GUI-Modul. Bei einem Iconwechsel alle Formate zusammen ersetzen.

`compilerAppZip` verwendet die Plattform des Buildrechners als Classifier.
Die [Snapshot-Publikation](../docs/development/release.md#veröffentlichung)
übernimmt die ZIPs für `linux-x64`, `win32-x64` und `darwin-arm64` unverändert
unter der Maven-Artifact-ID `interlis-compiler-cli`.

Die Validator-Pakete beziehen `licenses/Grammar-NOTICE.txt` aus der
[Grammatik-Notice](../interlis-compiler/src/main/antlr/NOTICE).
Buildaufgaben und Plattformen sind in der [Buildanleitung](../docs/development/build.md)
und der [Freigabeprüfung](../docs/development/release.md) beschrieben.
