# interlis-java

Der Compiler prüft INTERLIS-Modelle (.ili) der Versionen 2.3 und 2.4.
Der Validator prüft XTF-Lieferungen beider Versionen gegen ihre Modelle,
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

## Eine XTF-Lieferung prüfen

```sh
./gradlew :interlis-validator-cli:installDist
interlis-validator-cli/build/install/interlis-validator/bin/interlis-validator --offline --json \
  interlis-validator-cli/src/test/resources/geometry/area-elevation-24/matching-elevations.xtf
```

Der Validator findet das Modell `Shares` neben der XTF-Datei. Der Lauf endet
mit Exitcode 0, `"status":"passed"` und null Verletzungen.

## Dokumentation

- [Dokumentationsübersicht](docs/README.md) und [Language Server](https://github.com/edigonzales/interlis-language-server)
- [Compiler](docs/usage/compiler.md) und [Validator](docs/usage/validator.md)
- [Java SDK](docs/usage/sdk.md)
- [Build](docs/development/build.md) und [Tests](docs/development/testing.md)
