# INTERLIS Compiler

Der Compiler prüft INTERLIS-Modelle (.ili) der Versionen 2.3 und 2.4.
Dieses Repository enthält die CLI, die Desktop-Anwendung und das Java-SDK.
Der [eigenständige Validator](https://github.com/edigonzales/interlis-validator) prüft XTF-Lieferungen beider Versionen gegen ihre Modelle,
einschliesslich datensatzweiter Regeln und Geometrietopologie.

Für die Schnellstarts führe die Befehle im Repository mit einem Java-25-JDK
aus. Unter Windows verwende `gradlew.bat` und die `.bat`-Launcher.
Die plattformspezifischen Anwendungs-ZIPs enthalten eine eigene Java-Laufzeit.

## Ein Modell prüfen

```sh
./gradlew :interlis-compiler-cli:installDist
interlis-compiler-cli/build/install/interlis-compiler/bin/interlis-compiler check --offline testdata/models/base24.ili
```

Das Modell `Base` kompiliert ohne Meldungen mit Exitcode 0.

## Dokumentation

- [Dokumentationsübersicht](docs/README.md) und [Language Server](https://github.com/edigonzales/interlis-language-server)
- [Compiler](docs/usage/compiler.md) und [Validator](https://github.com/edigonzales/interlis-validator/blob/main/docs/usage/validator.md)
- [Java SDK](docs/usage/sdk.md) und [Browsercompiler](https://github.com/edigonzales/interlis-web)
- [Build](docs/development/build.md) und [Tests](docs/development/testing.md)
