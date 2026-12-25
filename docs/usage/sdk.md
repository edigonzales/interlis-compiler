# Java SDK

Verwende für eingebettete JVM-Anwendungen ein Java-25-JDK. Die CI veröffentlicht
die Bibliotheken und Distributions-ZIPs des Compilers. Der [Language Server](https://github.com/edigonzales/interlis-language-server) bezieht Workspace, Compiler und Projektion als Maven-Snapshots. Das SDK-ZIP kannst du lokal mit Gradle bauen.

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

[API, Plugins und Referenzdaten](https://github.com/edigonzales/interlis-validator/blob/main/docs/usage/sdk.md) sind beim Validator dokumentiert.

## Getrennte Versionen

| Vertrag | Wert | Bedeutung |
|---|---|---|
| Werkzeug und Artefakte | `0.2.0-SNAPSHOT` | Entwicklungsstand der ausgelieferten Module |
| Öffentliche Java-API | `0.23` | Öffentliche Packages und Typen von `guru.interlis` |
| Diagnosekatalog | `interlis-diagnostics/v4` | Stabile Diagnosecodes und typisierte Argumente |
| Bridge | `interlis.compiler/3.1` | Nachrichtenhülle, Ergebnisse und Abfragen |
| [Browser-Buildmanifest](https://github.com/edigonzales/interlis-web/blob/main/docs/contracts/bridge-protocol.md#laufzeitprüfungen) | `4.0` | Produktversionen, Web- und CLI-Commit und Ressourcen des Browserpakets |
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
    var event = reader.readNext(token);
    while (event.isPresent()) {
        System.out.println(event.get());
        event = reader.readNext(token);
    }
}
```

Für weitere Dateien mit demselben Header lässt sich nach dem ersten
Ereignis `reader.readPlan().orElseThrow()` übernehmen. Der vorbereitete
Plan ist unveränderlich. Jeder Reader hat eigene Puffer und schliesst
seinen Stream. Für eine URL löst der Host zuerst eine lokale Ressource
über `ResourceResolver.resolve` auf. Der Reader erhält deren `openStream()`.
Bei Konfiguration per INI liefert `config.csvSource(name)` die
Leseoptionen und übernimmt mit `resolve` auch die Prüfung vor der
Cache-Aktualisierung. Siehe [CSV-Referenzen](https://github.com/edigonzales/interlis-validator/blob/main/docs/usage/validator.md#csv-referenzdaten).

Die Zustandsmaschine basiert auf
[iox-ili CsvReader.readValues](https://github.com/claeis/iox-ili/blob/8e966a086a72e7e2990a312b1229ee5878fd5994/src/main/java/ch/interlis/iom_j/csv/CsvReader.java).
Der Adapter erkennt das Ende am Rückgabewert von read, behandelt leere
Felder auch nach Anführungszeichen und erkennt offene Anführungszeichen
am Dateiende. Die Lizenz liegt im JAR unter `META-INF/iox-ili-MIT-X.txt` und
[im Quellbaum](../../packaging/licenses/iox-ili-MIT-X.txt).
