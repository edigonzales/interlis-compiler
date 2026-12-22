# Validator-SDK-Beispiel

Dieses Beispiel liegt im Repository. Es kompiliert je ein kleines Modell in
INTERLIS 2.3 und 2.4, plant Transfer und Validierung und prüft passende XTF-Daten.
Jede Lieferung enthält einen zu langen Textwert. Der Bericht nennt den
Diagnosecode für den Wert.

Verwende ein Java-25-JDK und führe die Befehle im Repository aus.
Die Validator-Installation liefert die gebauten Bibliotheken für Compiler,
XTF, Transfer und Validierung mitsamt ihren Abhängigkeiten.

```sh
./gradlew :interlis-validator-cli:installDist
libs=interlis-validator-cli/build/install/interlis-validator/lib
classes=build/sdk-validation-example
javac --release 25 --module-path "$libs" -d "$classes" \
  examples/sdk/validation/module-info.java examples/sdk/validation/ValidationExample.java
java --module-path "$libs:$classes" \
  --module interlis.validation.example/example.validation.ValidationExample
```

Unter Windows trennt ein Semikolon die Einträge des Modulpfads. Das Beispiel
gibt diese Befunde aus.

```text
XTF 2.3: TEXT_TOO_LONG
XTF 2.4: TEXT_TOO_LONG
```

Das [Beispiel zu Validierungsmodellen und Java-Funktionen](functions/README.md)
zeigt zusätzliche Views, eine eigene Funktionsbibliothek und ihren Einsatz als lokales Plugin.
