# Ein Zusatzmodell mit und ohne Java-Funktion

Die drei Punkte in [points.xtf](points.xtf) gehören zum Modell [Points](Points.ili).
Bei Punkt `b` ist die Höhe null. Bei `c` fehlt sie. Die folgenden Befehle
verwenden ein JDK 25 und starten im Repositoryverzeichnis.

## Nur INTERLIS

```sh
./gradlew :interlis-validator-cli:installDist
app=interlis-validator-cli/build/install/interlis-validator
dir=examples/sdk/validation/functions
"$app/bin/interlis-validator" --offline --validation-model HeightChecks "$dir/points.xtf"
```

[HeightChecks](HeightChecks.ili) wählt Punkte mit definierter Höhe aus.
Die View übernimmt die Basisattribute mit `ALL OF`, berechnet `doubled`
und prüft `NonZero` und `UNIQUE PointNumber`. Punkt `b` verletzt `NonZero`
und der Lauf endet mit Code 1. Die gleiche Nummer bei `a` und `c` ist zulässig,
da `c` ausserhalb der Selektion liegt.

## Mit eigener Java-Funktion

[HeightFunctions_V1](HeightFunctions_V1.ili) deklariert die Signatur.
[HeightFunctions.java](HeightFunctions.java) registriert die Implementierung
unter dem qualifizierten Namen. Der [Moduldeskriptor](module-info.java)
veröffentlicht den Provider für `ServiceLoader`.

```sh
mkdir -p build/height-plugin/classes
javac --release 25 --module-path "$app/lib" -d build/height-plugin/classes \
  "$dir/module-info.java" "$dir/HeightFunctions.java"
jar --create --file build/height-plugin/heights.jar -C build/height-plugin/classes .
"$app/bin/interlis-validator" --offline --json --validation-model JavaHeightChecks \
  --plugin build/height-plugin/heights.jar "$dir/points.xtf"
```

[JavaHeightChecks](JavaHeightChecks.ili) prüft alle drei Punkte. Die Funktion gibt
für `c` den undefinierten Wert zurück. Nur `b` verletzt `ValidHeight` (Exitcode 1).
Ohne `--plugin` bleibt die Regel offen (Exitcode 5). Ohne beide Zusatzmodelle
erfüllt die Datei alle Prüfungen des Fachmodells (Exitcode 0).

Ein [SDK-Host](../../../../docs/usage/sdk.md#validierungsmodelle-und-funktionen)
kann denselben Provider direkt mit `new HeightFunctions().register(registry)`
verwenden, wenn er Zugriff auf die Klasse hat.
