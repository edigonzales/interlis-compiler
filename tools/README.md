# Werkzeuge

## Build und Publikation

Gradle baut die Distributionen und Paketprüfungen. Die
[Buildanleitung](../docs/development/build.md) nennt Aufgaben und Ausgaben.
`release/verify-snapshot.cjs` und `release/browser-manifest.cjs` sind
interne Helfer des Snapshot-Workflows und Browserbuilds.

## Prozessprüfungen

Die [direkten Prozessaufrufe](verification/README.md) prüfen installierte
Launcher, Repositorycache und HTTP. Lokal liefern sie Prozesslogs unter
`build/verification`.

## Compiler-Messungen

`python3 tools/verification/model-resolution-benchmark.py --help` zeigt die Optionen
für installierte Compiler, Modellvarianten und die ili2c-Referenz.
Rohdaten und Zusammenfassung gehen in das gewählte Ausgabeverzeichnis.
Die [Messanleitung](../docs/development/benchmarks.md#compiler-modellauflösung)
zeigt einen vollständigen Aufruf.

[Validator-Messungen und Werkzeuge](https://github.com/edigonzales/interlis-validator/blob/main/docs/development/benchmarks.md) liegen beim Validator.
