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

## Validator-Messungen

`tools/prepare-validator-benchmark.sh` lädt öffentliche Modelle und Transfers
in `VALIDATOR_BENCHMARK_ROOT/inputs`. `tools/benchmark-validator.sh --help`
zeigt die lokale Eingabeaufbereitung und die gezielte Messung installierter
Validatoren. Der Paarvergleich prüft Exitcodes und JSON-Berichte und schreibt
Wallzeit- und RSS-Daten in ein neues Ausgabeverzeichnis.

Die [Messanleitung](../docs/development/benchmarks.md#validator-paarvergleich)
beschreibt auch die Geometrie- und Speichersonden sowie den Vergleich eines
archivierten CLI-Berichts. Die Reporter und Eingabehelfer unter
`verification/` werden von den Messwerkzeugen verwendet.
