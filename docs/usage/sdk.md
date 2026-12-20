# Java SDK

Verwende für eingebettete JVM-Anwendungen ein Java-25-JDK. Die CI veröffentlicht
die Compiler-Bibliothek sowie die Compiler- und LSP-Distributions-ZIPs.
Das SDK-ZIP und die Bibliotheken für die Validator-Einbettung kannst du lokal
mit Gradle bauen.

Für lokale Abfragen gibt es eine eigene [Anleitung zum Object Explorer](explorer-sdk.md).

## Compiler

Für eine Gradle-Anwendung füge die Compiler-Abhängigkeit und das Snapshot-Repository
hinzu. Das Modellmodul wird transitiv aufgelöst. Die ANTLR-Laufzeit kommt von
Maven Central.

```groovy
repositories {
    maven {
        url = uri('https://jars.sogeo.services/snapshots/')
        content { includeGroup('guru.interlis') }
    }
    mavenCentral()
}

dependencies {
    implementation 'guru.interlis:interlis-compiler:0.2.0-SNAPSHOT'
}
```

Auf dem Modulpfad deklariert ein Java-Modul `requires guru.interlis.compiler;`.

`./gradlew sdkZip` erzeugt `build/distributions/sdk/sdk.zip` mit CLI,
Compilerbibliotheken, Versionsmanifest und zwei [ausführbaren Beispielen](../../examples/sdk/README.md).

`CompileModel` erzeugt eine `SourceText` mit Quell-ID und Revision,
erstellt eine `CompilationRequest` mit expliziter Modellwurzel und ruft
`CompilerEngines.create().compile(...)` auf. Bei `CompilationOutcome.Succeeded`
steht das unveränderliche `CompiledSchema` für Modellabfragen zur Verfügung.
Andere Outcomes unterscheiden fachliche Ablehnung, Abbruch und technische
Fehler. Diagnosen und Abfragen beziehen sich auf die jeweilige Revision.
Siehe [Compiler- und Modellvertrag](../contracts/compiler-and-model.md).

[`RepositoryNetworkExample`](../../examples/sdk/RepositoryNetworkExample.java) zeigt,
wie du einen Repository-Zugriff mit `HostRepositories.createObserved(...)`
erzeugst und seine HTTP-Clients nach dem letzten Gebrauch mit
`try-with-resources` freigibst.

Seit Java-API `0.23` ist `HostRepositories.Access` eine Klasse mit privatem
Konstruktor. Der öffentliche Record-Konstruktor entfällt. Wenn du bisher
eigene Loader und Speicher an `new HostRepositories.Access(...)` übergeben
hast, erzeuge den Dienst direkt mit
`new RepositoryClosureService(loader, store, observer)`.

Eine Anwendung, die Quellen selbst bereitstellt, kann direkt ein `SourceSet`
übergeben. Wiederholte Analysen im Editor verwenden einen [Workspace](../contracts/workspace-and-lsp.md).
Diagramme und Dokumentation stammen aus [Projektionen](../contracts/projection.md).
Die Javadoc der jeweiligen Module beschreibt Signaturen und Packageexports.

## Validator

Das [Validatorbeispiel](../../examples/sdk/validation/README.md) läuft mit
den gebauten Bibliotheken aus der Validator-Installation. Sein Ablauf gilt
für INTERLIS 2.3 und 2.4.

1. Kompiliere die Modelle und erzeuge mit `TransferPlanner.plan(schema)` den
   Transferplan. Prüfe das Planungsergebnis, bevor du einen Reader öffnest.
2. Binde mit `ValidationPlanner.plan(transferPlan, ValidationProfile.DATASET)`
   die Validierungsregeln. Reader und Validator verwenden dieselbe
   unveränderliche Schemainstanz.
3. Öffne einen `Xtf23Reader` oder `Xtf24Reader`. Lies mit `DatasetValidator`
   die Primär- und gegebenenfalls die Referenzeingaben. Rufe nach bestätigtem
   Quellenende `finish` auf. Der Bericht liefert Befunde, Prüfumfang und
   offene Regeln.

`LocalValidator` prüft lokale Regeln. Mit `RuntimeBindings.withGeometry(engine)`
kann der Host die JTS-Geometrieengine binden. Der Datensatzlauf verwendet einen
expliziten Speicher, etwa `InMemoryValidationStorage` oder das optionale
`MvStoreValidationStorage`. Beispiele und Verhaltensgrenzen stehen im
[Transfer- und Validierungsvertrag](../contracts/transfer-and-validation.md).

Mit `ValidationOptions.defaults().withStrictCharset(true)` aktivierst du
die [Prüfung des Zeichenvorrats](validator.md#zeichenvorrat-prüfen).
Übergib die Optionen direkt an `LocalValidator` oder als ersten Parameter
von `new DatasetOptions(options, DatasetScope.SUPPLIED_DATASET)`.
`report.detectedDiagnostics()` zählt auch die Hinweise für INTERLIS 2.4.
`report.detectedViolations()` zählt ausschliesslich Fehler.

Für alle Befunde kannst du der Sitzung einen `ValidationDiagnosticSink`
übergeben. Dieser Aufruf schreibt jeden Befund sofort und behält höchstens
200 Beispiele im Bericht.

```java
ValidationDiagnosticSink sink = diagnostic ->
        System.err.println(diagnostic.code() + " " + diagnostic.message());
try (var storage = new InMemoryValidationStorage();
     var run = DatasetValidator.session(plan, DatasetOptions.defaults(), storage, sink)) {
    run.readInput(input, reader, cancellation);
    var report = run.finish(cancellation);
    System.err.println(report.detectedViolations());
}
```

Auch `LocalValidator.session(plan, options, sink)` unterstützt den Empfänger.
Er wird synchron aufgerufen. Werte das Ergebnis erst nach erfolgreichem
`finish` als abgeschlossenen Lauf. Die [CLI](validator.md#vollständige-logdateien)
stellt fertige Text- und XTF-Logs bereit.

## Getrennte Versionen

| Vertrag | Wert | Bedeutung |
|---|---|---|
| Werkzeug und Artefakte | `0.2.0-SNAPSHOT` | Entwicklungsstand der ausgelieferten Module |
| Öffentliche Java-API | `0.23` | Öffentliche Packages und Typen von `guru.interlis` |
| Diagnosekatalog | `interlis-diagnostics/v4` | Stabile Diagnosecodes und typisierte Argumente |
| Bridge | `interlis.compiler/3.1` | Nachrichtenhülle, Ergebnisse und Abfragen |
| Browser-Buildmanifest | `4.0` | Produktversionen, Commit und Ressourcen des Browserpakets |
| Quellformatierung | `2.0` | Formatierungsoptionen und Ergebnisvertrag |
| Diagramm und Diagrammoptionen | `1.0` | Diagrammstruktur, Identitäten und Optionsschema |
| Sprachprofile | INTERLIS 2.3 und 2.4 | [Geltende Sprachauslegung](../contracts/norm-decisions.md) |
