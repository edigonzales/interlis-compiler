# Transferdaten

`interlis-transfer` projiziert einen unveränderlichen `CompiledSchema` in einen
`TransferPlan`. `interlis-xtf` bietet objektweise Reader und
Writer für die jeweiligen FULL-Profile. Die Laufzeitclosure eines XML-Adapters
enthält nur das Modell, den Transferkern und den Adapter sowie JDK-Module.
Die [Java-SDK-Anleitung](../usage/sdk.md) beschreibt den Einstieg in Compiler
und Transfer.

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

## Validierung

Die [lokale und datensatzweite Validierung](https://github.com/edigonzales/interlis-validator/blob/main/docs/contracts/transfer-and-validation.md)
sowie [Funktionen und Referenzdaten](https://github.com/edigonzales/interlis-validator/blob/main/docs/usage/sdk.md) gehören zum separaten Validator.

## XML-Adapter für portable Hosts

Die bestehenden Aufrufe von `XtfHeaderProbe.inspect`, `Xtf23Reader` und
`Xtf24Reader` verwenden weiterhin die geschützte JDK-Implementierung.
Zusätzliche Überladungen akzeptieren als letztes Argument einen
`guru.interlis.xtf.XtfXmlParser`. Der Adapter ist vertrauenswürdiger
Hostcode und erhält ausschliesslich den geliehenen, auf Abbruch und
Lesebudget geprüften Eingabestrom. Er liefert bei jedem Aufruf einen
neuen Cursor am Dokumentanfang. Für den vollständigen Import ist die
Quelle nach der Headerprüfung erneut ab Byte null zu öffnen.

Der Adapter muss XML-Wohlgeformtheit, Namensräume, UTF-8, Tiefen- und
Namensgrenzen sowie die Attributgrenze gewährleisten. DTDs und externe
Entitäten sind untersagt. Fehlerpositionen sind einsbasiert, unbekannte
Positionen bleiben bei -1. `XtfXmlParser.LimitExceeded` unterscheidet
Strukturgrenzen von Syntaxfehlern. Ein- und Ausgabefehler des geliehenen
Stroms bleiben als verschachtelte Ausnahme erhalten. Das SDK verantwortet
die Prüfung des XTF-Protokolls und die Dekodierung anhand des Plans.

Die Java-SDK-API 0.23 wird additiv erweitert. Das Modul exportiert die
Abhängigkeit auf java.xml transitiv wegen der öffentlichen Cursor-Typen.
Bestehende Signaturen, Transferereignisse und die Profile bleiben kompatibel.
