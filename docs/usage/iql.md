# IQL im INTERLIS Object Explorer

IQL fragt eine einzelne importierte Lieferung anhand ihres Transferplans ab.
Die Einstiegsbeispiele verwenden die Modelle
[RelationsDemo](../../testdata/reference/iox/ili24/RelationsDemo.ili)
und [Reference24](../../testdata/reference/iox/ili24/Reference24.ili).
Weitere Beispiele beziehen sich auf DMAV 1.1, das amtliche
Ortschaftenverzeichnis und die Solothurner Gebäudeinformationen.
Die [Java-Anleitung](explorer-sdk.md) zeigt die Ausführung.

## Einstieg

```sql
SELECT TID(i), i.title, i.details.owner
FROM Item i
WHERE i.details.owner IS UNRESOLVED
```

Die letzte Spalte enthält den gelieferten Schlüssel. Ein weiterer Schritt
wie `i.details.owner.title` braucht ein eindeutiges, typkompatibles Ziel.

```sql
SELECT TID(i), d.label, pos
FROM Item i EXPAND i.details AS d AT pos
WHERE d.label = 'first'
```

`EXPAND` erzeugt eine Zeile je Element. `EXISTS` prüft alle Bedingungen
innerhalb der Klammern am selben Element und erhält die Zeilenzahl der
äusseren Abfrage.

```sql
SELECT p.title
FROM Parent p
WHERE EXISTS(p.items AS i WHERE i.title = 'Item with relationships')
```

## Grammatik

Eckige Klammern markieren optionale Teile, geschweifte Klammern Wiederholungen.
Schlüsselwörter sind unabhängig von Gross- und Kleinschreibung.
Modellnamen, Member, Aliase und Parameternamen müssen exakt stimmen.

```text
query       = SELECT [DISTINCT] ("*" | column {"," column})
              FROM [ONLY] path [[AS] name]
              {[LEFT] EXPAND path AS name [AT name]}
              [WHERE predicate]
              [GROUP BY value {"," value}] [HAVING predicate]
              [ORDER BY sort {"," sort}] [LIMIT integer] [";"]
column      = name "." "*" | (value | GEOMETRY "(" path ")") [AS name]
aggregate   = COUNT "(" ("*" | [DISTINCT] value) ")"
              | (MIN | MAX | SUM | AVG) "(" value ")"
sort        = value [ASC | DESC]
value       = term {("+" | "-") term}
term        = path | aggregate | number | ":" name | "(" value ")"
              | ABS "(" value ")" | ROUND "(" value ["," integer] ")"
              | (TID | OID | BID | CLASSNAME | STATE | ENUM_ROOT) "(" path ")"
              | ELEMENT_COUNT "(" path [elementFilter] ")"
              | (ELEMENT_MIN | ELEMENT_MAX | ELEMENT_SUM | ELEMENT_AVG) "(" path ")"
              | (AREA | LENGTH) "(" path ")"
              | DISTANCE "(" path "," POINT "(" x "," y ")" ")"
elementFilter = AS name WHERE predicate
path        = name {"." name}
predicate   = conjunction {OR conjunction}
conjunction = condition {AND condition}
condition   = NOT condition | "(" predicate ")" | operand
              | operand ("=" | "!=" | "<>" | "<" | "<=" | ">" | ">=") operand
              | path IS [NOT] OF [ONLY] path
              | path IS [NOT] (MISSING | UNDEFINED | INVALID | UNRESOLVED | INCOMPATIBLE)
              | value [NOT] IN "(" literal {"," literal} ")"
              | value [NOT] IN ("#" path | ":" name)
              | value [NOT] BETWEEN literal AND literal
              | (CONTAINS | STARTS_WITH) "(" path "," text ")"
              | IS_DUPLICATE "(" path {"," path} ")"
              | EXISTS "(" path [elementFilter] ")"
              | (INTERSECTS | WITHIN | DISJOINT) "(" path "," spatialTarget ")"
              | WITHIN_DISTANCE "(" path "," POINT "(" x "," y ")" "," radius ")"
spatialTarget = path | BOX "(" x1 "," y1 "," x2 "," y2 ")"
operand     = value | literal
literal     = text | number | TRUE | FALSE | "#" path | ":" name
```

Gruppenaggregate sind nur in SELECT und HAVING zulässig und können
arithmetisch kombiniert werden. Sie dürfen keine weiteren Gruppenaggregate
enthalten. Zahlen und Parameter sind innerhalb von Rechenausdrücken
zulässig. Ein einzelnes Literal ist keine Ergebnisspalte.

Ein allein stehender Operand muss boolesch sein. Einfache Hochkommas
begrenzen Text, zwei Hochkommas ergeben eines. Zahlen verwenden den
Dezimalpunkt und optional einen Exponenten mit `e` oder `E`.
`--` und `/* … */` leiten Kommentare ein. Parameter stehen auch anstelle
von Text- und Zahlenliteralen in Funktionen. Namen und LIMIT sind statisch.
LIMIT ist ganzzahlig von 0 bis 2’147’483’647. Pro Abfrage gelten maximal
32’768 UTF-16-Codeeinheiten, 1’024 Tokens, 16 Pfadsegmente und 16
Verschachtelungsebenen in Bedingungen und Rechenausdrücken. Pro Ebene
sind höchstens 16 aufeinanderfolgende Additionen oder Subtraktionen zulässig.

## Quellen, Identität und Reihenfolge

- Die Quelle ist eine Klasse oder Assoziation. Bei mehrdeutigen Kurznamen
  verwende den deklarierten Pfad wie `RelationsDemo.Data.Item`.
  `FROM Item` schliesst Unterklassen ein. `FROM ONLY Item` beschränkt die
  Quelle auf genau diese Deklaration.
- `CLASSNAME(i)` liefert den qualifizierten konkreten Typ. `TID(i)`,
  `OID(i)` und `BID(i)` lesen Objekt- und Basketidentitäten. Eingebettete
  Links erhalten keine erfundene TID oder OID.
- Ohne Alias gilt der letzte Teil des Quellnamens. `SELECT *` folgt der
  effektiven Reihenfolge der übertragbaren Slots. Einzelne Strukturen und
  Referenzen lassen sich direkt über Punkte verfolgen.
- `ELEMENT_COUNT(path)` zählt je Besitzer die LIST- oder BAG-Einträge oder die
  navigierbaren Vorkommen einer mehrwertigen Rolle wie bei `EXPAND`.
  Ein fehlendes Feld oder kein erreichbares Ziel ergibt 0. Eine explizit
  undefinierte oder fehlerhafte Sammlung ergibt NULL. Einwertige Rollen
  und einzelne Rollenenden eines Assoziationsobjekts sind keine Sammlungen.
  LIST-Positionen beginnen bei 1. Ein BAG erhält Duplikate
  und erlaubt kein AT. Jedes weitere EXPAND beginnt beim vorherigen Alias.
- Eine Rollenprojektion auf einem **Link** liefert den Schlüssel des
  Teilnehmers, auch bei einer n:m-Beziehung. Beim impliziten Ende verwendet
  sie die Objektidentität des Trägers. `SELECT subject, reviewer FROM Review`
  fragt so beide Enden ab. Eine mehrwertige Rolle auf einem **Teilnehmer**
  zählt die navigierbaren Linkvorkommen. EXPAND und EXISTS verwenden dieselben
  eindeutigen, typkompatiblen Ziele. Mehrere Links zum selben Ziel bleiben
  mehrere Vorkommen. Unerreichbare Enden untersucht man an der Assoziation.
- AT an einer geordneten Rolle liefert die übertragene Position.
  Tests wie `WHERE pos IS INVALID` erkennen fehlerhafte Positionsangaben. Die
  Standardsortierung innerhalb des Besitzers berücksichtigt diese vor
  Zielposition und Link-ID. Für ungeordnete Rollen gilt die Zielposition
  mit Link-ID als weiterem Schlüssel. Für Objekte gilt die Transferreihenfolge.
  ORDER BY hat Vorrang, Nullwerte kommen in beiden Richtungen zuletzt.
  Ein SELECT-Alias darf als Sortierschlüssel dienen.

`alias.*` wählt alle übertragbaren Slots des Alias in effektiver Reihenfolge.
Die Kurzform lässt sich mit anderen Spalten kombinieren. Auch hier erscheint
bei Geometrien eine Zusammenfassung. Identitätsfunktionen auf einwertigen
Rollen oder Referenzen liefern die Identität des aufgelösten Zielobjekts.
Ohne erreichbares Ziel ergibt sich NULL. Der direkt selektierte Schlüssel
bleibt wie geliefert.

```sql
SELECT TID(l), TID(l.Grundstueck), l.* FROM Liegenschaft l
```

`LEFT EXPAND` erhält Besitzer ohne erreichbare Elemente mit einer Zeile.
Elementspalten und Position sind dann NULL, der Besitzer bleibt inspizierbar.
Filter in WHERE werden nach der Erweiterung ausgewertet.

```sql
SELECT g.EGID, e.* FROM Gebaeude g LEFT EXPAND g.Gebaeudeeingang AS e
```

Die folgende DMAV-Abfrage ergibt eine Zeile je Grundstück mit mehreren
Liegenschaften. `COUNT(*)` würde dagegen die Ergebniszeilen zählen.

```sql
SELECT g.Nummer, ELEMENT_COUNT(g.Liegenschaft) AS Anzahl
FROM Grundstueck g
WHERE ELEMENT_COUNT(g.Liegenschaft) > 1
ORDER BY Anzahl DESC
```

`EXISTS(path)` prüft, ob mindestens ein Element erreichbar ist. Ohne
Elemente ist das Ergebnis FALSE, auch bei einem fehlenden Feld. Für die
Unterscheidung von fehlenden, undefinierten und fehlerhaften Sammlungen
stehen die Zustandstests zur Verfügung. Der optionale Filter berücksichtigt
nur Elemente, für die seine gesamte Bedingung TRUE ergibt. Sein Alias
gilt innerhalb der Klammern. Die äussere Zeilenzahl bleibt beim Zählen
erhalten. Im Beispiel zählen wir nur Liegenschaften über 1’000 m².

```sql
SELECT g.Nummer,
       ELEMENT_COUNT(g.Liegenschaft AS l WHERE l.Flaechenmass > 1000) AS Anzahl
FROM Grundstueck g
WHERE EXISTS(g.Liegenschaft)
```

### Konkrete Klassen prüfen

`o IS OF Klasse` schliesst Unterklassen ein, `o IS OF ONLY Klasse` trifft
genau die genannte Klasse. Auch einwertige Rollen, Referenzen und Aliase
von Assoziationen sind zulässig. Ohne erreichbares Ziel ist auch
`IS NOT OF` unbekannt. Kurznamen müssen in der zum Pfad passenden
Vererbungshierarchie eindeutig sein. Die Prüfung schränkt die Zeilen ein,
der statische Typ des Pfades bleibt gleich.

```sql
SELECT CLASSNAME(o), COUNT(*)
FROM Hazard_Mapping_LV95_V1_3.hazard_mapping.basic_object o
WHERE o IS OF parameter
GROUP BY CLASSNAME(o)
```

### Aggregate je Besitzer

`ELEMENT_SUM`, `ELEMENT_AVG`, `ELEMENT_MIN` und `ELEMENT_MAX` werten pro
Besitzer genau einen mehrwertigen Schritt aus. Der Pfad kann an einer
skalaren LIST oder BAG enden oder über das Element zu einem Attribut führen.
Die äussere Zeilenzahl bleibt erhalten. Duplikate zählen einzeln.
Typen, Einheiten, Präzision und NULL folgen den entsprechenden Gruppenaggregaten.
Ohne auswertbaren Wert ist das Ergebnis NULL.

```sql
SELECT g.Nummer, g.Gesamtflaechenmass,
       ELEMENT_SUM(g.Liegenschaft.Flaechenmass) AS Berechnet
FROM Grundstueck g
WHERE ELEMENT_COUNT(g.Liegenschaft) > 1
```

## Wertzustände

| Prädikat | Bedeutung am letzten Pfadschritt |
|---|---|
| `IS MISSING` | Der Besitzer existiert und der Slot fehlt. Bei Rollen fehlt ein entsprechender Link. |
| `IS UNDEFINED` | Das Transferfeld ist explizit undefiniert. |
| `IS INVALID` | Darstellungsfehler, ungültige Ordnungsposition, unmögliches Kalenderdatum oder mehrere Enden an einer einwertigen Rolle |
| `IS UNRESOLVED` | Für den Einzelverweis fehlt ein eindeutiger Identitätstreffer im zulässigen Basketkontext. Das funktioniert auch für ANYCLASS. |
| `IS INCOMPATIBLE` | Die Identität ist eindeutig, die Zielklasse passt nicht zum Verweis. |

Ist bereits der Besitzer unerreichbar, ist das Ergebnis des Tests unbekannt,
auch bei IS NOT. Vergleiche mit SQL-NULL sind ebenfalls unbekannt. WHERE
übernimmt nur TRUE. NOT, AND und OR folgen der dreiwertigen SQL-Logik.
Nur Einzelverweise und einzelne Rollenenden erlauben die beiden Zieltests.
Ein fehlender Fremdschlüssel, ein nicht projizierbarer Kreisbogen und ein
Wert ausserhalb eines Modellbereichs haben unterschiedliche Ursachen.
Der Validator entscheidet über fachliche Modellverletzungen.

`STATE(path)` liefert den Zustand eines Attributs, einer Rolle oder einer
Position als Text. Neben den fünf Zuständen der Tabelle gibt es `VALUE` für
vorhandene Werte, `UNKNOWN` für unerreichbare Besitzer und `PROJECTION_ERROR`
für eine gescheiterte Geometrieprojektion. Ein Darstellungsfehler hat
Vorrang vor einem Projektionsfehler. `STATE` bezeichnet den Zustand des
Pfades selbst. Bei einer mehrwertigen Rolle bedeutet `MISSING`, dass
kein Link vorliegt. Ein Link mit fehlerhaftem Ziel lässt sich am
einzelnen Assoziationsobjekt prüfen.

```sql
SELECT STATE(i.details.owner) AS Zustand, COUNT(*) AS Anzahl
FROM Item i
GROUP BY STATE(i.details.owner)
ORDER BY Anzahl DESC
```

Die Textwerte lassen sich auch filtern, etwa mit
`WHERE STATE(i.details.owner) IN ('INCOMPATIBLE', 'UNRESOLVED')`.
Der Ausdruck selbst liefert einen Text auch bei unbekanntem Besitzer.
Das unterscheidet ihn von den dreiwertigen IS-Prädikaten.

## Typen, Gruppen und Genauigkeit

Textsuche ist literal und berücksichtigt die Schreibweise. Für INTERLIS-Daten
des Typs XMLDate gilt das ISO-Kalenderformat wie `'2026-02-28'`.
BETWEEN schliesst beide Grenzen ein und unterstützt Zahlen und Daten.
Boolesche Werte und Aufzählungen unterstützen Gleichheit und Ungleichheit.
Aufzählungswerte wie `#active.today` müssen im gebundenen Typ vorkommen.
Zwei Aufzählungstypen müssen vergleichbar sein.

Mit `IN #zweig` wählt man einen ganzen Zweig der effektiven Aufzählung.
IQL berücksichtigt alle gültigen Werte darunter, auch geerbte und ergänzte
Einträge. Ein Blatt trifft sich selbst. Bei `ALL OF` zählt auch der
Knoten selbst. `=` und `IN (...)` vergleichen weiterhin einzelne Werte.
Für `IN :zweig` übergibt Java einen `Iql.EnumValue`. Bei fehlendem oder
undefiniertem Wert bleibt auch `NOT IN #zweig` unbekannt.
`ENUM_ROOT` liefert das erste Segment als Text, bei NULL wieder NULL.

```sql
SELECT COUNT(*) FROM Bodenbedeckung WHERE Bodenbedeckungsart IN #befestigt

SELECT ENUM_ROOT(Bodenbedeckungsart) AS Kategorie, COUNT(*) AS Anzahl,
       SUM(AREA(Geometrie)) AS Flaeche
FROM Bodenbedeckung
GROUP BY Kategorie
ORDER BY Flaeche DESC
```

Zahlen werden dezimal und unabhängig vom Modellbereich verglichen,
sortiert und gruppiert. `5.10` und `5.1` sind numerisch gleich. Das
Originallexem bleibt im Store. Die normalisierte Darstellung ist auf
65’536 für die Summe aus Präzision und absoluter Skala begrenzt.
Zwei Zahlenattribute brauchen dieselbe Einheit, denselben Bezugsrahmen
einschliesslich Achse, dieselbe Richtung und Zirkularität. Es gibt keine
automatische Einheitenumrechnung. Literale stehen in der Einheit des Feldes.

```sql
SELECT CLASSNAME(i) AS className, MIN(i.count), MAX(i.count),
       SUM(i.count), AVG(i.count), COUNT(*) AS n
FROM Item i
GROUP BY CLASSNAME(i)
ORDER BY n DESC
```

- GROUP BY fasst die Zeilen nach EXPAND und WHERE zusammen. Werte
  ausserhalb eines Aggregats müssen Gruppenschlüssel oder daraus
  berechnete arithmetische Ausdrücke sein. Identische Pfade dürfen mehrfach ausgewählt werden. DISTINCT
  dedupliziert skalare Projektionen. Gruppierung und DISTINCT unterscheiden
  die Zustände fehlender, undefinierter und ungültiger Werte.
- GROUP BY akzeptiert eindeutige SELECT-Aliase für Gruppenschlüssel.
  Ein gleichnamiger Modellpfad hat hier Vorrang. HAVING filtert nach der
  Gruppierung und akzeptiert Gruppenschlüssel, Aggregate und eindeutige
  SELECT-Aliase. Bei HAVING und ORDER BY hat der Alias Vorrang. Qualifiziere
  einen gleichnamigen Modellpfad mit dem Objektalias. Element- und Raumfilter
  für einzelne Zeilen gehören in WHERE.
- COUNT(*) zählt alle Zeilen. COUNT(value) zählt skalare Projektionen ohne
  SQL-NULL. COUNT(DISTINCT value) zählt deren unterschiedliche Werte,
  beispielsweise `5.1` und `5.10` zusammen nur einmal. Alle drei liefern bei
  leerer Eingabe 0 und lassen sich kombinieren. Mit COUNT(STATE(path))
  zählen auch die als Text dargestellten Fehlerzustände.
- MIN und MAX akzeptieren Zahlen und Daten. SUM und AVG arbeiten auf Zahlen.
  Diese vier Aggregate ignorieren NULL und ergeben bei leerer Eingabe NULL.
  MIN und MAX behalten die exakte Dezimaldarstellung. SUM und AVG verlangen
  DECIMAL(38,18) für die Operanden und die Summe. Zu hohe Genauigkeit
  oder Überlauf führen zur Diagnose PRECISION. AVG rundet auf 18
  Nachkommastellen, bei halbem Abstand von null weg. Die Einheit bleibt erhalten.
  Für eine einzelne Aggregatzeile entfällt ORDER BY.

Das folgende Beispiel liefert pro Gemeinde mit über 1’000 Gebäuden die
Anzahl Gebäude und die Anzahl unterschiedlicher vorhandener EGID.

```sql
SELECT g.BFS_Nr AS Gemeinde, COUNT(*) AS Anzahl, COUNT(DISTINCT g.EGID) AS Kennungen
FROM Gebaeude g
GROUP BY Gemeinde
HAVING Anzahl > 1000
ORDER BY Anzahl DESC
```

### Doppelte Schlüssel finden

```sql
SELECT TID(g), g.* FROM Grundstueck g WHERE IS_DUPLICATE(g.EGRID)
SELECT g.* FROM Grundstueck g WHERE IS_DUPLICATE(g.NBIdent, g.Nummer)
```

`IS_DUPLICATE` prüft die Kombination der skalaren Pfade über alle
Vorkommen der FROM-Quelle inklusive Unterklassen, ausser bei FROM ONLY.
Jedes Vorkommen eines doppelten Schlüssels trifft zu. Weitere WHERE-Filter,
EXPAND und LIMIT ändern die Vergleichsmenge nicht. Der Test steht im
äusseren WHERE und verwendet ausschliesslich Pfade der FROM-Quelle.
Fehlt ein Schlüsselteil (SQL-NULL), ist das Ergebnis unbekannt, auch unter
NOT. Zahlen werden wie beim Gruppieren nach ihrem Dezimalwert verglichen.
Die Prüfung dient der Inspektion und ersetzt keine UNIQUE-Validierung.

### Rechnen mit Einheiten

Addition und Subtraktion werden von links nach rechts ausgewertet.
Klammern ändern die Reihenfolge. Die Operanden brauchen kompatible
Einheiten wie beim Vergleich. Zahlenliterale und Zahlenparameter stehen
in der Einheit des anderen Operanden. `ABS` berechnet den Betrag.
`ROUND(x)` rundet auf ganze Zahlen, `ROUND(x, n)` auf n Nachkommastellen
(−19 bis 18, negative Stellen links vom Dezimalpunkt). Bei halbem Abstand
wird von null weg gerundet. Die Rechenoperationen behalten die Einheit,
geben NULL für fehlende Operanden zurück und verwenden DECIMAL(38,18).
Wie bei SUM führt eine Überschreitung zur Diagnose PRECISION.

## Räumliche Abfragen

Eine explizite Geometriespalte oder GEOMETRY(path) liefert die native
Projektion. Der Cursor liefert WKB, CRS, Quellpfad und gegebenenfalls
einen Projektionsfehler. Der ursprüngliche Transferwert bleibt verfügbar.
In SELECT * steht eine Zusammenfassung.

INTERSECTS, WITHIN und DISJOINT testen die projizierte Geometrie gegen ein
Rechteck oder eine zweite Geometrie derselben Ergebniszeile. Für
`WITHIN(a, b)` muss a innerhalb von b liegen. Bei BOX müssen die Minima
kleiner als die Maxima sein. Beide Pfade brauchen dasselbe bekannte CRS.
Fehlt einer der beiden Werte, ist der Vergleich auch unter NOT unbekannt.

```sql
SELECT z.ZIP4, z.Locality.LocalityName
FROM ZIP z
WHERE DISJOINT(z.Geometry, z.Locality.Geometry)
```

### Flächen vergleichen

```sql
SELECT TID(l), ABS(AREA(l.Geometrie) - l.Flaechenmass) AS Differenz
FROM Liegenschaft l
WHERE ABS(AREA(l.Geometrie) - l.Flaechenmass) > 1
ORDER BY Differenz DESC
```

### Messen in LV95

```sql
SELECT l.Flaechenmass, AREA(l.Geometrie) AS Berechnet
FROM Liegenschaft l
ORDER BY Berechnet DESC
```

| Funktion | Argument | Ergebnis |
|---|---|---|
| `AREA(path)` | SURFACE, AREA oder deren Mehrfachgeometrie | Fläche in m² |
| `LENGTH(path)` | POLYLINE oder MULTIPOLYLINE | Länge in m |
| `DISTANCE(path, POINT(x, y))` | Geometrie und Punkt | Kürzester Abstand in m |

DuckDB Spatial berechnet die Messwerte planar aus den XY-Koordinaten der
nativen Projektion in LV95 (EPSG:2056). Z bleibt in der Geometrie erhalten.
Kreisbögen können in der Projektion durch Strecken angenähert sein.
Die Messungen sind Gleitkommaberechnungen. IQL überführt die Ergebnisse
für Vergleiche, Gruppierung und Aggregate in DECIMAL(38,18). Fehlende
Geometrien und Abstände zu leeren Geometrien ergeben NULL. Zahlenliterale
stehen in der Einheit des Messwerts. Vergleiche mit Attributen setzen
Meter bzw. Quadratmeter ohne Umrechnung voraus.

Für eine reine Umkreissuche mit eingeschlossener Grenze ist
`WITHIN_DISTANCE` dem Ausdruck `DISTANCE(...) <= radius` vorzuziehen.
DuckDB kann bei der Umkreissuche den räumlichen Index verwenden.

```sql
SELECT g.EGID, DISTANCE(g.Geometrie, POINT(2606000, 1227500)) AS Abstand
FROM Gebaeude g
WHERE WITHIN_DISTANCE(g.Geometrie, POINT(2606000, 1227500), 500)
ORDER BY Abstand
```

WITHIN_DISTANCE verwendet einen Punkt und einen nichtnegativen Abstand in
Metern in LV95 (EPSG:2056). Die Zahlen müssen endlich sein. Es gibt keine
Transformation. Diese Filter benötigen DuckDB Spatial.

Vor dem Filter prüft der Explorer den betroffenen Datenbereich auf
Projektionsfehler und einen einheitlichen bekannten CRS. Räumlich unabhängige
Bedingungen begrenzen diesen Bereich. Gleichartige AND- oder OR-Ketten
werden gemeinsam betrachtet. Zusätzliche Klammern innerhalb einer solchen
Kette ändern das Ergebnis der Vorprüfung nicht.
