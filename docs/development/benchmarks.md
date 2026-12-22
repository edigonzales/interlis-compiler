# Compiler- und Validator-Messungen

## Compiler-Modellauflösung

Baue die zu vergleichenden Installationen mit
`./gradlew :interlis-compiler-cli:installDist` und demselben Java-25-JDK.
Der Python-3-Treiber misst installierte Launcher. `--current` ergänzt den
Kandidaten. Für eine kurze Offline-Gegenprobe ohne ili2c genügen die
Produktlauncher und eine synthetische Fallauswahl.

```sh
python3 tools/verification/model-resolution-benchmark.py \
  --java "$JAVA_HOME/bin/java" --no-reference \
  --baseline /abs/baseline/bin/interlis-compiler --current /abs/candidate/bin/interlis-compiler \
  --edition 2.4 --cases B1 --warmups 0 --runs 1 --out build/model-resolution-check
```

B1 prüft ein eigenständiges Modell, B2 lokale Imports, B3 einen warmen
HTTP-Cache, B6 viele Nachbardateien, B6typed zusätzlich benannte
Attributtypen und B7 kalte HTTP-Caches. Die HTTP-Fälle verwenden Loopback.
Die Compiler-Launcher verwenden `cli-standard/v2`. Die Textfälle mit dem
Suffix `v` messen die Standardausgabe mit Laufmeldungen, die übrigen
Textfälle verwenden `--quiet`.
Für Vergleiche mit ili2c übergib `--reference /abs/ili2c.jar` statt
`--no-reference`. Die 2.3-Fälle B4/B5 brauchen zusätzlich `--arp` mit
`SO_ARP_SEin_Konfiguration_20250115.ili` aus dem [gepinnten Modellrepository](https://github.com/sogis/sogis-interlis-repository/tree/efcb4dca75d9e7fd90a09939a76b1a817db67560/models/ARP),
`--arp-modern` mit dem Compiler-Cache und `--arp-reference` mit dem
ili2c-Cache. Das Skript vergleicht die Eingabebytes in beiden Cacheformaten
und leitet ARP-Netzwerkversuche während der Messung nicht weiter.
B4 und B5 erwarten gemäss [Entscheidung 09](../contracts/norm-decisions.md#decision-09)
eine erfolgreiche Kompilation ohne Diagnosen. Beide Installationen müssen
diese Auslegung unterstützen.

Standard sind drei Warmups und zehn Messprozesse pro Fall und Launcher in
rotierender Reihenfolge. Warme HTTP-, Pin-, Offline- und Replay-Fälle
brauchen mindestens einen Warmup. Die Messung erfasst Wallzeit, CPU und
Peak-RSS des Kindprozesses sowie Exit, Ausgaben und HTTP-Requests. Im
Ausgabeverzeichnis stehen `runs.jsonl` und die zusammengefassten Statistiken.

## Validator-Paarvergleich

Baue zwei getrennte, saubere Worktrees mit demselben Java-25-JDK und je
`./gradlew :interlis-validator-cli:installDist`. Verwende eine neue absolute
Pfadangabe als `VALIDATOR_BENCHMARK_ROOT`. Beim Standardaufbau lädt
`tools/prepare-validator-benchmark.sh` in `inputs/` öffentliche XTF- und
Modelldaten. Danach schreibt `tools/benchmark-validator.sh prepare` die
für Offline-Messungen fixierten Eingaben nach `continue-inputs/` und
erzeugt das danebenliegende SHA-256-Manifest `continue-inputs.sha256`.
Dazu gehören Skalare, UNIQUE-Fälle und `reference-integrity-2.4`
mit den beiden Sektorlieferungen.

Für die synthetischen AREA-Fälle verwende Node aus `gradle.properties`
und erzeuge Eingaben samt Manifest in der Messwurzel.

```sh
export VALIDATOR_BENCHMARK_ROOT=/abs/new-measurements
mkdir -p "$VALIDATOR_BENCHMARK_ROOT"
node tools/verification/prepare-validator-area.cjs "$VALIDATOR_BENCHMARK_ROOT/area-inputs"
(
  cd "$VALIDATOR_BENCHMARK_ROOT/area-inputs"
  find . -type f | LC_ALL=C sort | while IFS= read -r file; do shasum -a 256 "$file"; done
) > "$VALIDATOR_BENCHMARK_ROOT/area-inputs.sha256"

tools/benchmark-validator.sh targeted /abs/baseline /abs/candidate geometry-check 4 \
  area-24/memory scalar-24/memory unique-four-23/memory
```

`tools/benchmark-validator.sh --help` listet alle Zellen und verfügbaren
Speicher. Für gefrorene Eingaben setze `VALIDATOR_BENCHMARK_INPUTS`
und `VALIDATOR_BENCHMARK_AREA_INPUTS` auf die jeweiligen Wurzeln mit ihrem
danebenliegenden `.sha256`-Manifest. Der vollständige FFF-Fall
`fff-ag-complete` benötigt die Volllieferung in der AREA-Eingabewurzel.
Seit [XTF 47](../contracts/norm-decisions.md#xtf-decision-47) wird für
alle 19 123 Objekte `passed` ohne offene Prüfung erwartet.
`VALIDATOR_BENCHMARK_REFERENCE_INPUTS` kann auf den konkreten Ordner mit
`sector-east.xtf`, `sector-west.xtf` und `models/` in einer bereits
manifestierten Eingabewurzel zeigen. Die Ausgabe geht separat in die neue
Messwurzel.

`targeted` verwendet ein ungewertetes Paar für vier Messpaare und zwei
ungewertete Paare für 20 Messpaare. B→C und C→B wechseln sich ab. Jeder
Lauf startet eine neue JVM und einen neuen Store. Die vollständige
Offlineprüfung verwendet `-Xms256m -Xmx2g -XX:+UseG1GC` und 300 Sekunden
Prozesslimit. Exit, Abschluss, Objektzahl, Verletzungen, Diagnosen,
offene Prüfungen und Store-Cleanup werden kontrolliert.

Laufdaten, Sollwertprüfungen und vollständige CLI-Berichte liegen im
gewählten Ausgabeordner. `results.md` fasst Wallzeit und Peak-RSS mit Median,
Spannweite und geometrischem C/B-Quotienten `R` zusammen. `U` bezeichnet die
obere Grenze des gepaarten zweiseitigen 95-%-t-Intervalls auf den
Logquotienten. Die Messung setzt vergleichbare Hardware, JDK,
Betriebssystem und Temp-Dateisystem voraus.

Bei einer Performance-Regression dienen vier Paare der Orientierung.
Für eine belastbare Freigabe prüfe 20 Paare, einen betroffenen Fall und
zwei unbetroffene Kontrollen. Für Zeitkontrollen gilt `U ≤ 1,02`.
Für den betroffenen Fall ohne Verbesserungsziel gilt zusätzlich `R ≤ 1`.
Bei einer geplanten Verbesserung gilt das vorab vereinbarte Ziel und
`U ≤ 1`. Für RSS-Kontrollen gelten `R ≤ 1,02` und `U ≤ 1,05`.
Für vorab definierte primäre RSS-Ziele gilt `R ≤ 1`. Geteilte CI-Runner
verwenden keine absoluten Zeit- oder RSS-Gates.

### Einzelproben

Die Sonden laufen gegen die JARs einer vorhandenen Validator-Installation.
Die folgenden Aufrufe verwenden Java 25. `ValidatorAreaProbe` prüft kleine
Hüllen und die gezählten Geometrieoperationen. Die Speicherprobe gibt
Speicher- und Allokationswerte je Verarbeitungsschritt sowie den geprüften
Bericht aus. Für das Beispiel liefert `Shares` zwei Objekte ohne Verstoss.

```sh
libs=interlis-validator-cli/build/install/interlis-validator/lib
classes=build/validator-storage-probe
fixture=interlis-validator-cli/src/test/resources/geometry/area-elevation-24
java -cp "$libs/*" tools/verification/ValidatorAreaProbe.java comb-contact 8 1 2
javac -cp "$libs/*" -d "$classes" tools/verification/ValidatorLocalAllocationProbe.java \
  tools/verification/ValidatorStoreProbe.java tools/verification/validator-benchmark/PhaseMemoryProbe.java
java -cp "$classes:$libs/*" guru.interlis.validation.ValidatorLocalAllocationProbe sparse 8
java -cp "$classes:$libs/*" guru.interlis.validation.PhaseMemoryProbe phase 2 0 \
  build/validator-storage-temp --offline --storage mvstore "$fixture/matching-elevations.xtf"
```

`ValidatorViewProbe` vergleicht auf derselben Datengrundlage den Lauf ohne
View mit einer Projektionssicht und derselben Sicht mit Java-Funktion.
Er verwendet die [Beispielbibliothek](../../examples/sdk/validation/functions/README.md)
direkt über die Registry. Im Speicher wird das Textfeld für die Messung auf
512 Zeichen erweitert und mit 256 Zeichen belegt. Die direkte Vergleichsregel
prüft die Höhe mit `height <> 0.00`.

```sh
libs=interlis-validator-cli/build/install/interlis-validator/lib
classes=build/validator-view-probe
javac -cp "$libs/*" -d "$classes" examples/sdk/validation/functions/HeightFunctions.java \
  tools/verification/ValidatorViewProbe.java
java -cp "$classes:$libs/*" ValidatorViewProbe
```

Die Sonde prüft je 10 000 Punkte und die Anzahl tatsächlich geprüfter
Bedingungen. Sie rotiert die Reihenfolge der Varianten, wärmt jede dreimal
auf und gibt den Median von sieben Messungen aus. Gemessen wird vom Aufbau
des In-Memory-Speichers, Readers und der Sitzung bis einschliesslich `finish`.
Kompilation, Planung und Erzeugung des XTF liegen ausserhalb des Zeitfensters.
`allocated` bezeichnet die kumulierten Allokationen im aufrufenden Thread,
`stored` die logische Grösse der gespeicherten Daten. Beide Werte unterscheiden
sich vom maximalen Heapverbrauch. `scans` zählt Durchläufe über Objektköpfe
und `payload loads` die Zugriffe auf gespeicherte Nutzlasten.

Die Messungen mit Einzelobjekten, Perimetern und Bodenbedeckung stehen bei
[dmav-validation](https://github.com/edigonzales/dmav-validation/tree/main/benchmarks).

Für gepaarte lokale Geometrieoperationen auf identischen Ringen verwende
`python3 tools/verification/validator-benchmark/straight_neighbour_pairs.py OUTPUT BASELINE_TREE CANDIDATE_TREE`.
Der Treiber benötigt Python 3, Java 25 aus `JAVA_HOME` und installierte
Validatoren. Er schreibt `runs.tsv` und `summary.tsv` und prüft die
gleiche Besuchszahl pro Ring. `--from-runs OUTPUT` wertet die Rohdaten
erneut aus.

Ein einzelner archivierter CLI-Aufruf lässt sich mit seinem ursprünglichen
`command.txt` und `report.json` wiederholen. Die Pfade zur ursprünglichen
und heutigen Eingabewurzel werden explizit übergeben. Der Vergleich prüft
Exitcode, Abschluss und den vollständigen Bericht ohne Versionsfeld.

```sh
python3 tools/verification/validator-benchmark/replay.py \
  interlis-validator-cli/build/install/interlis-validator/bin/interlis-validator \
  /abs/archived/command.txt /abs/archived/report.json build/validator-replay \
  --original-input-root /abs/original-inputs --input-root /abs/local-inputs
```

Für isolierte Linux-ARM64-Messungen kann `VALIDATOR_BENCHMARK_PROCESS`
auf das absolute `tools/verification/validator-benchmark/run-process.sh`
zeigen. Verwende ein lokal vorhandenes Image aus dem gleichnamigen
Dockerfile und setze `VALIDATOR_BENCHMARK_IMAGE` auf dessen Tag oder ID.
Der Imagebau lädt Abhängigkeiten, die Messcontainer laufen offline.
`VALIDATOR_BENCHMARK_WORKTREES` enthält die absoluten Pfade zu beiden
Worktrees und externen Eingabeverzeichnissen, getrennt durch Doppelpunkte.
Die Messung schreibt pro Prozess zusätzlich Cgroup-Zähler und optional
(`VALIDATOR_BENCHMARK_OBSERVE_STORE=1`) temporäre Speichergrössen.

## INTERLIS Object Explorer

Für eine lokale Vergleichsmessung auf Java 25 mit DuckDB JDBC 2.0.1.0
diente [RelationsDemo](../../testdata/reference/iox/ili24/RelationsDemo.ili)
als Ausgangspunkt. Die Daten waren synthetisch. Jedes Item enthielt einen
Verweis über `details.owner` zum selben Parent im selben Basket.
Die folgende Messung betrifft allein den SELECT-Teil von
`StoreProjection.RESOLVE_REFERENCES` einschliesslich Lesen der Ergebnisse.
Die Prüfung kontrollierte Anzahl und Zielposition jedes Treffers.
EXPLAIN zeigte Hash-Joins und keinen Blockwise Nested Loop Join.

| Referenzen | Objekte | Laufzeit über vier Aufrufe |
|---:|---:|---:|
| 1’000 | 1’001 | 1,6–2,8 ms |
| 4’000 | 4’001 | 3,2–4,1 ms |
| 8’000 | 8’001 | 3,9–4,9 ms |
| 16’000 | 16’001 | 6,2–6,5 ms |

Eine zweite Reihe variierte die Zahl der Items, die Anzahl der
EXTENDS-Schritte ab Item, den Anteil der Verweise und die Anzahl der
Koordinaten eines MULTICOORD pro Item. Alle Objekte trugen denselben
kurzen Titel. Die Punkte wiederholten dieselbe XY-Koordinate. Die Zeiten
stammen aus je einem Lauf nach einem kleinen Aufwärmlauf. Der Import
umfasst Erstellen der Datei, XTF-Lesen, Projektionen, Commit und Schliessen.
Die Abfrage nach dem schreibgeschützten Öffnen war
`SELECT COUNT(*) FROM Item i WHERE i.details.owner.title = 'Parent'`.
Der Rückgabewert musste der Zahl der Verweise entsprechen.

| Items | Tiefe | Verweise | Punkte je Item | Import | Abfrage |
|---:|---:|---:|---:|---:|---:|
| 1’000 | 0 | 100 | 0 | 73,4 ms | 2,5 ms |
| 1’000 | 0 | 1’000 | 0 | 63,1 ms | 2,1 ms |
| 1’000 | 3 | 1’000 | 0 | 58,7 ms | 2,1 ms |
| 1’000 | 3 | 1’000 | 4 | 74,5 ms | 2,4 ms |
| 1’000 | 3 | 1’000 | 64 | 114,0 ms | 2,5 ms |
| 8’000 | 3 | 8’000 | 4 | 188,9 ms | 2,7 ms |

Diese Stichprobe beschreibt einen lokalen Entwicklungsstand. Wiederholte
Werte komprimieren besonders gut. Für belastbare Betriebsaussagen fehlen
produktive DMAV-Lieferungen, Messungen des Spitzenverbrauchs und mehrere
Wiederholungen mit unterschiedlichen Datenverteilungen.
