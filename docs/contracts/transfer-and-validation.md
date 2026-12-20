# Transferdaten und Validierung

`interlis-transfer` projiziert einen unveränderlichen `CompiledSchema` in einen
`TransferPlan`. `interlis-xtf` bietet objektweise Reader und
Writer für die jeweiligen FULL-Profile. Die Laufzeitclosure eines XML-Adapters
enthält nur das Modell, den Transferkern und den Adapter sowie JDK-Module.
Die [Java-SDK-Anleitung](../usage/sdk.md) beschreibt den Einstieg in Compiler
und Validator.

`TransferPlanner` liefert einen unveränderlichen Plan für den geprüften
Snapshot oder `Unsupported` mit Merkmal und Deklarationspfad. Der Plan
bewahrt die wirksame Attribut- und Rollenreihenfolge mit ihrer Herkunft.
`ValidationPlanner` bindet den gewählten Prüfumfang an diesen Transferplan.
Bei `Rejected` enthält das Ergebnis die Planungsprobleme. Im ausführbaren
Plan bleiben Regeln ausserhalb des gewählten Prüfumfangs sichtbar.

## XTF 2.4 verwenden

Das Modul `guru.interlis.xtf` exportiert `guru.interlis.xtf23` und
`guru.interlis.xtf24` und macht den Transferkern transitiv lesbar. Der Compiler
wird zum Erstellen des Schemas benötigt.

```java
var result = TransferPlanner.plan(schema, TransferPlanner.Names.DECLARED);
if (!(result instanceof TransferPlanningResult.Ready ready)) {
    throw new IllegalArgumentException("Schema cannot be transferred");
}
var plan = ready.plan();
try (var reader = new Xtf24Reader(plan, input);
     var writer = new Xtf24Writer(plan, output)) {
    for (var event = reader.readNext(cancellation); event.isPresent();
         event = reader.readNext(cancellation)) {
        writer.write(event.orElseThrow(), cancellation);
    }
}
```

Die Typen stammen aus `guru.interlis.transfer` und `guru.interlis.xtf24`.
`input`, `output` und der Abbruchtoken werden vom Host bereitgestellt. Beide
Streams bleiben Eigentum des Aufrufers. Die Konstruktoren führen keine
Stream-I/O aus. Reader und Writer werden jeweils von einem Aufrufer verwendet.
Der Reader prüft das XML-Dokumentende vor der Ausgabe von `EndTransfer`.
Das anschliessende leere Ergebnis bestätigt den Protokollabschluss. Erst ein erfolgreiches `EndTransfer` beendet
und flusht die Ausgabe. Ein vorzeitiges Writer-Close meldet einen unvollständigen
Transfer. Nach einem Fehler innerhalb einer Operation bleibt nur Close möglich.
Eine bereits vor dem Aufruf angeforderte Annullierung lässt die Position bestehen.
Annullierung während einer Operation wird zwischen Parser-/Writeroperationen
beobachtet. Ein blockierender Host-Stream braucht hostseitige Timeouts.

## Unterstütztes Profil

XTF 2.4 FULL verwendet die normativen INTERLIS- und Geometrienamespaces,
Modell-XMLNS und Originalnamen übersetzter Modelle. Der Reader akzeptiert beliebige
Präfixe. Die Headerdeklarationen behalten ihre Reihenfolge und Herkunft.
Deklarierte Modelle decken ihre gerichtete Importclosure ab. Teilen sich ein
Original und seine Übersetzungen einen Basketnamen, wählt der Reader das
Original, sofern es vom Header abgedeckt ist. Bei kollidierenden Strukturnamen
bestimmen der Attributtyp, das umgebende Modell und dessen Importe die Auflösung. Der Writer
weist Werte zurück, deren Wire-Name eine andere Deklaration auswählen würde.
Pro Basket werden
generische Domains mit expliziten vollqualifizierten `generic=concrete`-Paaren
gebunden. Ein Basket beeinflusst die Bindungen des folgenden Baskets nicht.

Der Adapter transportiert typisierte Skalare mit exakten Zahlenlexemen,
Strukturen, LIST/BAG mit Reihenfolge und Duplikaten, Vererbung, Referenzen und
Association-Payloads. Bei LIST und BAG erhält jeder Eintrag in XTF 2.4
[ein eigenes Attribut-Element](norm-decisions.md#xtf-decision-41).
Native 2D-/3D-Koordinaten, Linien, Flächen, Areas und
Mehrfachgeometrien sowie Standardkreisbögen sind unterstützt. INCOMPLETE erlaubt
die vorgesehenen Mehrfachdarstellungen einfacher Linien und Flächen.
BLACKBOX BINARY und XML werden begrenzt verarbeitet. XML-Fragmente behalten den
Namespacekontext, einschliesslich Bindungen für QName-Textwerte.

Beide XTF-Codecs lesen die Vererbung aus dem gebundenen Modell. Die
Transferdeskriptoren liefern das Wire-Layout der übertragbaren Deklarationen.
Eine vordefinierte Basisklasse wie `INTERLIS.REFSYSTEM` braucht deshalb
keinen eigenen Transferdeskriptor.

Abstrakte und transiente Sichten bleiben im Schemagrafen abfragbar. Sie
erzeugen keine Transferobjekte. Eine konkrete, nicht transiente Sicht in
einem `VIEW TOPIC` benötigt Unterstützung für materialisierte Sichten und
führt im vorliegenden Profil zu `Unsupported` mit Merkmal `VIEW`.

Die Codecs prüfen XML-/Protokollsyntax, Dekodierbarkeit, Reihenfolge und
Ressourcenlimits. Modellbereiche, Pflichtwerte, Kardinalitäten, Zielobjektexistenz,
Strukturzuweisbarkeit und Geometrietopologie gehören zur separaten Datenvalidierung.
Dekodierbare fachlich ungültige Werte bleiben typisiert erhalten. In XTF 2.3
und 2.4 lesen die Reader bei einem abgrenzbaren Darstellungsfehler in einem
bekannten Feld weiter. Das Objekt bleibt mit seinen Identitäten, Feldern
und Sammlungspositionen erhalten. Abnehmer prüfen die gelieferte
Fehlerdarstellung vor einer typabhängigen Verarbeitung. XML-, Struktur-,
Protokoll-, Limit- und I/O-Fehler folgen weiterhin den Fehlerverträgen des Adapters.
Die [XTF-2.4-Gegenproben](../../testdata/reference/iox/ili24) prüfen
LIST-Reihenfolge, eingebettete Rollen, Mehrfachgeometrie und die Bindung
generischer Domains über zwei Baskets. `invalid-data.xtf` bleibt trotz
fehlendem Pflichtwert, zu langer Liste und Zahl ausserhalb des Modellbereichs
lesbar. Der Validator meldet diese drei Verletzungen. Begründungen und Normquellen für abweichende
Geometrieregeln stehen in der [Normauslegung](norm-decisions.md).

### Identitäten und XTF 2.3

Die neutralen Ereignisse erhalten Basket- und Objektidentität, stabile OID
und transferlokale Kennung sowie gegebenenfalls Zielbasket und Position
eines geordneten Rollenbezugs. Eingebettete Links können eigene
Assoziationsattribute tragen. XTF 2.3 FULL prüft BID und TID gemeinsam auf
transferweite Eindeutigkeit. Der XTF-2.4-Adapter prüft eindeutige Behälter-
und Objektkennungen im Transfer. Die Norm beschreibt Objektstrom und
FULL-Identitäten in [2.3 §§3.2.6 und 3.3.7][norm23] sowie
[2.4 §§4.2.5 und 4.3.7][norm24].

XTF 2.3 liest bei entsprechendem Modell `LINEATTR` vor dem Startsegment
einer Randlinie (§§3.3.11.12–13). Die neutralen Werte bewahren das
Strukturelement und den zugehörigen Linienzug. Das Schreibprofil meldet
LINEATTR-Payloads als nicht unterstützt.

[norm23]: https://www.interlis.ch/download/interlis2/ili2-refman_2006-04-13_d.pdf#page=77
[norm24]: https://www.interlis.ch/download/interlis2/STAN_d_DEF_2024-04-24_eCH-0031_V2.1.0_INTERLIS_2-Referenzhandbuch.pdf#page=99

## Grenzen und Fehler

INITIAL/UPDATE und Löschereignisse, eigene LINE FORM, nichtleere unbekannte
Erweiterungen und Metadaten, 1D-Geometrie sowie vom Transferplaner ausgeschlossene
Views, Graphics und abgeleitete/synthetische Transferobjekte werden nicht angeboten.
Eine automatische Konvertierung zwischen XTF 2.3 und 2.4 ist nicht enthalten.
Mehrere Aussenringe werden beim Lesen und Schreiben abgelehnt. Kurvenpartitionen,
mehrteilige Linien in einem Flächenrand und LINEATTR-Payloads benötigen beim
Schreiben eine explizite externe Transformation. Ein synthetisches Embedded-Feld
repräsentiert genau einen Link. Wiederholte gleichnamige Embedded-Links am
selben Objekt werden mit `INVALID_WIRE` abgelehnt.
Negative native 2.4-Radien werden gelesen und erhalten. Der Writer meldet dafür
`UNSUPPORTED`, weil der neutrale Bogenwert sie nicht von der signierten
Richtungsdarstellung aus XTF 2.3 unterscheiden kann. Nullradien bleiben erhalten.
In XTF 2.3 prüft die Geometrieengine den gelieferten Nullradius bei der
Topologieprüfung. Der XTF-2.3-Writer weist ihn zurück.
Ein abgrenzbarer Fehler in einer Ordinate oder einem Radius wird in
`TransferValue.InvalidGeometry` mit dem ursprünglichen Komponentenpfad
erhalten. Der Reader liest weitere Komponenten und Linienattribute. Die
exakten Geometrietypen bleiben für intakte Werte und intakte Teile verfügbar.

Bei Mehrfachgeometrien folgt der Adapter der wiederholbaren EBNF der Norm und
akzeptiert leere Mehrfachwerte. Die abweichende Maximalmultiplizität im publizierten
Geometrie-XSD begrenzt eine allgemeine XSD-Interoperabilitätsaussage. Die
Referenztests prüfen tatsächlich mehrere Komponenten mit IOX.

`Xtf24Exception` unterscheidet XML-, Sicherheits-, Wire-, Identitäts-, Limit-,
I/O-, Konfigurations- und Unsupported-Fehler und liefert verfügbare Quellpositionen.
Die gemeinsamen Sequenzfehler verwenden `TransferProtocolException`.
`Xtf24Limits` begrenzt XML-Tiefe, einzelne Skalare, technische Namen und
Bytes je Parserfortschritt. Beide XTF-Versionen prüfen Attribute,
Namespace-Deklarationen, Identitäten und die Form des Protokolls. XTF 2.4
erlaubt 64 Attribute und 64 Namespace-Deklarationen pro Element und
4’096 Modelle im Header. DTD und externe Entities sind gesperrt.

Reader und Writer puffern jeweils ein Objekt und behalten Identitätsmengen bis
Abschluss, Fehler oder Close. Der Speicher wächst mit der Objektgrösse und der
Anzahl eindeutiger IDs. In einer direkten Reader-Writer-Pipeline existieren die
Identitätsindizes beider Instanzen. Die Einzelgrenzen für XML liefern keine
feste Heap-Kapazitätsgarantie.

Ein `TransferValue.Malformed` steht für einen gelieferten, unbrauchbaren Wert.
`TransferValue.Invalid` erhält das Lexem und verfügbare XML-Positionen.
Ein Referenzwert mit brauchbarem Ziel kann einen Fehler der Ordnungsangabe
separat tragen. Validierungssitzungen zählen jeden Wertbefund bei der Aufnahme
des jeweiligen Vorkommens. Abhängige Prüfungen bleiben gegebenenfalls offen.
XTF-Writer weisen unbrauchbare Werte und Ordnungsangaben zurück.

`TransferGeometry.Arc` speichert einen gelieferten
Radius als `ArcRadius` mit exaktem Wert und Kodierungskonvention. Die
Writer verlangen bei vorhandenem Radius die Konvention ihres Formats.
`TransferValue.XmlFragment` erhält neben `xml` den Namespacekontext in
`namespaceBindings`. Der Einargumentkonstruktor bleibt verfügbar.


## Lokale Datenvalidierung

`interlis-validation` (`requires guru.interlis.validation;`)
prüft neutrale Daten nach INTERLIS 2.3 und 2.4. Modell und Transferkern
bilden die Laufzeitclosure der Bibliothek. Für XML wählt der Host zusätzlich
den passenden XTF-Reader. Beispiel mit einem `CompiledSchema` und einem
`TransferPlan` aus derselben Kompilierung:

```java
var projection = ValidationPlanner.plan(transferPlan);
if (projection instanceof ValidationPlanningResult.Rejected rejected) {
    throw new IllegalArgumentException(rejected.problems().toString());
}
var plan = ((ValidationPlanningResult.Ready) projection).plan();
try (var reader = new Xtf24Reader(transferPlan, input)) {
    var report = LocalValidator.validate(plan, reader, ValidationOptions.defaults(), cancellation);
    System.out.println(report.result());
    System.out.println(report.coverage());
}
```

Der Host besitzt Reader und Inputstream. `validate` liest bis zum
bestätigten Quellenende und gibt erst dann einen Bericht zurück. Readerfehler,
Abbruch und technische Fehler beenden den Lauf vor einem Bericht. Wer bereits
neutrale Events liefert, kann eine eigene `ValidationSession` öffnen, Events
synchron mit `accept` prüfen und nach `EndTransfer` einmal `finish` aufrufen.
In diesem Fall bestätigt der Host selbst das Quellenende und liefert zum
Plan passende, strukturell dekodierte Events.

Für ein bereits dekodiertes Einzelobjekt erhält
`LocalValidator.validateObject(plan, basket, objectEvent, options, cancellation)`
den originalen `StartBasket` und das `ObjectEvent` derselben Schemarevision.
Die Prüfung verwendet die lokalen Regeln für das Objekt sowie
die Domänenbindungen und den Konsistenzzustand des Baskets. Der Bericht zählt
ein geprüftes Objekt und null geprüfte Baskets. Der Datenort übernimmt die
Transferquelle aus der Objektidentität, falls vorhanden.

Das Profil prüft Pflichtwerte, Kardinalitäten, Strukturzuweisung, unterstützte
Skalare und Modellwerte sowie lokale Geometriewerte wie Achsendimensionen,
Achsenbereiche und Standardsegmentformen. Generische Basketbindungen wählen
die wirksame Domäne für die Achsenbereiche und lokalen Domain-Ausdrücke.
Es wertet vollständig unterstützte
lokale `MANDATORY CONSTRAINT`- und Domain-Ausdrücke sowie `UNIQUE (LOCAL)`
mit direkten, typisierten Schlüsseln aus Text, Zahlen, Aufzählungen,
Ausrichtungen oder BOOLEAN aus. Der Index gilt pro Besitzer. In XTF 2.3 gelten die Strukturregeln auch
für gelieferte Linienattribute von SURFACE und AREA. Diagnosen nennen den
Ring und den Linienzug vor dem betroffenen Strukturattribut. Globale
Datensatzregeln auf eingebetteten Strukturen bleiben als ungeprüft sichtbar.

Im XTF-2.3-Header bleibt `MODEL URI` als übertragene Metadatenangabe
erhalten. Der Reader bindet das Modell über Name und Version an den
übergebenen Plan. Eine abweichende URI ändert diese Bindung nicht.

Bei INTERLIS 2.3 und 2.4 rundet der Validator gelieferte numerische Attribute und
Koordinaten vor der Prüfung auf die im Modell deklarierte Genauigkeit.
Halbwerte werden wie in ilivalidator zur grösseren Zahl gerundet.
Kreisbogen-Zwischenpunkte (`a1`, `a2`) fliessen in beiden Sprachversionen
mit der gelieferten Genauigkeit in die Prüfung ein. Das gilt auch bei
explizit geliefertem Radius. Die Start- und Endkoordinaten werden bei
aktivierter Rundung auf Modellpräzision gerundet.
Bereichsprüfungen, Ausdrücke und Geometrieprüfungen verwenden die dadurch
gebildete interne Wertsicht. Der Transfer-Reader liefert weiterhin die
ursprünglichen Werte. `ValidationOptions.withNumericRounding(false)`
schaltet die Rundung gelieferter Werte vor der Prüfung aus. Für das
Datensatzprofil wird dieselbe lokale Option über `DatasetOptions` gesetzt.

Bei einem [unzulässigen Steuerzeichen](norm-decisions.md#xtf-decision-42)
enthält `TEXT_CHARACTER_NOT_ALLOWED` drei Argumente in dieser Reihenfolge:
Unicode-Codepunkt (z. B. `U+0081`), Texttyp und Position des ersten
unzulässigen Steuerzeichens. Die Position zählt Unicode-Codepunkte ab 1
im decodierten Wert vor einer Normalisierung. Sie ist unabhängig von der
INTERLIS-Längenberechnung. Bei einem isolierten UTF-16-Surrogat bleibt die
Argumentliste leer.

Für den [Zeichenvorrat gemäss XTF 45](norm-decisions.md#xtf-decision-45)
nimmt der Validator standardmässig eine Erweiterung an. Zusätzliche Zeichen
lassen `VALUE_RANGE` damit nicht mehr offen. `ValidationOptions.withStrictCharset(true)`
aktiviert die Prüfung für die lokale Sitzung und über `DatasetOptions` für
den Datensatz. Sie meldet je Wert das erste Zeichen ausserhalb des
Repertoires als `TEXT_CHARACTER_OUTSIDE_REPERTOIRE`. Ein unzulässiges
Steuerzeichen im selben Wert hat Vorrang. Die vier Argumente sind
Unicode-Codepunkt, Originalzeichen, Position ab 1 wie bei Steuerzeichen
und Beschreibung des Zeichenvorrats mit Normstelle.

In 2.3 gilt Anhang B und der Schweregrad `ERROR`. In 2.4 gilt der
Zeichensatz des deklarierenden Modells oder ersatzweise Anhang D und
der Schweregrad `INFO`. Kann die Laufzeit einen expliziten Modellzeichensatz
nicht prüfen, bleibt diese Prüfung im strengen Modus offen.

Wenn die wirksame Regel für den Behälter oder das Objekt `INTERLIS.UUIDOID` vorgibt,
prüft der Validator auch transferlokale Kennungen aus der Quelle auf
UUID-Form. Das gilt auch ohne `OIDSPACES` und lässt Gross- und Kleinbuchstaben
zu. Die Kennung bleibt transferlokal. Gelieferte stabile OIDs werden gegen
ihre Domäne geprüft. Für INITIAL und UPDATE verlangt die Norm stabile Identifikatoren.

Verletzt eine stabile UUID ausschliesslich die
[Schreibweise der Domäne](norm-decisions.md#xtf-decision-40), erhält
`INVALID_OID` das Argument `UUID_UPPERCASE`. Bei anderen Formfehlern
bleibt die Argumentliste leer.

Bei XTF 2.3 gelten für die Basket-OID auch die Domänen zusätzlicher Topics
aus `TOPICS`. Eine gemeinsam geerbte Domäne wird pro Basket einmal geprüft.
Objekt-OIDs folgen der gebundenen Klassenregel oder dem Objektdefault des
Topics, in dem die Klasse im Basket vorkommt. Bei `TOPICS` hat das primäre
Topic Vorrang, wenn es die Klasse enthält. Sonst gilt das eindeutige
zusätzliche Topic oder bei mehreren möglichen Topics das Deklarationstopic.
Links verwenden ihre eigene Regel. XTF 2.4 überträgt bei gebundener
`INTERLIS.NOOID` die TID bzw. BID als transferlokale Kennung. Auch eine
Referenz auf ein Ziel mit dieser Regel verwendet einen transferlokalen Schlüssel.
Bei Referenzen ohne gebundene stabile Zielregel bleibt der Schlüssel
transferlokal, auch wenn das tatsächlich referenzierte Objekt durch sein
Topic zusätzlich eine stabile OID erhält.

Bei einem aufgelösten, zulässigen Basketwechsel in XTF 2.3 prüft der
Validator die [Pflicht zur Ziel-BID](norm-decisions.md#xtf-decision-38).
Fehlt sie, trägt `REFERENCE_TARGET_BASKET` nach der bisherigen Ordnungsnummer
des Zielobjekts das zweite Argument `MISSING_TARGET_BID`. Bei falscher
Ziel-BID oder unzulässigem Basketwechsel bleibt es beim ersten Argument.

`PASSED_CHECKED_SCOPE` bedeutet, dass die ausgeführten Regeln keinen Verstoss
ergaben. `coverage()` zeigt geplante, aber nicht ausgeführte Regeln und
Laufzeitlücken; normativ undefinierte Ausdrücke bleiben davon unterscheidbar.
Globale und basketweite Eindeutigkeit, `EXISTENCE`, `SET CONSTRAINT`,
Prozent-Plausibilität und referenzielle Zielprüfung benötigen das
Datensatzprofil. Mit dem optionalen Modul `interlis-validation-jts` und
einer gebundenen Geometrieengine prüft `LOCAL_ONLY` auch die Topologie
einzelner Geometriewerte, einschliesslich Standardkreisbögen mit Radius.
Bei `WITHOUT OVERLAPS` erlaubt die JTS-Engine für INTERLIS 2.3 und 2.4
Kontakte an gemeinsamen Segmentendpunkten eines Linienzugs. Der Punkt
muss in beiden Durchgängen als Stützpunkt vorliegen. Für Schnitte im
Segmentinneren gilt die bestehende Prüfung einschliesslich der Toleranz
für bestimmte Bogenüberschneidungen. Für [gemeinsame Flächenränder](norm-decisions.md#xtf-decision-43)
gilt die Modellauflösung nicht als Fangtoleranz. Bei
`GEOMETRY_SELF_INTERSECTION`, `GEOMETRY_BOUNDARY_MISMATCH` und
`GEOMETRY_HOLE_OUTSIDE_SHELL` verwendet
die Diagnose die konkrete Erklärung des Geometriebefunds, sofern diese
mit einem räumlichen Nachweis vorliegt. Bei
[verschachtelten Innenrändern](norm-decisions.md#xtf-decision-44) zeigt
`contained-boundary` einen Punkt auf dem eingeschlossenen Ring.
`outside-boundary` bezeichnet dagegen einen Punkt ausserhalb des Aussenrands.
Die [Normauslegung](norm-decisions.md#gemeinsame-segmentendpunkte-bei-linienzügen)
dokumentiert die Kompatibilitätsentscheidung.

Die Funktionen `INTERLIS_ext.areAreas2` und `INTERLIS_ext.areAreas3` des
INTERLIS-2.3-Erweiterungsmodells sind mit der Geometrieengine für gebundene
TEXT-Pfade verfügbar. Bei `SurfaceBag = UNDEFINED` prüft `areAreas2` die
Flächen des Startobjekts und `areAreas3(ALL, …)` die Flächen der
ausgewählten Objektmenge. Ein gesetzter `SurfaceBag`-Pfad bildet je
erreichtem Strukturelement eine Prüfgruppe. Dynamische TEXT-Pfade
lassen sich über eine explizite Hostbindung für Einzelobjektaufrufe
auswerten. Dynamische TEXT-Pfade mit `ALL` erscheinen als ungeprüfte Bedingungen.

Ohne Engine zeigt die Coverage die ausstehende Topologieprüfung. Externe
Funktionen ohne Hostbindung und `UNIQUE` mit lokalem `WHERE` werden
ebenfalls als ungeprüft ausgewiesen.

Für beschädigte Geometrien prüft der Validator die weiterhin auswertbaren
Ordinaten, Komponenten und Linienattribute. AREA verwendet intakte
Flächen für nachweisbare Überlappungen. Wenn Flächen fehlen, bleiben
die davon abhängigen Lückenaussagen offen.

`ValidationReport` und `DatasetValidationSession.Findings` zählen alle
Diagnosen in `detectedDiagnostics()` und nur Fehler in `detectedViolations()`.
Hinweise ändern das Prüfergebnis nicht. Standardmässig bleiben höchstens
200 Beispiele mit Datenpfad und Modellherkunft erhalten. Die Sitzung behält keine
Objektliste. Reader können für ihr Transferprotokoll eigene Identitätsmengen
halten. Die Tiefe des SDK-Wertbaums ist von der XML-Tiefengrenze der Reader
getrennt. Einzelne Werte sowie Modell- und Ausdrucksauswertung können
weiterhin technische Implementierungsgrenzen erreichen.

### Laufende Befunde

`LocalValidator.session(plan, options, sink)` und
`DatasetValidator.session(plan, options, storage, sink)` liefern jede
festgestellte Diagnose genau einmal synchron an den angegebenen
`ValidationDiagnosticSink`. Die Reihenfolge entspricht der Feststellung,
einschliesslich der Prüfungen in `finish`. Die Grenze
`ValidationOptions.maxDiagnosticExamples` gilt nur für die im Bericht und
in `findings()` aufbewahrten Beispiele. Ohne Empfänger erzeugt die Sitzung
nach Erreichen der Grenze keine weiteren Diagnoseobjekte für die Ausgabe.

Der Host besitzt den Empfänger und darf die Sitzung aus dem Rückruf heraus
nicht aufrufen. Eine `RuntimeException` des Empfängers beendet die Sitzung
und wird an den Aufrufer weitergegeben. Frühere Meldungen bleiben vorläufig.
Abschlussstatus und offene Prüfungen ergeben sich aus dem Bericht.
Dateiformate, Ressourcenverwaltung und die Darstellung eines Abbruchs
liegen beim Host.

Die öffentliche Java-API bleibt bei `0.23`. Die bisherigen Konstruktoren
und Zugriffsmethoden von `ValidationOptions`, `ValidationReport`,
`ValidationCoverage.RuleCount` und `DatasetValidationSession.Findings`
bleiben binär kompatibel. Bei erneuter
Kompilierung sind Record-Patterns um die neue Komponente und erschöpfende
Switches über `ValidationCode` um den neuen Code zu ergänzen. Der
Compiler-Diagnosekatalog bleibt unverändert.

## Datensatzvalidierung

Ein `DATASET`-Plan verwendet denselben geprüften Schema-Snapshot. Der Host
liefert eine oder mehrere vollständige Quellen mit jeweils einer eindeutigen
`InputId`. Der Datensatzlauf akzeptiert FULL-Baskets, einschliesslich leerer
Baskets und Eingaben ohne Basket. Jede Quelle wird bis zum bestätigten EOF
gelesen. Referenzdaten erhalten `InputRole.REFERENCE` und können Zeugen
liefern. Subjekte für lokale Regeln, SET und Prozentbedingungen stammen aus
`PRIMARY`-Eingaben. Darstellungsfehler erfasst der Datensatzlauf bereits
bei der Aufnahme, auch in Referenzdaten und unabhängig von der Auswahl
lokaler Regelanwendungen.

```java
var projection = ValidationPlanner.plan(transferPlan, ValidationProfile.DATASET);
if (projection instanceof ValidationPlanningResult.Rejected rejected) {
    throw new IllegalArgumentException(rejected.problems().toString());
}
var plan = ((ValidationPlanningResult.Ready) projection).plan();
var options = DatasetOptions.defaults();
try (var storage = new InMemoryValidationStorage();
     var run = DatasetValidator.session(plan, options, storage);
     var reader = new Xtf24Reader(transferPlan, input)) {
    run.readInput(new InputDescriptor(new InputId("survey"), InputRole.PRIMARY),
            reader, cancellation);
    var report = run.finish(cancellation);
    System.out.println(report.coverage().datasetRules());
}
```

Für einen dateigestützten Lauf wählt der Host
`MvStoreValidationStorage.open(tempRoot, MvStoreOptions.defaults())`
aus dem optionalen Modul `guru.interlis.validation.mvstore`.
`tempRoot` ist ein vorhandenes Verzeichnis. Das Backend legt darin sein
privates Arbeitsverzeichnis an und entfernt es beim Schliessen. Reader und
Speicher bleiben im Besitz des Hosts. Die Session meldet Lese- und Speicherfehler vor einem Bericht.

Der Datensatzplan behält Objektidentität und Herkunft für spätere
Referenzprüfungen und Diagnosen. Wenn die geplanten Regeln keinen vollständigen
Objektinhalt benötigen, speichert die Session den Objektkopf und die Felder,
die für die gebundenen Schlüssel und WHERE-Ausdrücke der anwendbaren
`UNIQUE`-Regeln benötigt werden. Pfade in lokale Strukturen behalten das
vollständige betreffende Feld. Bei nicht bestimmbaren Abhängigkeiten oder
weiteren späteren Verbrauchern bleibt der benötigte Objektinhalt erhalten.
Die lokalen Prüfungen erhalten das vollständige dekodierte Objekt. Objektkopf
und Nutzlast sind getrennt lesbar. Ein Objekt mit leerer Projektion benötigt
keine Nutzlast. Die Objekttabelle zählt pro Objekt einen logischen Eintrag.

Bei neutralen Transferereignissen bleibt `TransferIdentity.source()` eine
optionale Herkunft des Objekts. Die Transferquelle aus `StartTransfer` und
die vom Host gelieferte `InputId` behalten ihre eigene Bedeutung.

Das Profil prüft aufgelöste Referenzen, Rollen- und Linkkardinalitäten,
Positionen geordneter Rollen und Kompositionen. Es prüft globale und
basketbezogene `UNIQUE`-Regeln mit ausführbarem `WHERE` sowie
`EXISTENCE` für unterstützte Skalare, Strukturwerte, Koordinaten und
Stützpunkte von Standardlinien und Flächenrändern. Die Ausdruckslaufzeit
unterstützt gebundene Referenz- und Assoziationspfade, abgeleitete Werte,
nichtgeometrische Standardfunktionen und explizite Hostbindungen.
`SET` kann kontextgebundenes und explizites `ALL` zählen.
Prozentbedingungen verwenden einen exakten Vergleich.
Bei `EXISTENCE`-Pfaden durch Struktursammlungen bleibt die Prüfung
vorhandener Sammlungseinträge als ungeklärt ausgewiesen.

Bei vollständigen Transfers muss ein obligatorisches, nichttransientes
Attribut auch dann geliefert werden, wenn es berechenbar ist. Der Validator
prüft gelieferte Werte und vergleicht sie mit der verfügbaren Ableitung.
Ein fehlender Lieferwert wird im Transferobjekt nicht ergänzt. Wenn die
Ableitung einen Wert liefert, greifen dafür die fachlichen Wertregeln,
einschliesslich bei nachgelagerter Referenzauflösung. Ein fachlich
undefiniertes obligatorisches Ergebnis wird als Pflichtverletzung erfasst.
Fehlender Laufzeitkontext bleibt als Prüflücke sichtbar.

Virtuelle Sichten verarbeiten Projektion, Selektion, Union, Join,
Gruppierung und nichtgeometrische Strukturinspektion. Gruppengrössen
sind über `elementCount(AGGREGATES)` verfügbar. Materialisierte Sichten
haben keinen XTF-Ausgabepfad in diesem Profil.

Standardmässig prüft die Session den vollständig eingelesenen Lieferbestand
(`SUPPLIED_DATASET`). Ein benötigtes externes Ziel muss im gelieferten Primär-
oder Referenzbestand vorhanden sein. Bei `PARTIAL_DATASET` bleiben Aussagen
über nicht zugängliche Ziele und offene Populationen ausstehend. Beobachtete
Verstösse und vorhandene Zeugen zählen in beiden Betriebsarten. Eine geschlossene
Basketregel kann auch im partiellen Lauf abschliessend geprüft werden.
Unvollständige oder inkonsistente Transferdaten begrenzen die betroffenen
Aussagen in beiden Betriebsarten.

Bei einer geerbten globalen `UNIQUE`-Regel kann der Transferplan die
Objektmenge über die konkreten Unterklassen bestimmen, auch wenn die
Basisklasse keinen eigenen Transferdeskriptor hat. Für eine anwendbare
Regel mit vollständiger, leerer Objektmenge meldet `DatasetRuleCoverage`
`SATISFIED` mit null Kandidaten und Auswertungen. Ohne anwendbaren
Prüfbereich bleibt es bei `NOT_APPLICABLE` (siehe [XTF 47](norm-decisions.md#xtf-decision-47)).

Bei Beziehungen gilt [XTF 46](norm-decisions.md#xtf-decision-46).
Ein unbestimmtes Ziel schränkt die Zählung für die betroffenen Rollen und
Teilnehmer ein. Nachweisbare Überschreitungen und erfüllte Mindestzahlen
ohne Obergrenze bleiben entscheidbar. Für offene Beziehungsprüfungen in
`ValidationCoverage.missingRuntimeContext()` liefert
`RuleCount.relationGap()` die erste betroffene Stelle mit Regelname und
Grund. `occurrences()` zählt weiterhin alle offenen Anwendungen derselben
Regelfamilie für Bezugstyp und Deklaration. Der bisherige vierstellige
Konstruktor erzeugt einen Zähler ohne Beispiel.

Der Bericht nennt den vereinbarten Lieferumfang. Die Modellroots bestimmen
die Prüfsubjekte in den Primäreingaben. Referenzeingaben liefern Ziele und Zeugen
und zählen nicht zur primären SET-Population. Reader und Validator müssen mit
derselben unveränderlichen Schemainstanz geplant sein.
