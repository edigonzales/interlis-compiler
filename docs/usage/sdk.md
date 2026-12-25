# Java SDK

Verwende für eingebettete JVM-Anwendungen ein Java-25-JDK. Die CI veröffentlicht
die Compiler- und Validator-Bibliotheken sowie die Distributions-ZIPs
für Compiler und Validator. Der [Language Server](https://github.com/edigonzales/interlis-language-server) bezieht Workspace, Compiler und Projektion als Maven-Snapshots. Das SDK-ZIP kannst du lokal mit Gradle bauen.

Für lokale Abfragen gibt es eine eigene [Anleitung zum Object Explorer](https://github.com/edigonzales/interlis-explorer/blob/main/docs/usage/explorer-sdk.md).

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

Für eigene Plugins genügt `compileOnlyApi 'guru.interlis:interlis-validation:0.2.0-SNAPSHOT'`
im Gradle-Projekt mit `java-library`. Der Validator stellt die API zur Laufzeit
bereit. Ein eigener Host bindet die benötigten Bibliotheken mit dem
[oben konfigurierten Repository](#compiler) ein.

```groovy
dependencies {
    implementation 'guru.interlis:interlis-validation:0.2.0-SNAPSHOT'
    implementation 'guru.interlis:interlis-validation-host:0.2.0-SNAPSHOT'
    implementation 'guru.interlis:interlis-validation-functions:0.2.0-SNAPSHOT'
    implementation 'guru.interlis:interlis-validation-jts:0.2.0-SNAPSHOT'
    implementation 'guru.interlis:interlis-xtf:0.2.0-SNAPSHOT'
    implementation 'guru.interlis:interlis-csv:0.2.0-SNAPSHOT'
}
```

Für die CLI mit eigener Java-25-Laufzeit steht
`guru.interlis:interlis-validator-bindist:0.2.0-SNAPSHOT@zip` bereit.
Bei lokaler Entwicklung ersetzt `./gradlew --include-build ../interlis-java build`
im Verbraucher die Module und das ZIP durch ihre lokalen Gradle-Projekte.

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

## Konfiguration und Referenzdaten

Das Modul `guru.interlis.validation.host` stellt die
[INI-Auflösung](validator.md#ini-konfiguration) als Teil des JVM-SDK 0.23 bereit.
Für eine Anwendung mit Mapping kann die Vorbereitung so aussehen.

```java
var index = new DatasetIndex(List.of(dataDirectory), cancellation);
var config = new ConfigurationResolver(cwd, index).resolve(
        Optional.of("project.ini"), Map.of("scope", List.of("449")), cancellation);
var checks = config.validationModels(primaryModelNames);
var direct = config.paths("refdata");
var mappings = new ReferenceDataMapping.Reader(cancellation)
        .read(config.paths("refmapping"), cancellation);
```

`DatasetIndex` teilt die vorbereiteten Transferpläne für beide
`DatasetIdx16`-Versionen automatisch. Ein neuer Index liest den aktuellen
Dateistand. Einen bestehenden Index kannst du für mehrere Auflösungen
desselben Stands wiederverwenden. Bei leerer Verzeichnisliste erfolgt
keine Katalogkompilation.

Kompiliere die Modellwurzeln einschliesslich `checks` und
`config.values("refModels")`. Für die Transferprojektion liefert
`TransferModels.withReferences(schema, dataModelNames)` die übertragbaren
Wurzeln. Übergib dem ValidationPlanner nur die eigentlichen Primärmodelle
als Prüfsubjekte. `ModelParameters.bind(schema, bindings, explicit,
config.scope(), Optional.empty())` ergänzt die Laufzeitwerte.
`new ConstraintMessages(schema, plan, config).apply(diagnostic)` liefert den
Anzeigetext für die jeweilige Deklaration.

Lege `PrimaryTopics observed = new PrimaryTopics(plan)` einmal pro Sitzung an.
Im vorhandenen Event-Beobachter jedes Readers rufst du für
`TransferEvent.StartBasket basket` die Methode `observed.observe(role, basket)`
auf. Nach allen Primärdateien ergibt sich die Auswahl mit

```java
var selection = ReferenceDataResolver.select(mappings, index, config.scope(),
        observed.names(), cancellation);
```

Wenn `mappings.sources()` belegt ist und `selection.matched()` falsch ist,
schliesse die Sitzung ohne Veröffentlichung und ohne `finish`. Andernfalls
lies die direkten Referenzen und `selection.files()` nach Abgleich der
realen Pfade jeweils einmal als Referenz. Ein Diagnosesink muss bis zur
Auswahl privat bleiben. Die CLI verwendet temporäre Dateien für vollständige
Logs. Den Mapping-Reader kannst du für weitere Konfigurationen wiederverwenden.

## Validierungsmodelle und Funktionen

Kompiliere Fach-, Referenz- und Validierungsmodelle gemeinsam. Im folgenden
Ausschnitt sind `points` und `checks` die `SymbolRef`s von `Points` und
`JavaHeightChecks` aus demselben `CompiledSchema`. `provider` ist ein
`ValidationFunctionProvider` wie im [Höhenbeispiel](../../examples/sdk/validation/functions/README.md).

```java
var projection = TransferPlanner.plan(schema, TransferPlanner.Names.ORIGINAL, List.of(points));
if (!(projection instanceof TransferPlanningResult.Ready ready)) {
    throw new IllegalArgumentException(projection.toString());
}
var registry = new FunctionRegistry(schema);
provider.register(registry);
var result = ValidationPlanner.plan(ready.plan(), ValidationProfile.DATASET,
        registry.bindings(), List.of(points), List.of(checks));
```

Ergänze bei Bedarf die Referenzmodelle in der Liste für `TransferPlanner`.
Die erste Modellliste am `ValidationPlanner` wählt die primären Prüfobjekte.
Die zweite aktiviert die zusätzlichen Views. Prüfe `result` vor dem
Start der Sitzung auf `ValidationPlanningResult.Ready`. Ohne Java-Funktionen
genügt `RuntimeBindings.empty()`.

Für eine einzelne Funktion kann der Host direkt `registry.register(...)`
verwenden. Eine mitgelieferte Bibliothek kann mehrere Implementierungen in
`register` anmelden. Die [CLI](validator.md#validierungsmodelle-und-plugins)
entdeckt denselben Provider über den Moduldeskriptor. Die
[Funktionsverträge](../contracts/transfer-and-validation.md#java-funktionen)
beschreiben Vorbereitung, Datensatzzugriff und Fehler.

### Mitgelieferte Funktionsbibliothek

Ein SDK-Host kann die Provider mit `requires guru.interlis.validation.functions;`
und die Geometrieengine mit `requires guru.interlis.validation.jts;` einbinden.
Beide Bibliotheken liegen in der Validator-Installation.

```java
var registry = new FunctionRegistry(schema);
new ObjectPoolFunctions().register(registry);
new TextFunctions().register(registry);
new MathFunctions().register(registry);
new ElementsFunctions().register(registry);
var bindings = registry.bindings().withGeometry(JtsGeometryEngine.standard());
```

Die mitgelieferten Provider liegen im Paket `guru.interlis.validation.functions`.
Für die [DMAV-Topologie](https://github.com/edigonzales/dmav-validation)
ergänzt der Host das externe Modul `guru.interlis.dmav.topology` und registriert
`guru.interlis.dmav.topology.DmavTopologyFunctions` vor `registry.bindings()`.
Referenzdaten benötigen eigene Transferwurzeln und `InputRole.REFERENCE`.

Ein Provider kann in `prepare` einen bereits zerlegten Attributpfad binden.
Der optionale Präfix `THIS->` wird vorab entfernt.

```java
var path = FunctionPath.bind(schema, List.of("items", "amount"));
```

Mit `requiresDataset()` und `requiresRelations()` besucht die vorbereitete
Funktion über `context.forEachValue(path, visitor)` die Zielwerte der
aktuellen Zeile. `context.forEachValue(object, path, visitor)` beginnt
bei einem Objekt aus `context.population(type)`. Die Reihenfolge einer
geordneten Rolle bleibt erhalten. Für eine Summe ist der Pfad wiederverwendbar,
der Wert hängt von der aktuellen Zeile ab. Deshalb bleibt
`deterministic()` in diesem Fall auf `false`.

Für einen Pfad wie `role->names->text` bindet der Provider drei Segmente.
Der Validator liest die Struktursammlung am Rollenziel und besucht die
Blattwerte in Lieferreihenfolge. Mehrere Funktionen mit `requiresDataset()`
können über `context.sessionValue(sourceKey, Index.class, source::openIndex)`
denselben Index nutzen. Ein unveränderlicher Schlüssel enthält Anbieter und
Konfiguration. Jede Sitzung übernimmt ihren eigenen Index und schliesst ihn
bei Implementierung von `AutoCloseable` auch im Abbruchfall. Der Index darf
den kurzlebigen Aufrufkontext nicht festhalten.

Ein `ValidationFunction.WithObjectSets`-Provider kann mit
`acceptsPopulation(index)` den direkten Besuch einer `ClassPopulation`
aktivieren. Mit `args.coveringObjects(index, field, point, context)`
erhält er die passenden Objekte in Lieferreihenfolge aus einer solchen
Population oder einem BAG. `context.uniqueReference(hits)` liefert einer
Funktion mit deklariertem Referenzrückgabewert das eindeutige Ziel.
Die Java-Implementierung braucht dafür keinen Zugriff auf interne
Objektspeicher. Bei Filtern mit einem Bezug zur aktuellen Zeile muss die
vorbereitete Funktion `dependsOnCurrentRow()` melden, auch wenn die
Filterzeichenkette ein Literal ist.

Die CLI-Option `--parameter Model.Name=VALUE` belegt einen Modellparameter.
Im SDK übernimmt dies `RuntimeBindings.parameters()` mit revisionsgebundenen
Symbolen und typisierten Werten. Ein Plan friert die Parameter ein. Ein
anderer Parametersatz benötigt einen neuen Plan.

Die optionale Methode `GeometryEngine.prepareLines` liefert einen
`GeometryEngine.LineIndex`. Für die exakte Segmentzugehörigkeit verwende
`covers`, für eine einzelne passende Referenz `coversWithTolerance`.
Die Toleranz gilt in Modellkoordinaten je Achse. Bei `OBJECTS OF` kann
`FunctionArguments.forEachObject` neben `ALL` auch das aktuelle Objekt
`THIS` als einzelne Zeile liefern.

### Eigene Funktion mit ALL

Eine deklarierte Funktion mit einem Parameter `rows: OBJECTS OF ANYCLASS`
kann die Zeilen einer gefilterten Projektion direkt lesen. Das Beispiel setzt
ein gebundenes `SymbolRef field` aus demselben Schema voraus. Es prüft, ob
das Feld für jede ausgewählte Zeile definiert ist.

```java
ValidationFunction.WithObjectSets definedForAll = (args, context, token) -> {
    if (!args.isObjectSet(0)) return context.unsupported();
    var missing = new boolean[1];
    args.forEachObject(0, row -> {
        if (row.attribute(field) == TransferValue.Undefined.INSTANCE) missing[0] = true;
    });
    return new TransferValue.BooleanValue(!missing[0]);
};
registry.register("Checks.definedForAll", "1", List.of(TypeKind.OBJECT_SET),
        TypeKind.BOOLEAN, "example.definedForAll", "1", definedForAll);
```

Bei mehreren Aufrufstellen kannst du das Feld in `prepare` pro Aufruf
aus einer Attributkonstante binden. Die [Verträge](../contracts/transfer-and-validation.md#java-funktionen)
beschreiben die Lebensdauer der Zeilen, die Herkunft und die Freigabe
vorbereiteter Geometrien.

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

## Modellgebundene CSV-Dateien

`guru.interlis.csv` liest eine flache Klasse aus einem `InputStream` oder
`Reader`. Der Aufrufer wählt die konkrete Klasse des Transferplans.

```java
var options = CsvReadOptions.builder()
        .targetClass("Directory.Entries.Place")
        .separator(';')
        .map("number", "Code")
        .map("label", "Name")
        .ignoreUnmappedColumns(true)
        .build();
try (var reader = new CsvReader(transfer, Files.newInputStream(path), options)) {
    session.readInput(new InputDescriptor(new InputId(path.toString()), InputRole.REFERENCE),
            reader, token);
}
```

Für weitere Dateien mit demselben Header lässt sich nach dem ersten
Ereignis `reader.readPlan().orElseThrow()` übernehmen. Der vorbereitete
Plan ist unveränderlich. Jeder Reader hat eigene Puffer und schliesst
seinen Stream. Für eine URL löst der Host zuerst eine lokale Ressource
über `ResourceResolver.resolve` auf. Der Reader erhält deren `openStream()`.
Bei Konfiguration per INI liefert `config.csvSource(name)` die
Leseoptionen und übernimmt mit `resolve` auch die Prüfung vor der
Cache-Aktualisierung. Siehe [CSV-Referenzen](validator.md#csv-referenzdaten).

Die Zustandsmaschine basiert auf
[iox-ili CsvReader.readValues](https://github.com/claeis/iox-ili/blob/8e966a086a72e7e2990a312b1229ee5878fd5994/src/main/java/ch/interlis/iom_j/csv/CsvReader.java).
Der Adapter erkennt das Ende am Rückgabewert von read, behandelt leere
Felder auch nach Anführungszeichen und erkennt offene Anführungszeichen
am Dateiende. Die Lizenz liegt im JAR unter `META-INF/iox-ili-MIT-X.txt` und
[im Quellbaum](../../packaging/licenses/iox-ili-MIT-X.txt).
