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

## Validator

[Vergleiche, Geometrie- und Speicherproben](https://github.com/edigonzales/interlis-validator/blob/main/docs/development/benchmarks.md) liegen im Validator-Repository.

## INTERLIS Object Explorer

Die [Messungen zum Explorer](https://github.com/edigonzales/interlis-explorer/blob/main/docs/development/benchmarks.md)
liegen im Repository des Explorers.
