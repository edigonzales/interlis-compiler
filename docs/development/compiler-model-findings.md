# Compilerbefunde aus dem Modellvergleich und dem Benutzerhandbuch

Im Modellvergleich vom 14. Dezember 2026 lehnte interlis-java fünf Modelle
ab, die ili2c akzeptierte. Von den 30 abgelehnten Einzelproben aus dem
Benutzerhandbuch akzeptierte ili2c 13 und lehnte 17 ebenfalls ab.

Die Ergebnisse gelten für die jeweils angegebenen Versionen. Für die
fachliche Beurteilung zählen die [Sprachsemantik](../contracts/language-semantics.md)
und die [Normentscheidungen](../contracts/norm-decisions.md). Eine erfolgreiche
Kompilation mit ili2c allein belegt keine Normkonformität.

## Modellvergleich vom 14. Dezember 2026

INTERLIS 2.3, Java 25.0.5, [interlis-java `f13c5d06`][compiler] und
ili2c 5.6.8 (`e6f7ab6`). Die Links führen zu den geprüften Dateien im
SOGIS-Modellrepository (`b3cdd5e`). Die ersten vier Eingaben ergaben
25 Fehlermeldungen, der Nachtrag weitere fünf. Wiederholte Meldungen
stehen jeweils einmal im Originalwortlaut.

| Eingabe | Meldungen | Grund der Ablehnung durch interlis-java |
| --- | ---: | --- |
| [SO_AFU_Bodeneinheiten_20251210.ili][boden] | 1 | Überlappungstoleranz null |
| [SO_AFU_Naturgefahren_20240515.ili][gefahren] | 13 | Objektmengen statt Strukturwerten und fehlendes `CIRCULAR` in `Time` |
| [Naturereigniskataster_MGDM_V1.ili][kataster] | 2 | Formatierte Datumswerte als Textargumente |
| [SO_Nutzungsplanung_20171118_Validierung_20231101.ili][planung] | 9 | Geometrien als Objektmengen |
| Nachtrag · [FPDatenservice_DM.ili][fp] | 5 | Ungültige Achsennummer und Assoziationen ohne eigene OID als Rollenziele |

### SO AFU Bodeneinheiten

In [Zeile 1124][boden] steht `Geometrie : AREA WITH (ARCS,STRAIGHTS) VERTEX GeometryCHLV95_V1.Coord2 WITHOUT OVERLAPS>0;`.
Die angegebene Toleranz ist null. Die Ablehnung entspricht
[Normentscheidung 14](../contracts/norm-decisions.md#decision-14)
zu INTERLIS 2.3 § 2.8.12.2. Eine explizite Toleranz muss positiv sein.

```text
The definition of 'Geometrie' violates a required condition: overlap tolerance must be greater than zero.
```

### SO AFU Naturgefahren

**Zwölf Meldungen im Modell.** In den [Aufrufen von `GeoW_FunctionsExt.Union`][gefahren]
liefert der erste Argumentpfad eine Objektmenge. Ein Beispiel aus Zeile 863 ist
`GeoW_FunctionsExt.Union(Prozessquelle_R->Teilauftrag_R->Abklaerungsperimeter_R, "Geometrie")`.
Die [Signatur von `Union`][union] verlangt `Objects: ANYSTRUCTURE`.
Gemäss [Regel für Strukturwerte](../contracts/language-semantics.md#gebundene-strukturwerte-und-restriktionen)
sind hier einzelne Objekte oder Strukturen zulässig. Zu klären ist, wie die
Signatur und die beabsichtigte Vereinigung mehrerer Flächen zusammenpassen.

Betroffen sind die Zeilen 761, 800, 839, 863, 878, 896, 911, 944, 971, 998,
1025 und 1049, jeweils Spalte 80.

```text
Type 'OBJECT_SET' is not compatible with the required type 'STRUCTURE_VALUE'.
```

**Eine Meldung im importierten Zeitmodell.** In [Time-20200219.ili, Zeile 20][time]
steht `CONTINUOUS SUBDIVISION Minutes: 0 .. 59 [INTERLIS.min];`.
Nur die vorangehenden Stunden tragen `CIRCULAR`. Dieselbe Frage stellt sich
bei den Sekunden im [Handbuchfall 08d](#handbuchfall-08d).

```text
The definition of 'Minutes' violates a required condition: continuous subdivision must be CIRCULAR.
```

### Naturereigniskataster

Das Modell in der Datei heisst `Naturereigniskataster_MGDM_LV95_V1`.
Beide Argumente verwenden [FORMAT-Domains][daten]. Zu klären ist, ob
formatierte Werte als `TEXT` übergeben werden dürfen.

| Zeile | Ausdruck | Typ des ersten Arguments |
| --- | --- | --- |
| [1199][kataster] | `Text.indexOf (BI_DATUM, "T", 0)` | `StorMeDateTime` |
| [1698][len] | `INTERLIS.len (SE_DATUM)` | `StorMeDate` |

[Text.indexOf][indexof] und [INTERLIS.len](../contracts/norm-decisions.md#decision-32)
erwarten `TEXT`. Die bestehende Entscheidung zu `len` behandelt numerische Argumente.

```text
Type 'FORMATTED' is not compatible with the required type 'TEXT'.
```

### SO Nutzungsplanung, Validierung

Die [Validierungsregeln][planung] übergeben `Geometrie` direkt. Die
Funktionen deklarieren dafür `OBJECTS OF ANYCLASS`. Die Beschreibung von
[GetArea][geow] sieht ausdrücklich auch Geometrien mit `UNDEFINED` als
zweitem Argument vor. Offen ist, wie diese Verwendung mit der deklarierten
Signatur vereinbar ist.

| Aufruf | Zeilen |
| --- | --- |
| `GeoW_FunctionsExt.GetArea(Geometrie, UNDEFINED)` | 78, 91, 2339 |
| `GeoW_FunctionsExt.GetLength(Geometrie, UNDEFINED)` | 2027, 2648 |
| [`SO_FunctionsExt.hasRingSelfIntersection(Geometrie)`][so-funktionen] | 82, 95, 2343 |
| [`SO_FunctionsExt.tooFewPointsPolyline(Geometrie)`][so-funktionen] | 2652 |

```text
Type 'GEOMETRY' is not compatible with the required type 'OBJECT_SET'.
```

Beide Compiler erhielten die gleiche, von Windows-1252 nach UTF-8
konvertierte Kopie der Abhängigkeit [SO_Nutzungsplanung_20171118.ili][basisplanung].

### Nachtrag zum FPDatenservice

**Zwei Achsendiagnosen.** [`CHTRF` in Zeile 56][fp] verwendet in Zeile 58
`{SwissEllipsoidalAlt[2]}`. [`SwissEllipsoidalAlt`][hoehe] ist ein Objekt von
`GeoHeight`. Im verwendeten `CoordSys.ili` vom 25. Februar 2026 erbt
`GeoHeight` von `GeoCartesian1D` die Achsenliste `LIST {1} OF LengthAXIS`
(Zeilen 70–74). Die zweite Meldung entsteht bei der Verwendung desselben
Typs in [Zeile 648][fp-geometrie] mit `Geometrie : MANDATORY CHTRF;`.

```text
The definition of 'CHTRF' violates a required condition: reference-system axis is outside the declared axis list.
The definition of 'Geometrie' violates a required condition: reference-system axis is outside the declared axis list.
```

**Drei Rollendiagnosen.** [Zeile 553][realisierung] enthält
`RealisierungAssoc -- {0..*} Realisierung;`. In [Zeilen 605 und 609][lv03]
verweist `RealisierungLV03AVAssoc` auf `RealisierungLV03AV`. Beide Ziele
sind Assoziationen ohne eigene OID. Die Ablehnung entspricht
[Normentscheidung 15](../contracts/norm-decisions.md#decision-15)
zu INTERLIS 2.3 § 2.7.1.

```text
The definition of 'RealisierungAssoc' violates a required condition: association target Realisierung requires its own OID.
The definition of 'RealisierungLV03AVAssoc' violates a required condition: association target RealisierungLV03AV requires its own OID.
```

## Benutzerhandbuch vom 13. Dezember 2026

Die [Prüfmatrix][matrix] dokumentiert Java 25, [interlis-java `ed7a729`][snapshot]
(0.2.0-SNAPSHOT, Build 49) und ili2c 5.6.9 (`bf16026`). Die Modellbeispiele
stammen aus dem Handbuchstand `0ce5fcb`. Die [Einzelproben][proben] isolieren
jeweils eine Frage aus den Modellen oder den Kapiteln. Von 52 Proben je
Sprachversion lehnte interlis-java dieselben 30 in INTERLIS 2.3 und 2.4 ab.
Jede Fallnummer wird einmal gezählt. Die Paragraphen in den Tabellen folgen
den [Handbuchbefunden][befunde] zur Normausgabe INTERLIS 2.4.

### Vollständige Modelle

Bei der [Prüfung der vollständigen Modelle][gesamt] liessen sich
`Ahland.ili` und `Adressen.ili` einzeln kompilieren. Die Prüfungen von
`NatTour.ili` und `IlisTour.ili` mit ihren jeweiligen Importen sowie der
Verbund aller vier Modelle scheiterten in beiden Sprachversionen.
ili2c stoppte jeweils bei [NatTour, Zeile 100][dauer]. Die Erweiterung
`Dauer (EXTENDED): (Saison);` lockert die in [Ahland, Zeile 48][pflicht]
festgelegte Pflicht. Beide Compiler akzeptieren die Kontrollprobe
`01-pflicht` mit `Dauer (EXTENDED): MANDATORY (Saison);`.

interlis-java meldete im Verbund je zehn Fehler. Dazu gehören auch der
[berechnete Betrag in NatTour][betrag] und in IlisTour die
[Stationskoordinaten][stationen], [Vergleiche mit den Linienendpunkten][linie],
[Vererbung von Tarifbereich][tarif] und [Erweiterung der Rolle Bergbahn][rolle].
Die Einzelproben ermöglichen den Vergleich auch dort, wo ili2c die
Prüfung des vollständigen Modells zuvor abbricht.

**Erledigt, Fall 07.** Seit [Korrektur `42f09b1b`][korrektur] bestehen
[`INTERLIS.TIMESYSTEMS` in Ahland][timesystems] und die Einzelprobe bei beiden
Compilern. Der frühere Befund aus Snapshot 43 ist überholt.

### 13 Fälle, die ili2c akzeptiert

| Fall | Ablehnungsgrund bei interlis-java | Einordnung |
| --- | --- | --- |
| `03` | [`AhlandToWGS84`][stationen] erwartet eine 2D-Koordinate und erhält eine 3D-Lage. | Umgang mit der zusätzlichen Achse offen (§§ 3.8.8, 3.13, 3.14). |
| `03-text` | `TEXT` als Koordinatenargument. | Absichtlicher Negativtest zur Typprüfung. |
| `04` | [2D-Endpunkt und 3D-Station][linie] werden mit `==` verglichen. | Bedeutung der Gleichheit bei unterschiedlicher Dimension offen (§ 3.13). |
| `05a-bahn` | [`TarifbereichInGegend`][tarif] erweitert eine an Beziehungen beteiligte Klasse aus `NatTour.Billette` im Bahnthema. | Zulässigkeit der isolierten Klassenvererbung prüfen (§ 3.5.3). |
| `05b-bahn` | Zusätzlich zu 05a fehlt bei der [erweiterten Rolle][rolle] das `EXTERNAL` der [Basisrolle][basisrolle]. | Offen, ob die Eigenschaft ausdrücklich wiederholt werden muss (§ 3.7). |
| `05b-bahn-extern` | Mit `(EXTENDED, EXTERNAL)` bleibt nur die Topic-Diagnose aus 05a. | Die explizite Angabe behebt die Rollendiagnose. |
| `06` | [`Multiply`][betrag] liefert `NUMERIC` für einen konkreten Geldbetrag. | Zuweisung eines abstrakten Ergebnisses offen (§§ 3.6.1, 3.8.5, 3.14). |
| `06-einheit` | Auch `NUMERIC [Taler]` genügt dem Zielbereich nicht. | Beide Compiler akzeptieren `06-konkret` mit dem Zielbereich als Rückgabetyp. |
| `06-len` | `0 .. 100 := INTERLIS.len(Name)` scheitert am Ergebnistyp. | Zuweisung der Textlänge an einen konkreten Bereich offen (§ 3.14). |
| `06-sekunden` | `INTERLIS.convertUnit(Distanz)` soll Meter in Sekunden umrechnen. | Absichtlicher Negativtest. Die Umrechnung in Kilometer gelingt. |
| `08c` | Vor der [Unterteilung in Sekunden][rennen] stehen Minuten mit Nachkommastellen (`0.00 .. 9999.99`). | Die Vorgängereinheit muss ganzzahlig sein (§ 3.6.1). |
| `08d` | `CONTINUOUS SUBDIVISION Sekunden` ohne `CIRCULAR`. | [Handbuchfrage und geltende Compilerregel](#handbuchfall-08d). |
| `08e` | [FORMAT-Grenzen][grenzen] `"0:30" .. "3:30"` lassen die Hundertstel weg. | `"0:30.00" .. "3:30.00"` besteht (§ 3.8.6, [Entscheidung 31](../contracts/norm-decisions.md#decision-31)). |

#### Handbuchfall 08d

Bei den [Rennzeiten][rennen] fehlt `CIRCULAR` bei den Sekunden, in
[Time-20200219.ili][time] bei den Minuten. Das Handbuch lässt die Frage
offen, ob die Zirkularität implizit gilt. Für interlis-java verlangt
[Normentscheidung 7](../contracts/norm-decisions.md#decision-07) eine
explizite Angabe (2.3 § 2.8.5, 2.4 § 3.8.5). Die isolierte Probe 08d
verwendet bereits die korrigierte Schreibweise `CONTINUOUS` und ganze
Minuten. Damit lässt sich die Ablehnung von 08a bis 08c unterscheiden.

### 17 Fälle, die beide Compiler ablehnen

| Fall | Ablehnungsgrund bei interlis-java | Ergebnis von ili2c und Einordnung |
| --- | --- | --- |
| `01` | [`Dauer`][dauer] verliert bei der Erweiterung `MANDATORY`. | Gleicher Kardinalitätsfehler (§ 3.6.1). |
| `02` | [Stationslagen][stationen] wechseln von einer 2D-Domain zu einer unabhängigen 3D-Domain. | ili2c verlangt `EXTENDS`. Erforderliche Typbeziehung offen (§§ 3.6.1, 3.8.8). |
| `02-2d` | Wechsel zwischen unabhängigen Domains mit identischen 2D-Achsen. | ili2c verlangt auch hier `EXTENDS`. Mit Vererbung bestehen beide. |
| `03-extends` | 3D-Argument für einen 2D-Parameter trotz Domainvererbung. | ili2c scheitert bereits an der zusätzlichen Achse in der Domain (§ 3.8.8). |
| `04-extends` | Vergleich von 2D und 3D trotz Domainvererbung. | Auch hier scheitert ili2c vor dem Vergleich an der dritten Achse. |
| `05b-billette` | Im Billetthema fehlt bei der externen Rolle `EXTERNAL`. | Beide verlangen die Angabe. Mit Wiederholung bestehen beide (§ 3.7). |
| `06-length` | `INTERLIS.length(Weg)` ist in 2.3 unbekannt. In 2.4 scheitert die Zuweisung des Ergebnisses. | ili2c kennt die Funktion in beiden Versionen nicht (§ 3.14, Anhang Q). |
| `06-surface` | `INTERLIS.surface(Gebiet)` ist in 2.3 unbekannt. In 2.4 scheitert die Zuweisung des Ergebnisses. | ili2c kennt die Funktion in beiden Versionen nicht (§ 3.14, Anhang Q). |
| `08a` | [Minutenbereich][rennen] `0 .. 9999.99` mischt unterschiedliche Genauigkeiten. | Gleicher Präzisionsfehler. Ganze Minuten bestehen (§ 3.8.5). |
| `08b` | [`CONTINOUS`][rennen] ist falsch geschrieben. | Gleicher Syntaxfehler. Korrekt ist `CONTINUOUS` (§ 3.6.1). |
| `09b` | [`STRUCTURE Windangabe`][wind] endet mit `END Wind;`. | Beide verlangen `END Windangabe;` (§ 3.5.3). |
| `09d` | [Klassenbedingung][trassee] mit `PARENT == LageTalstation` scheitert an der Syntax. | ili2c kann `Trassee` nicht auflösen. Der Inspektionskontext fehlt (§§ 3.13, 3.15). |
| `09d-pfad` | Auch mit `PARENT -> LageTalstation` ist `Trassee` unbekannt. | Gleiche Diagnose. Eine Sicht mit `INSPECTION` besteht bei beiden. |
| `10` | [`BAG OF Billettart`][billett] mit einer Klasse als Elementtyp führt zu einem unauflösbaren Namen. | ili2c verlangt eine `STRUCTURE`. Die Strukturvariante besteht bei beiden (§ 3.6.4). |
| `12b-uri` | [URI nach `AT`][kopf] ohne Anführungszeichen. | Gleicher Syntaxfehler im Modellkopf (§ 3.5.1). |
| `12b-ende` | [Modellabschluss][kopf] mit Semikolon statt Punkt. | Gleicher Syntaxfehler. Korrekt ist `END IlisTour.` (§ 3.5.1). |
| `12c` | [`Division`][division] trennt die Parameter mit Komma. | Beide verlangen ein Semikolon (§ 3.14). |

[compiler]: https://github.com/edigonzales/interlis-compiler/commit/f13c5d06d1091a16c3ad09127d34fa72b2bf68f6
[boden]: https://github.com/sogis/sogis-interlis-repository/blob/b3cdd5ece78e6eb8d58bbafeb27979c2e15138ac/models/AFU/SO_AFU_Bodeneinheiten_20251210.ili#L1124
[gefahren]: https://github.com/sogis/sogis-interlis-repository/blob/b3cdd5ece78e6eb8d58bbafeb27979c2e15138ac/models/AFU/SO_AFU_Naturgefahren_20240515.ili#L761
[union]: https://github.com/sogis/sogis-interlis-repository/blob/b3cdd5ece78e6eb8d58bbafeb27979c2e15138ac/models/AGI/GeoW_FunctionsExt_23.ili#L71-L77
[time]: https://github.com/sogis/sogis-interlis-repository/blob/b3cdd5ece78e6eb8d58bbafeb27979c2e15138ac/models/mirror/interlis.ch/models.interlis.ch/refhb23/Time-20200219.ili#L18-L21
[kataster]: https://github.com/sogis/sogis-interlis-repository/blob/b3cdd5ece78e6eb8d58bbafeb27979c2e15138ac/models/mirror/geoadmin/models.geo.admin.ch/BAFU/Naturereigniskataster_MGDM_V1.ili#L1199
[daten]: https://github.com/sogis/sogis-interlis-repository/blob/b3cdd5ece78e6eb8d58bbafeb27979c2e15138ac/models/mirror/geoadmin/models.geo.admin.ch/BAFU/Naturereigniskataster_MGDM_V1.ili#L1011-L1013
[len]: https://github.com/sogis/sogis-interlis-repository/blob/b3cdd5ece78e6eb8d58bbafeb27979c2e15138ac/models/mirror/geoadmin/models.geo.admin.ch/BAFU/Naturereigniskataster_MGDM_V1.ili#L1698
[indexof]: https://github.com/sogis/sogis-interlis-repository/blob/b3cdd5ece78e6eb8d58bbafeb27979c2e15138ac/models/mirror/interlis.ch/models.interlis.ch/refhb23/Text.ili#L14
[planung]: https://github.com/sogis/sogis-interlis-repository/blob/b3cdd5ece78e6eb8d58bbafeb27979c2e15138ac/models/ARP/SO_Nutzungsplanung_20171118_Validierung_20231101.ili#L78-L82
[geow]: https://github.com/sogis/sogis-interlis-repository/blob/b3cdd5ece78e6eb8d58bbafeb27979c2e15138ac/models/AGI/GeoW_FunctionsExt_23.ili#L14-L22
[so-funktionen]: https://github.com/sogis/sogis-interlis-repository/blob/b3cdd5ece78e6eb8d58bbafeb27979c2e15138ac/models/AGI/SO_FunctionsExt.ili#L33-L39
[basisplanung]: https://github.com/sogis/sogis-interlis-repository/blob/b3cdd5ece78e6eb8d58bbafeb27979c2e15138ac/models/ARP/SO_Nutzungsplanung_20171118.ili
[fp]: https://github.com/sogis/sogis-interlis-repository/blob/b3cdd5ece78e6eb8d58bbafeb27979c2e15138ac/models/mirror/geoadmin/models.geo.admin.ch/Swisstopo/replaced/FPDatenservice_DM.ili#L56-L59
[hoehe]: https://github.com/sogis/sogis-interlis-repository/blob/b3cdd5ece78e6eb8d58bbafeb27979c2e15138ac/models/mirror/geoadmin/models.geo.admin.ch/Swisstopo/replaced/FPDatenservice_DM.ili#L29-L31
[fp-geometrie]: https://github.com/sogis/sogis-interlis-repository/blob/b3cdd5ece78e6eb8d58bbafeb27979c2e15138ac/models/mirror/geoadmin/models.geo.admin.ch/Swisstopo/replaced/FPDatenservice_DM.ili#L648
[realisierung]: https://github.com/sogis/sogis-interlis-repository/blob/b3cdd5ece78e6eb8d58bbafeb27979c2e15138ac/models/mirror/geoadmin/models.geo.admin.ch/Swisstopo/replaced/FPDatenservice_DM.ili#L551-L554
[lv03]: https://github.com/sogis/sogis-interlis-repository/blob/b3cdd5ece78e6eb8d58bbafeb27979c2e15138ac/models/mirror/geoadmin/models.geo.admin.ch/Swisstopo/replaced/FPDatenservice_DM.ili#L603-L611
[snapshot]: https://github.com/edigonzales/interlis-compiler/commit/ed7a729c7ca9a48e32464cde4845bfcd2b0736de
[korrektur]: https://github.com/edigonzales/interlis-compiler/commit/42f09b1bb8aa81f9c0ab72a657a07c46960a4e70
[matrix]: https://codeberg.org/edigonzales/doc-interlis-userhb/src/commit/c4b64f10a2f6b093fc03df840d2808797713d8b2/spec/tests/README.md
[befunde]: https://codeberg.org/edigonzales/doc-interlis-userhb/src/commit/c4b64f10a2f6b093fc03df840d2808797713d8b2/spec/P1-BEFUNDE.md
[proben]: https://codeberg.org/edigonzales/doc-interlis-userhb/src/commit/c4b64f10a2f6b093fc03df840d2808797713d8b2/spec/tests/run.py
[gesamt]: https://codeberg.org/edigonzales/doc-interlis-userhb/src/commit/c4b64f10a2f6b093fc03df840d2808797713d8b2/spec/P1-MIGRATION.md
[dauer]: https://codeberg.org/edigonzales/doc-interlis-userhb/src/commit/0ce5fcb3bd6f856cfa8ba9e89b07d93042c324c5/examples/models24/NatTour.ili#L100
[pflicht]: https://codeberg.org/edigonzales/doc-interlis-userhb/src/commit/0ce5fcb3bd6f856cfa8ba9e89b07d93042c324c5/examples/models24/Ahland.ili#L48
[betrag]: https://codeberg.org/edigonzales/doc-interlis-userhb/src/commit/0ce5fcb3bd6f856cfa8ba9e89b07d93042c324c5/examples/models24/NatTour.ili#L164
[stationen]: https://codeberg.org/edigonzales/doc-interlis-userhb/src/commit/0ce5fcb3bd6f856cfa8ba9e89b07d93042c324c5/examples/models24/IlisTour.ili#L50-L53
[linie]: https://codeberg.org/edigonzales/doc-interlis-userhb/src/commit/0ce5fcb3bd6f856cfa8ba9e89b07d93042c324c5/examples/models24/IlisTour.ili#L70-L72
[tarif]: https://codeberg.org/edigonzales/doc-interlis-userhb/src/commit/0ce5fcb3bd6f856cfa8ba9e89b07d93042c324c5/examples/models24/IlisTour.ili#L77
[rolle]: https://codeberg.org/edigonzales/doc-interlis-userhb/src/commit/0ce5fcb3bd6f856cfa8ba9e89b07d93042c324c5/examples/models24/IlisTour.ili#L100-L102
[basisrolle]: https://codeberg.org/edigonzales/doc-interlis-userhb/src/commit/0ce5fcb3bd6f856cfa8ba9e89b07d93042c324c5/examples/models24/NatTour.ili#L132
[timesystems]: https://codeberg.org/edigonzales/doc-interlis-userhb/src/commit/0ce5fcb3bd6f856cfa8ba9e89b07d93042c324c5/examples/models24/Ahland.ili#L27
[rennen]: https://codeberg.org/edigonzales/doc-interlis-userhb/src/commit/0ce5fcb3bd6f856cfa8ba9e89b07d93042c324c5/docs/userhb_6_12.adoc?display=source#L96-L109
[grenzen]: https://codeberg.org/edigonzales/doc-interlis-userhb/src/commit/0ce5fcb3bd6f856cfa8ba9e89b07d93042c324c5/docs/userhb_6_12.adoc?display=source#L128
[wind]: https://codeberg.org/edigonzales/doc-interlis-userhb/src/commit/0ce5fcb3bd6f856cfa8ba9e89b07d93042c324c5/docs/userhb_6_14.adoc?display=source#L48-L51
[trassee]: https://codeberg.org/edigonzales/doc-interlis-userhb/src/commit/0ce5fcb3bd6f856cfa8ba9e89b07d93042c324c5/docs/userhb_6_14.adoc?display=source#L200-L207
[billett]: https://codeberg.org/edigonzales/doc-interlis-userhb/src/commit/0ce5fcb3bd6f856cfa8ba9e89b07d93042c324c5/docs/userhb_6_17.adoc?display=source#L115-L123
[kopf]: https://codeberg.org/edigonzales/doc-interlis-userhb/src/commit/0ce5fcb3bd6f856cfa8ba9e89b07d93042c324c5/docs/userhb_7_2.adoc?display=source#L29-L32
[division]: https://codeberg.org/edigonzales/doc-interlis-userhb/src/commit/0ce5fcb3bd6f856cfa8ba9e89b07d93042c324c5/docs/userhb_7_2.adoc?display=source#L39

## Solothurner XTF-Vergleich vom 19. Dezember 2026

Geprüft mit interlis-java `7cd93c6e`, Temurin 25.0.5 und ilivalidator
1.15.1 mit eingebettetem ili2c 5.6.9. Siehe auch den
[Benchmark](https://github.com/edigonzales/interlis-validator/blob/main/docs/development/validator-solothurn-benchmark.md).

### Bodeneinheiten im Publikationsmodell

Die Lieferung [ch.so.afu.bodeneinheiten.xtf](https://data.geo.so.ch/files/ch.so.afu.bodeneinheiten.xtf)
verwendet [SO_AFU_Bodeneinheiten_Publikation_20260106.ili](https://geo.so.ch/models/AFU/SO_AFU_Bodeneinheiten_Publikation_20260106.ili),
Version `2026-01-06`. Zeile 616 enthält `WITHOUT OVERLAPS>0`. Damit tritt
der [bereits im anderen Bodeneinheitenmodell beobachtete Fall](#so-afu-bodeneinheiten)
auch hier auf. Die Ablehnung entspricht [Normentscheidung 14](../contracts/norm-decisions.md#decision-14).

Unser Validator bricht vor der Datenprüfung in der Phase `compilation` ab.
Die Diagnose am Quelloffset 23336 lautet ohne lokalen Dateipfad

```text
ILI-SEM-0010 diagnostic.semantics.inheritance [IdentifierArgument[name=element, value=Geometrie], TextArgument[name=rule, value=overlap tolerance must be greater than zero/OVERLAP_POSITIVE]]
```

ili2c akzeptiert das Modell. ilivalidator schliesst die Prüfung der
32 502 Objekte ohne Fehler ab.

### Stehende Gewässer

[ch.so.afu.stehende_gewaesser.xtf](https://data.geo.so.ch/files/ch.so.afu.stehende_gewaesser.xtf)
verwendet [SO_AFU_Stehende_Gewaesser_20231002.ili](https://geo.so.ch/models/AFU/SO_AFU_Stehende_Gewaesser_20231002.ili),
Version `2023-10-02`. In Zeile 54 steht

```ili
SET CONSTRAINT WHERE Attribute_Erfasst == #true : DEFINED(Typ);
```

Der Compiler lehnt den Zugriff auf das Einzelattribut `Typ` im Bedingungsteil
nach dem Doppelpunkt ab. Diagnose am Quelloffset 1815 ohne lokalen Dateipfad

```text
ILI-SEM-0008 diagnostic.semantics.path [IdentifierArgument[name=segment, value=Typ], TextArgument[name=reason, value=SET condition has no individual object context; object values belong in WHERE]]
```

ili2c akzeptiert das Modell. ilivalidator prüft 425 Objekte ohne Fehler.
