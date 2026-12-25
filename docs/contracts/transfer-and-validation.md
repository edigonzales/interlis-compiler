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

Das Modul `guru.interlis.xtf` exportiert `guru.interlis.xtf`,
`guru.interlis.xtf23` und `guru.interlis.xtf24` und macht den Transferkern
transitiv lesbar. Der Compiler wird zum Erstellen des Schemas benötigt.

Vor der Planung kann `guru.interlis.xtf.XtfHeaderProbe` die Kodierung und
die geordneten Modellnamen aus XTF 2.3 oder 2.4 lesen, bei XTF 2.3 auch
deren Versionsangaben. Die Abfrage endet nach der Modellliste, sperrt DTD
und externe Entities und begrenzt die Modellanzahl, Namenslänge und
Parserzugriffe. Der Stream bleibt offen und wird für den vollständigen
Reader neu geöffnet. Die Vorabfrage ersetzt die Wire- und Planprüfungen des
Readers nicht. `Xtf24Reader.readModelNames` bleibt für eine bekannte
XTF-2.4-Kodierung verfügbar.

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
führt im vorliegenden Profil zu `Unsupported` mit Merkmal `VIEW`, wenn sie
Teil des Transferumfangs ist.

`TransferPlanner.plan(schema, names, roots)` projiziert explizit ausgewählte
Transferwurzeln mit ihren Importen und Übersetzungsoriginalen in Schemareihenfolge.
`TransferPlan.rootModels()` liefert die gewählten Wurzeln. Das vollständige
geprüfte Schema bleibt erhalten. Die bisherigen Überladungen projizieren
weiterhin die gesamte geprüfte Closure. Die fünfte Eingabe von
`ValidationPlanner.plan(transfer, profile, bindings, primaryModels, validationModels)`
aktiviert im Profil `DATASET` die virtuellen Views in den `VIEW TOPIC`s dieser
zusätzlichen Modelle. Die primäre Subjektauswahl bleibt davon unabhängig.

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

Bei `INTERLIS.elementCount` zählt jedes Vorkommen in einer Struktur-BAG
oder -LIST, einschliesslich Duplikaten. Ein vollständiger Besitzer ohne
Einträge eines optionalen Sammlungsattributs liefert die Anzahl null.
Dies gilt auch für über `ALL OF` übernommene Attribute. Bei `INCOMPLETE`
am Objekt oder Basket bleibt die Anzahl eines ausgelassenen Attributs
offen (`MISSING_RUNTIME_CONTEXT`). Ausschlaggebend ist die Vollständigkeit
des jeweiligen Besitzers. Fehlende Referenzziele, blockierte Werte und
undefinierte Pfadpräfixe behalten ihren Status. Die
[Normentscheidung](norm-decisions.md#leere-struktursammlungen-zählen)
ändert weder die Transferwerte noch die öffentliche Java-API 0.23.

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

## Java-Funktionen

`FunctionRegistry` gehört zu genau einem geprüften Schema. Die Registrierung
gleicht den qualifizierten Deklarationsnamen, die Modellversion, die
aliasaufgelösten `TypeKind`s in Parameterreihenfolge und den Ergebnistyp ab.
Fehlende, mehrdeutige, vordefinierte oder doppelt belegte Deklarationen
sowie falsche Typfamilien und Versionen sind Konfigurationsfehler. Für weitere
Einschränkungen kann der Provider die Deklaration in `registry.schema()` prüfen.
`bindings()` erstellt einen unveränderlichen Stand. `ValidationPlan.bindings()`
enthält die vollständigen Signaturen sowie Implementierungs-ID und -Version.
`missingFunctions(constraint)` nennt fehlende externe Funktionen der Regel,
einschliesslich verschachtelter Aufrufe, Selektion und abgeleiteter Attribute.

`ValidationFunction.prepare(schema, call)` erhält beim Planen einmal pro
ausführbarer Aufrufstelle die typisierten Ausdrücke und Pfadbindungen. Die
vorbereitete Funktion muss nebenläufig verwendbar sein und darf keine
Sitzungsdaten halten. Die Voreinstellung verwendet die registrierte Funktion
direkt. Der Validator ruft `evaluate` synchron mit unveränderlichen Werten in
Signaturreihenfolge auf. `TransferValue.Undefined.INSTANCE` ist ein fachlicher
Wert, sofern die Signatur ihn zulässt. Ein falscher Rückgabewert oder eine
Ausnahme der Implementierung ist ein technischer Fehler. Abbruch bleibt
über den übergebenen Token und `context.checkpoint()` kooperativ möglich.

`FunctionContext` gilt nur während des Aufrufs. Er bietet Lesezugriff auf
Parameter, Datenherkunft, die optionale Geometrieengine und effektive
Attribute. Verwende `attribute(object, symbol)` auch für berechnete Werte
einer virtuellen Zeile. Eine Funktion, die den Lieferbestand benötigt,
deklariert bereits vor `prepare` den Bedarf mit `requiresDataset()`.
`forEachObject(type, visitor)` besucht die gelieferten Objekte dieses Typs
und seiner Untertypen einschliesslich der Referenzdaten. Eine offene
Population lässt die betroffene Regel offen. Ein gelieferter leerer
Basket belegt eine leere Population. Ein Modellimport oder ein Header
allein genügt dafür nicht.

Nur wenn `requiresDataset()` und `deterministic()` beide wahr sind, darf
der Plan identische Aufrufe mit konstanten Argumenten zusammenfassen.
Konstant sind hier Literale, Klassen- und Attributkonstanten sowie bereits
als konstant erkannte Aufrufe. Die Implementierung darf sich dann weder
auf die aktuelle Zeile noch auf die Aufrufreihenfolge stützen.
`context.prepareArgument(index, qualifier, type, factory)` teilt beispielsweise
einen räumlichen Index für dieselbe konstante Flächenauswahl und dasselbe
Geometrieattribut. Bei dynamischen Argumenten wird die Vorbereitung bei
jedem Aufruf ausgeführt. Alle Ergebnisse verbleiben in der aktuellen
Datensatzsitzung. `context.unsupported()` lässt eine fachlich nicht
unterstützte Auswertung offen.

`ValidationFunction.WithObjectSets` erhält über `evaluateSets` die
`FunctionArguments` in Signaturreihenfolge. Eine Position enthält entweder
eine gebundene Objektmenge oder einen Wert. Neben `ALL` kann auch
das aktuelle Einzelobjekt `THIS` an einem Parameter `OBJECTS OF` eine
Menge bilden. Dabei wird genau der ursprüngliche Kontext besucht. `forEachObject(index, visitor)`
übergibt für jede Zeile einen synchron gültigen `FunctionContext`. Dessen
`attribute(symbol)` wertet auch abgeleitete Attribute aus. Die Herkunft bleibt
über `location()` zugänglich. Die Menge selbst erhält keine TID. Einfache
Wertfunktionen ohne Mengenzugriff lassen Aufrufe mit `ALL` offen.

Die Java-API bleibt bei `0.23`. Planungsüberladungen, Provider, Registry
und Kontextabfragen sind additiv. Die neuen Methoden von `ValidationFunction`
und `GeometryEngine` haben Standardimplementierungen. Das gilt auch für
`prepareLines`, das bei einer Engine ohne Segmentindex `Optional.empty()`
liefert. Bestehende Lambdas,
direkte `FunctionBinding`s und Geometrieengines bleiben verwendbar.

### Text, Math und Elements

Die Provider gehören zu `interlis-validation-functions`. Sie binden nur
die folgenden Modellstände und verwenden dieselben Verträge wie Plugins.

- `Text_V2` vom 2023-05-25 verwendet für `substring` nullbasierte UTF-16-Indizes
  und ein exklusives Ende. Ein undefiniertes Ende reicht bis zum Textende.
  Ungültige Grenzen und nicht ganzzahlige Indizes ergeben `UNDEFINED`.
  `matches` prüft den ganzen Text mit Java Pattern. Literale Muster werden
  im Plan kompiliert. Muster über 1 024 UTF-16-Einheiten oder Syntaxfehler
  lassen die Regel offen. Zeichenabfragen belasten das Besuchsbudget.
- `Math_V2_1` vom 2025-05-05 verwendet exakte Dezimalwerte für `toNumeric`,
  `add`, `mod` und `sum`. Modulo liefert einen nichtnegativen Rest. Ein
  Nullteiler oder nicht numerischer Text ergibt `UNDEFINED`. Die bestehenden
  Zahlenlimits bleiben wirksam. Die Summe berücksichtigt alle definierten
  Vorkommen, auch gleiche Werte. Ohne Summanden ist sie undefiniert.
- `Elements_V1_0` in Version `20251015` und `20251015-projection.1` unterstützt
  `valuesN`, `valuesOfPath`, `existsInList`, `existsInListN`, `coalesceN`,
  `concat` und `valuesOfPathAnyStructure`. Numerische Listenliterale werden
  beim Planen in Dezimalwerte zerlegt. Numerische Mitgliedschaft vergleicht
  den Wert unabhängig von Nachkommastellen. Textpfade liefern die definierten
  Texte als BAG und bei leerem Ergebnis `UNDEFINED`. Ein statisch zulässiges
  LIST-Argument bleibt bei Übergabe an BAG geordnet. Die Rückgabeprüfung
  verlangt weiterhin die deklarierte Sammlungsart. Der Ersatzwert greift
  ausschliesslich bei fachlichem `UNDEFINED`. Die Verkettung erhält Duplikate
  und übernimmt bei einem undefinierten Argument das andere. Die Projektion
  sammelt definierte Strukturwerte und ergibt ohne Treffer `UNDEFINED`.
  Die lokale Version gibt eine deklarierte Struktur mit einem Koordinatenfeld
  zurück. Die Laufzeit liest Typ und Feld aus dem Schema. Die Originalfassung
  erlaubt keine rohen Koordinaten als Strukturelemente.

`FunctionPath.bind` bindet effektive Attribute und einen optionalen
Rollenübergang einer binären Assoziation an denselben Schema-Snapshot.
Nach einem Rollenübergang darf der Pfad eine Struktursammlung und ein
Attribut ihrer Elemente auswählen. Projektionen werden pro Zielobjekt,
Sammlung und Blattattribut während der Sitzung wiederverwendet.
`sum` und die Projektion parsen dazu literale Textpfade wie
`THIS->items->amount` in der Planung. Einfache Projektionen beginnen beim
ursprünglichen Basisobjekt. Dynamische Pfade, Indizes und mehrdeutige
Rollen bleiben ungeprüft. `FunctionContext.forEachValue` liest über
den Beziehungsindex. Ungeordnete Rollen der Kardinalität 0..* werden
direkt mit einem Cursor durchlaufen. Unvollständige Daten, offene
Populationen und nicht auflösbare Beziehungen ergeben keine Nullsumme.
`FunctionContext.sessionValue` teilt einen Wert je Schlüssel und Java-Typ
über Funktionen mit `requiresDataset()` hinweg. Die Auswertung schliesst
übernommene `AutoCloseable`-Werte auch bei Fehlern und Abbruch. Schlüssel
müssen stabil sein und Anbieter sowie Konfiguration unterscheiden.
Die räumliche Suche merkt sich pro Auswahl die letzten 4096 Koordinaten
mit höchstens einem Treffer. Mehrfachtreffer werden erneut ermittelt.
Die API-Erweiterung ist additiv und lässt die SDK-Version 0.23 unverändert.

### ObjectPool und Geometriedienste

Der [ObjectPool-Provider](../usage/sdk.md#mitgelieferte-funktionsbibliothek)
verwendet dieselbe API wie externe Funktionen. `allObjects` sammelt
über `population(type)` die gelieferten Objekte einer Klasse mit Unterklassen
und Referenzdaten. Das `BAG` und der Zugriff auf die ursprünglichen Vorkommen
bleiben auch bei dateibasiertem Hauptspeicher im Arbeitsspeicher der Sitzung.
`filter` nutzt den INTERLIS-2.4-Fragmentparser für `Attribut == #Enumwert`,
`Attribut <> #Enumwert`, `DEFINED`, `NOT` und `AND`. Ein vorangestelltes
`THIS->` ist zulässig. Literalfilter werden bei der Planung geparst. Die
Bindung pro vorkommendem Typ prüft Aufzählungen, direkte Attribute und
eindeutige, einwertige Rollenpfade binärer Assoziationen. `requiresRelations()`
fordert die Beziehungsindizes an. `definedRoles` prüft die Zielidentitäten
und Vollständigkeit über Objektköpfe. Fehlende optionale Rollen sind
undefiniert. Nicht auflösbare Ziele verhindern eine abschliessende Auswahl.
Direkte numerische Gleichheit mit einer einheitenlosen Konstante wird
exakt geprüft. Ein literaler Filter kann mehrere Gleichheiten
`Feld == {Aussenfeld}` als eigene Terme einer AND-Verknüpfung enthalten.
Zusammen bilden sie einen geordneten, typisierten Schlüssel. Text bleibt
unverändert und der Vergleich unterscheidet Gross- und Kleinschreibung. Beide Felder sind
direkte Text- oder Zahlenattribute. Das Aussenfeld stammt aus der aktuellen
Zeile einer einfachen Projektion oder dem aktuellen Objekt. Ein undefiniertes
Aussenfeld ergibt UNDEFINED. Alle übrigen Terme bilden die statische Auswahl.
Für einen konstanten Quellbestand entsteht pro Sitzung ein Hashindex mit
allen Vorkommen je Schlüssel. Zahlen vergleichen den exakten Wert ohne
nachgestellte Nullen. `dependsOnCurrentRow()` verhindert die Wiederverwendung
des Gesamtergebnisses. Virtuelle Views als Quelle für `allObjects` bleiben offen.

`ValidationFunction.ClassPopulation` kennzeichnet den vollständigen Bestand
zu einem Klassenliteral. Eine Funktion mit `WithObjectSets` kann für einzelne
Argumente `acceptsPopulation` aktivieren. Dann besucht sie die Quellobjekte
über den Datensatzcursor. Materialisierte BAGs bleiben für andere Aufrufe
verfügbar. `FunctionArguments.coveringObjects` indiziert im ersten Durchlauf
Objekt-Handles und XY-Hüllrechtecke. Die JTS-Engine berücksichtigt bei Bögen
im Aussenring das gesamte Objekt als Kandidat. Die exakte Prüfung umfasst
auch den Rand. Die letzten 32 vorbereiteten Geometrien bleiben je Auswahl
im Speicher. Getroffene Objekte behalten ihre Herkunft für die anschliessende
Navigation. `uniqueReference` verlangt genau ein kompatibles Objekt aus
dieser Sitzung und behält bei temporären IDs die Eingabedatei bei.
Leere Treffer führen zu MISSING_RUNTIME_CONTEXT, Mehrfachtreffer zu
UNSUPPORTED_VALUE. Die zusätzlichen Methoden und optionalen Dienste
erhalten die bestehenden Aufrufe der SDK-Version 0.23.

An den Plan gebundene Modellparameter gelten für `prepareArgument` als
konstante Eingaben. Die vorbereiteten Ergebnisse bleiben auf die jeweilige
Datensatzsitzung beschränkt. Dieser Vertrag ergänzt die SDK-Version 0.23
kompatibel. Die öffentlichen Java-Signaturen bleiben gleich.

Die [DMAV-Topologiefunktionen](https://github.com/edigonzales/dmav-validation/blob/main/docs/topologie.md)
nutzen die öffentlichen Geometriedienste als externes Plugin.

`GeometryEngine.prepareLines` bereitet vollständige zweidimensionale
Referenzlinien und einzelne Aussen- und Innenringe vor. Das optionale
`LineIndex`-Ergebnis gilt innerhalb einer Sitzung. Die JTS-Engine prüft
zuerst die exakte, richtungsunabhängige Segmentzugehörigkeit. Für
`coversWithTolerance` bildet sie die Schnittmenge der zutreffenden
Referenzen. Erst wenn kein exakter gemeinsamer Treffer besteht, wird
ein räumlicher Endpunktindex aufgebaut. Der zweite Durchgang umfasst
auch Segmente mit exakten Treffern. Nur so bleibt eine andere gemeinsame
Referenz innerhalb der Toleranz auffindbar. Bei `covers` genügt die
exakte Zugehörigkeit jedes Segments zu irgendeiner Referenz.
[Vergleichsregeln und Grenzwerte](norm-decisions.md#punkt--und-grenzvergleiche-in-dmav)
gelten für beide Topologieversionen. Fehlende oder numerisch unentscheidbare
Geometrieauswertungen ergeben keine fachliche Verletzung.

`GeometryEngine.prepareSurfaceUnion`
bereitet vollständige zweidimensionale Flächen vor. Für dieselbe konstante
Auswahl und dasselbe Attribut teilen die Regeln eine Vorbereitung je Sitzung.
Die JTS-Engine validiert die Originalringe, prüft die Ausdehnungen und
vereinigt die Flächen räumlich gruppiert. Sie vergleicht die beidseitige
Überdeckung mit der vorgegebenen Distanz in Modellkoordinaten.
Innenringe und getrennte Komponenten bleiben erhalten. Der erste maximale
Sehnenfehler beträgt ein Zwanzigstel der Toleranz. Bei Unsicherheit prüft die
Engine Originalstützpunkte gegen die ursprünglichen Segmente und verfeinert
die Approximation bis zu zweimal um Faktor acht. Numerisch unentscheidbare
Ergebnisse bleiben als `UNSUPPORTED_VALUE` offen. Bei einer belegten Abweichung
kann die Funktion über `evidence` einen räumlichen Nachweis mitgeben.

Die JTS-Engine grenzt mit `prepareSurfaces` räumliche Kandidaten über
einen STRtree ein und prüft die Originalsegmente einschliesslich der
Kreisbögen. Sie verwendet exakte Dezimalvergleiche an Geraden und
Intervallrechnung an Bögen. Unentscheidbare Ergebnisse bleiben offen.

## CSV als Transferadapter

SDK 0.23 wird um ein eigenständiges Modul und zusätzliche Hostmethoden ergänzt.
Die Verträge von TransferReader, TransferPlan, Plugins und Validator bleiben gleich.
`DatasetIndex.resolveSingleFile` löst einen Medientyp wie `text/csv` auf.
Die vorhandene Enum für INI und XTF bleibt unverändert.

`CsvReader` liest eine konkrete Klasse in einem synthetischen FULL-Basket.
Er konsumiert den Stream einmal und liefert die gewöhnlichen Transferereignisse.
Ohne TID-Spalte sind IDs ab `csv1` synthetisch. Die Bindung verwendet die
effektiven Attributtypen und die Modellreihenfolge. `CsvReadPlan` gehört zu
einem bestimmten Transferplan, Dialekt und exakten Header. Es gibt keine
automatische Klassensuche nach Feldanzahl. Spaltennamen sind unabhängig von
Gross- und Kleinschreibung eindeutig. Explizite Zuordnungen müssen vorkommen.
Unbekannte Spalten lassen sich überspringen, bleiben aber den Syntax- und
Grössenprüfungen unterstellt.

TEXT und formatierte Werte bleiben Text. NUMERIC erhält Lexem und Dezimalwert,
BOOLEAN erkennt `true` und `false`, Aufzählungen verwenden punktgetrennte Namen.
Das Null-Literal lässt den Wert aus. Unlesbare Skalare werden zu
`TransferValue.Invalid` mit Position. Der Reader prüft weder Wertebereiche
noch Pflichtattribute oder Referenzexistenz. Strukturen, Geometrien und
Rollen sind keine unterstützten Zielspalten. Eine falsche Feldanzahl,
fehlerhafte Quotierung oder fehlerhafte Zeichenkodierung bricht den Transfer ab.
Die Standardgrenzen sind 1 Mi Zeichen pro Feld, 8 Mi Zeichen pro Satz
(in UTF-16-Einheiten), 8192 Spalten und 10 Millionen Datensätze.

Der [Host](../usage/validator.md#csv-referenzdaten) öffnet lokale Dateien
oder explizit freigegebene HTTP-Ressourcen. `ResourceResolver` publiziert
erst nach erfolgreicher Vorbereitung per atomarem Dateiverschieben.
Eine Sperre und eine erneute Altersprüfung verhindern parallele Downloads
desselben Schlüssels. Das Alter gilt bis einschliesslich TTL. Fehlende oder
abgelaufene Offline-Ressourcen ergeben keine leere Referenzpopulation.
`ReferenceDataResolver.selectSources` unterscheidet lokale XTF-Dateien und
benannte Quellen. Ein Treffer auf eine benannte Quelle zählt als Mapping-Treffer.

## Lokale Referenzdatenauswahl

Die öffentliche JVM-Host-API ergänzt SDK 0.23 kompatibel. Der bestehende
Reader-, Sitzungs- und Pluginvertrag bleibt erhalten. Konfigurationsfehler
erhalten Code 2, fehlende Dateien und Ressourcenfehler Code 3, Abbruch Code 4.
Das lokale `DatasetIdx16`-Verzeichnis ist unabhängig von der Modellauflösung.
Der Host wählt anhand des XTF-2.3-Headers eines der beiden unveränderten
[Modelle](../development/testing.md#datasetidx16). Er bereitet den
unveränderlichen Transferplan mit den gebundenen Klassen und Attributen
beim ersten Zugriff je Modellversion und Klassenlader vor. Nur erfolgreiche
Vorbereitungen werden geteilt. Ohne Katalog entsteht kein Plan.
Der Header wird zur Versionswahl vorausgelesen. Ein eigener `Xtf23Reader`
pro Datei dekodiert anschliessend den gesamten FULL-Transfer einschliesslich
Header. Die Objekte werden im Durchlauf ausgewertet. Nur
`DataIndex.DatasetMetadata` liefert Einträge. Die ebenfalls übertragbare
Klasse `DataIndex.Metadata` beschreibt den Katalog selbst.
Der Index prüft die zur Auflösung benötigten Werte und führt keine
vollständige fachliche Validierung aller Katalogattribute aus.
Kennungen bezeichnen Datensätze oder publizierte Basket-IDs. Der aktuelle
Stand ergibt sich aus einer eindeutigen `precursorVersion`-Kette.
Für eine INI wird eine Datei und für XTF eine Darstellung mit allen Teilen
in deklarierter Reihenfolge erwartet. Pfade müssen auch nach Auflösung von
symbolischen Links im Repository liegen. DTD und externe Entitäten bleiben
gesperrt. Ein Index umfasst höchstens 32 MiB, ein Mapping 16 MiB und eine INI
1 MiB. Die INI-Auflösung erlaubt 32 Ebenen, 256 Dateien und insgesamt 8 MiB.

Der Host prüft die Mapping-Transfers mit einem eigenen Schema für
`IliVRefData_V1_0` (2025-10-01). Das gemeinsame Fachschema umfasst die
Primärmodelle, explizite Referenzmodelle, direkte Referenzheader und
Prüfmodelle. Importierte Modelle mit Datentopics sind für nachträglich
ausgewählte Referenzen verfügbar. Zusätzliche unbenutzte XTF-2.4-Headernamen
bei später Auswahl bleiben über `Xtf24Reader.headerModelNames()` erhalten.
Der Standardreader verlangt weiterhin auflösbare Namen. Der Host aktiviert
`allowAdditionalHeaderModels()` vor dem ersten Ereignis bei expliziter
Primärwahl oder Referenzeingaben. Eine tatsächlich benötigte fehlende Wurzel erfordert
`--ref-model`. Es gibt keine Neukompilation während der Sitzung.

Nach der Headerprüfung durchläuft der Reader jeden Primärtransfer einmal.
Nur ausgewählte `StartBasket`-Ereignisse liefern Topics, einschliesslich
zusätzlicher Topics und leerer Baskets. Die erste Beobachtung bestimmt
die Reihenfolge. Der Host vereinigt die aktiven Treffer aus allen Mappings
und entfernt identische reale Dateipfade. Primärdateien haben Vorrang.
Referenzdateien gelangen als `InputRole.REFERENCE` vor `finish` in dieselbe
Sitzung und lösen keine weitere Auswahl aus.

Bei konfiguriertem Mapping und keinem aktiven Treffer bricht der Host vor
`finish` mit Code 5 ab. Frühere lokale Diagnosen und Zähler bleiben intern.
Die CLI verwirft vorläufige Logdateien und meldet den fehlenden Treffer.
Der synchrone SDK-Empfänger bleibt ein Ausgabekanal für vorläufige Ereignisse.
Ein Host mit Mapping veröffentlicht dessen Befunde erst nach erfolgreicher
Auswahl. Bei mindestens einem Treffer gelten die normalen Abschlussregeln
einschliesslich des Vorrangs nachgewiesener Fehler.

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
`UNIQUE`-Regeln benötigt werden. Bei einfachen Projektionen ermittelt der
Plan zusätzlich Felder für Selektion, berechnete Attribute, Schlüssel,
Bedingungen und Geometrieprüfungen. Er verfolgt auch Argumente von
Java-Aufrufen. Bei Zugriff auf ganze Objekte, unbekannten Abhängigkeiten
oder offenen Datenanforderungen bleibt die volle Nutzlast erhalten.
Pfade in lokale Strukturen behalten das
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
Klassenregeln mit `SET` können kontextgebundenes und explizites `ALL` zählen.
Auf direkten Klassenprojektionen wertet die Session globale SET-Regeln einmal
je View aus. Sie übernimmt die Primärzeilen nach View-Selektion und `WHERE`
als implizites `ALL` und hält dafür nur die Objektkennungen. Ein vollständiger
leerer Basket erlaubt eine leere Menge. Bei fehlender Primärpopulation,
partiellem Bestand oder blockierter Auswahl bleibt die Prüfung offen.
Bei `areAreas(ALL, UNDEFINED, >>Geometrie)` liefert ein wiederholt
öffnender Cursor die direkt gebundene Flächenableitung der ausgewählten
Projektionszeilen mit ihren ursprünglichen Basket- und Objektbezügen.
Die JTS-Engine hält für einen Vergleich vorbereitete Ringindizes mit
insgesamt höchstens 65 536 Segmenten zur Wiederverwendung vor. Grössere
Flächen bleiben prüfbar. Der Grenzwert begrenzt nur diesen Cache.
Basketweite SET-Regeln, explizite Objektmengen und andere View-Formen sind
für diese View-Prüfung noch offen. Die Coverage zählt die Mengenprüfung
einmal. `category = warning` ergibt bei einer falschen SET-Bedingung eine
Warnung für die Menge und bei einem falschen MANDATORY CONSTRAINT eine
Warnung für das betroffene Objekt. Auch Dubletten einer View-UNIQUE-Regel
mit dieser Kategorie ergeben eine Warnung. Sie zählt als Diagnose und
erhöht die Fehlerzahl nicht.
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

Bei einer Strukturinspektion (`INSPECTION OF`) zählt jede gelieferte
Struktur einzeln, auch bei identischen Werten. Leere Sammlungen liefern
keine Zeilen. Eine verletzte `MANDATORY CONSTRAINT` der Sicht verweist
auf das Besitzerobjekt mit BID und TID. `DataLocation.path()` enthält die
Attributschritte und die einsbasierten Positionen aller durchlaufenen
Sammlungen. Der Pfad `/Abschnitt[2]/Punktelement[4]` bezeichnet das vierte
Punktelement im zweiten Abschnitt. Bei einem BAG gilt die Position nur
innerhalb des gelesenen Transfers. Sie erlaubt keine Indizierung im Modell.

Geschwister teilen sich den unveränderlichen Elternpfad. Erst wenn eine
Meldung ausgegeben oder als Beispiel gespeichert wird, entsteht die
vollständige Liste der Pfadschritte für die Regelverletzung. Die Prüfung
kann während der Iteration abbrechen. Die vorhandenen Schritte `Slot` und
`Index` reichen aus, die SDK-Version 0.23 bleibt unverändert.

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
