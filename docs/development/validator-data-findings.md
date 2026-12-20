# Validierungsunterschiede bei Solothurner XTF

Vergleich vom 19. Dezember 2026 mit interlis-java `7cd93c6e` und
ilivalidator 1.15.1. [Messaufbau und Fallzahlen](validator-solothurn-benchmark.md)
und [Compilerbefunde](compiler-model-findings.md#solothurner-xtf-vergleich-vom-19-dezember-2026)
sind separat dokumentiert. Die Beispiele benennen beobachtete Unterschiede.
Die Akzeptanz durch die Referenz entscheidet keine Normfrage.

## Basket-Verweise in der Nutzungsplanung

Bei allen 103 kommunalen `ch.so.arp.nutzungsplanung.kommunal_modell_2017.xtf`
mit Gemeindenummer und bei `ch.so.arp.nutzungsplanung.kantonal_modell_2017.xtf`
meldet interlis-java insgesamt 27 367 Mal `REFERENCE_TARGET_BASKET`. ilivalidator akzeptiert 103
dieser Dateien. In [Gemeinde 2617](#gemeinde-2617) meldet er eine Flächenüberlagerung.

Beispiel aus [Gemeinde 2549](https://data.geo.so.ch/files/2549.ch.so.arp.nutzungsplanung.kommunal_modell_2017.xtf)
im Modell `SO_Nutzungsplanung_20171118`

- `Nutzungsplanung.Typ_Grundnutzung_Dokument` verbindet den Typ
  `f942d32f-babc-4079-80e6-9fafb36d79b4` mit dem Dokument
  `3c3dc8eb-513a-4e18-b44d-c1ec4ddaa4ba`.
- Das Dokument existiert im Basket `SO_Nutzungsplanung_20171118.Rechtsvorschriften`.
  Die Rolle `Dokument` ist in Zeile 356 als `EXTERNAL` deklariert.
  Das XTF-2.3-Element trägt `REF` ohne Ziel-`BID`.
- Unser Resolver verlangt beim Basketwechsel unter 2.3 die Ziel-`BID`
  gemäss [XTF-Normentscheidung 38](../contracts/norm-decisions.md#xtf-decision-38).
  In einer Kontrollkopie mit ergänzten Ziel-BIDs an den basketübergreifenden
  Referenzen verschwanden alle 26 Verletzungen und 15 offenen Prüfungen.
  Die Kopie erreichte `passed`. Seit der [Korrektur der Kardinalitätsprüfung](#kardinalitäten-in-der-nutzungsplanung)
  sind schon im Original alle 15 Gruppen entscheidbar. Die 26 BID-Fehler bleiben.

## Fixpunkte der Kategorie 3

Von zwölf abrufbaren `ch.so.agi.dmav.relational.fixpunkteavkategorie3.xtf`
akzeptiert ilivalidator alle. Unser Validator meldet zwei unterschiedliche
Probleme beim Modell `DMAV_FixpunkteAVKategorie3_V1_0`.

- **[Reihenfolge im Kreisbogen](../contracts/norm-decisions.md#xtf-decision-39).** Elf Dateien enden in der Transferphase mit
  `INVALID_WIRE` und `Expected geometry c1`. Bei Gemeinde 2542, Zeile 5,
  Spalte 1852, enthält `LFP3Nachfuehrung` mit TID
  `E2907E1D-0046-4408-970B-E09DE44C6B77` einen Bogen mit
  `a1, a2, c1, c2`. Nach Umordnung der Bogenwerte auf `c1, c2, a1, a2`
  in einer Kopie erreichte der Reader das Dateiende. Die Datenprüfung
  meldete dann 502 Verletzungen. Diese Kopie zählt nicht zur Statistik.
- **UUID-Schreibweise.** Gemeinde 2549 erreicht das Dateiende mit 17
  `INVALID_OID` bei 17 Objekten. Beispiel ist `LFP3Nachfuehrung` mit TID
  `6A3C48B3-4060-4B42-8629-FB150D8BBDBF` und Domäne `INTERLIS.UUIDOID`.
  Nach Kleinschreibung der TIDs und zugehörigen Referenzen in einer Kopie
  verschwanden alle 17 Verletzungen. Die damals offene Prüfung
  [`METAOBJECT.NameUnique`](#eindeutigkeit-von-metaobjektnamen) ist seit
  XTF 47 abgeschlossen. Die Prüfung der stabilen OIDs entspricht
  [XTF-Normentscheidung 40](../contracts/norm-decisions.md#xtf-decision-40).
  In den Gemeinden 2545, 2547, 2548, 2551 und 2553 traten OID-Meldungen
  bereits vor dem Abbruch am Kreisbogen auf.

## Strukturwerte bei Solaranlagen

In `ch.so.arp.solaranlagen_bewilligungsverfahren.xtf` bricht unser XTF-2.4-Reader
bei `Baute` mit TID `37192409` ab. Das Attribut `Objektinformation` ist
ein `BAG {0..*}` von Strukturen. Beim Wechsel zum nächsten
`Objektinformation`-Element meldete der Reader im Benchmark `Expected exactly one structure element`
(Zeile 9, Spalte 2538). ilivalidator schliesst mit 137 651 Objekten ohne
Fehler ab.

Das Objekt enthält drei Strukturen in einem einzigen Attribut-Element
`Objektinformation`. Zwei davon enthalten je fünf Strukturen in einem
einzigen `Dokumente`-Element. Auf beiden Ebenen verlangt
[XTF-Normentscheidung 41](../contracts/norm-decisions.md#xtf-decision-41)
ein eigenes Attribut-Element pro Eintrag.

## Steuerzeichen in Standortnamen

Bei `ch.so.arp.wanderwege.xtf` meldet unser Validator zweimal
`TEXT_CHARACTER_NOT_ALLOWED` für `Signalisation.Standortname` (`TEXT*100`).
Die Originalwerte enthalten das Steuerzeichen U+0081 unmittelbar nach dem
Buchstaben u. In Escape-Schreibweise sind das `Alpe Mu\u0081recc` (TID
`1139415`) und `Bru\u0081ggboden` (TID `1139769`). ilivalidator akzeptiert
die Lieferung. Die Nachprüfung mit der präzisierten Diagnose lokalisiert
U+0081 an Position 8 bzw. 4. Die Ablehnung entspricht
[XTF-Normentscheidung 42](../contracts/norm-decisions.md#xtf-decision-42).

## Geometrie

Bei den folgenden Beispielen meldet nur unser Validator Geometriefehler.

| Lieferung | Objekt und betroffener Wert | Beobachtung |
|---|---|---|
| Waldplan 2461 und 2465 | `Waldfunktion.Geometrie`, z. B. `b4dd637e-4c17-4512-9837-b451aa558d28`, sowie `Waldplan_Grundstueck.Geometrie`, z. B. `7dc1113f-1206-4a8a-8ca5-7f655c66988d` | Randintervalle und Punktkontakte, 24 bzw. 15 Verletzungen |
| Nutzungsplanung 2471, 2517, 2534 und 2579, Modell 2017 | `Grundnutzung.Geometrie`, z. B. `af334fc1-fc17-4505-93e4-86b5d1150c9c` | `GEOMETRY_BOUNDARY_MISMATCH` |
| Nutzungsplanung 2519 und kantonal, jeweils beide Modellfassungen | `Erschliessung_Flaechenobjekt.Geometrie`, `01bd25a4-ba4f-40a6-be64-0fa4a7bdf0ce` bzw. `4bf5282a-d24b-4d35-a14d-a69e2c4d8b69` | `GEOMETRY_SELF_INTERSECTION` bei einem Rücklauf mit Punktkontakt bzw. einem flächenlosen Innenring |
| [Naturgefahren](#naturgefahren) | `Fliesstiefen.Geometrie` am Chalmbach und Seichelbach | `GEOMETRY_HOLE_OUTSIDE_SHELL` bei verschachtelten Innenrändern. Zwei Meldungen im Benchmark, sechs in der Nachprüfung |

Bei 55 Lieferungen war die Diagnoseausgabe auf 200 Beispiele begrenzt.
Ein separater Lauf mit erhöhtem Limit bestätigte jeweils die Gesamtzahl
und zeigte in 2517, 2534 und 2579 weitere Randkonflikte. Die betroffenen
Grundnutzungen tragen unter anderem die TIDs `fbd0d145-76c6-43ea-bb83-a8e8803e6139`,
`17264d16-6b73-4141-9566-6e2c937d1aed` und `103d831b-d766-4077-b739-b42b5047abdf`.

### Waldplan 2461 und 2465

Die [XTF-Normentscheidung 43](../contracts/norm-decisions.md#xtf-decision-43)
unterscheidet die folgenden Befunde. Die Zahlen zählen Segmentpaare.
Dieselbe Lage kann in mehreren Klassen vorkommen.

| Befund | 2461 | 2465 |
|---|---:|---:|
| Mehrfach durchlaufenes Intervall im selben Ring von `Waldplan_Grundstueck` oder `Auswertung` | 14 | 10 |
| Unterschiedliche Segmentierung der gemeinsamen Grenze von `Waldfunktion`-Objekten | 7 | 5 |
| Kontakt ohne gemeinsamen Stützpunkt | 3 | 0 |

Beispiel aus 2461 in LV95 (Meter), Ring A–B–C–D–A

| Punkt | E | N | Senkrechter Abstand zur Strecke DA |
|---|---:|---:|---:|
| A | 2596856.666 | 1215865.547 | 0 mm |
| B | 2596856.612 | 1215865.617 | 0 mm |
| C | 2596856.562 | 1215865.682 | 0,113 mm |
| D | 2596856.450 | 1215865.827 | 0 mm |

AB liegt vollständig auf DA. BC berührt DA in B, einem inneren Punkt
von DA. Das sind zwei Befunde. C liegt trotz des Millimeterrasters
ausserhalb der Geraden. Der Kontrollring A–C–D–A ohne B besteht die Prüfung.

### Nutzungsplanung

Die Nachprüfung vom 20. Dezember 2026 mit interlis-java `7eebe1f2` ergab
20 Geometriebefunde in neun XTF-Dateien. Wie beim Waldplan zählen wir
Segmentpaare. ilivalidator 1.15.1 akzeptierte acht Originaldateien und
lehnte nur die Lieferung aus 2617 ab. Alle betroffenen Segmente sind
Geraden. Die Toleranz `WITHOUT OVERLAPS > 0.001` für bestimmte
Überschneidungen mit Kreisbögen greift hier nicht. Die Beurteilung folgt
[XTF-Normentscheidung 43](../contracts/norm-decisions.md#xtf-decision-43).
Alle Koordinaten sind in LV95 (E, N) in Metern angegeben.

#### Grundnutzung im Modell 2017

`SO_Nutzungsplanung_20171118` definiert `Grundnutzung.Geometrie` als
`AREA`. Gemeinsame Grenzstücke müssen auf beiden Seiten dieselben
Stützpunkte haben. Im Publikationsmodell
`SO_ARP_Nutzungsplanung_Publikation_20201005` ist das Attribut eine
`SURFACE`. Dort entfällt diese zusätzliche Bedingung für Nachbarflächen.

In jeder der fünf Gemeinden fehlt auf einer Seite genau ein Stützpunkt B.
Die Tabelle nennt die Stelle, an der wir in der Kontrollkopie das lange
Segment durch zwei Segmente ersetzt haben. Die letzte Spalte zählt
`GEOMETRY_BOUNDARY_MISMATCH` im Original.

| Gemeinde | TID der Grundnutzung ohne B | Ring / Segment | Ergänzter Punkt B | Befunde |
|---|---|---|---|---:|
| 2471 | `3ccbdd29-3b0a-44ea-87c7-be47a2633311` | 1 / 1 | (2605275.876, 1260047.510) | 2 |
| 2517 | `1c004bae-c770-4291-9b31-fd28fbcc5f5e` | 3 / 52 | (2610840.124, 1226724.647) | 2 |
| 2534 | `230301cb-d54a-40d3-8e6e-27e5658d073a` | 26 / 142 | (2609898.444, 1228020.557) | 2 |
| 2579 | `024bea50-136e-4872-8010-092ecd7e948d` | 1 / 47 | (2630992.702, 1242100.281) | 4 |
| 2617 | `e4f062db-339b-11ea-84f4-84a93e6c8258` | 1 / 552 | (2604977.387, 1248017.508) | 2 |

In **2471** verläuft die Grenze der Grundnutzung
`af334fc1-fc17-4505-93e4-86b5d1150c9c` in Ring 1 über die Segmente 816
und 817 von A (2605276.185, 1260045.532) über B nach C
(2605275.567, 1260049.488). Die Nachbarfläche verbindet C direkt mit A.
B ist exakt der Mittelpunkt von AC. Auch in den vier anderen Gemeinden
beträgt der Abstand von B zur jeweiligen Strecke bei exakter Rechnung
mit den gelieferten Dezimalzahlen 0 mm. Das Einfügen von B ändert also
nur die Segmentierung. In **2579** treffen in B drei Grundnutzungen
aufeinander. Zu den beiden gemeinsamen Randintervallen kommen zwei
Punktkontakte im Innern von Segment 47.

#### Gemeinde 2617

ilivalidator meldet `polygons overlay` für die Grundnutzungen
`9f190114-819b-491b-9eea-c3a8f404d1e1` und
`e4f062db-339b-11ea-84f4-84a93e6c8258`. Die Segmente 7 und 8 des ersten
Objekts decken zusammen genau das Segment 552 des zweiten Objekts ab.
Die Schnittberechnung mit JTS 1.20.0 in ganzzahligen Millimeterkoordinaten
ergab für die beiden Aussenpolygone eine gemeinsame Randlinie und
**0 mm² Überlappungsfläche**. Beide Validatoren lehnen die Lieferung
zu Recht ab. Die Ursache ist die unterschiedliche Segmentierung.
Nach Ergänzung von B akzeptierte ilivalidator die Kontrollkopie.
Bei uns verschwanden beide Randkonflikte. Die 159 Basket-Verweise
und 18 offenen Prüfungen blieben bestehen.

#### Erschliessungsflächen in beiden Modellfassungen

Bei `Erschliessung_Flaechenobjekt.Geometrie` betreffen die Befunde
jeweils einen einzelnen Flächenrand. In jeder Modellfassung meldet
interlis-java pro Objekt zweimal `GEOMETRY_SELF_INTERSECTION`.

| Lieferung und Ring | A | B | C | D |
|---|---|---|---|---|
| 2519, Ring 1 | (2610715.489, 1224660.087) | (2610714.195, 1224658.275) | (2610714.196, 1224658.276) | (2610714.194, 1224658.274) |
| Kantonal, Ring 29 | (2610851.947, 1224719.523) | (2610851.982, 1224719.516) | (2610852.007, 1224719.511) | zurück zu A |

- **2519.** Die Segmente 242 bis 244 des Objekts
  `01bd25a4-ba4f-40a6-be64-0fa4a7bdf0ce` verlaufen A–B–C–D.
  B ist der Mittelpunkt von CD. Der Rand durchläuft BC auf dem Rückweg
  nochmals (rund 1,414 mm). Ausserdem trifft AB in B auf das Innere von
  CD. In den Kontrollkopien entfiel C, sodass der Rand A–B–D verläuft.
- **Kantonal.** Der Innenring A–B–C–A des Objekts
  `4bf5282a-d24b-4d35-a14d-a69e2c4d8b69` hat einen Flächeninhalt von 0 m².
  A, B und C liegen auf einer Geraden. CA durchläuft sowohl BC als auch
  AB in Gegenrichtung. In den Kontrollkopien entfiel der gesamte Innenring.

**Ergebnis der Gegenproben.** In den neun Kontrollkopien verschwanden
alle 20 Geometriebefunde. In den sieben Dateien des Modells 2017 blieben
Basket-Verweise und offene Prüfungen bestehen. Im Publikationsmodell
erreichte 2519 `passed`. Die kantonale Kopie erreichte `incomplete` mit
einer offenen Prüfung (`Unsupported value in VALUE_RANGE`). Die Originale
und die Benchmarkstatistik blieben unverändert.

### Naturgefahren

Die [Solothurner Naturgefahren-XTF](https://data.geo.so.ch/files/ch.so.afu.naturgefahren.xtf)
enthält zwei betroffene `Fliesstiefen`-Objekte. Beide tragen im Attribut
`Ueberschwemmung_Tiefe` den Wert `von_50_bis_75cm`.
Im Modell `SO_AFU_Naturgefahren_Publikation_20241025` ist `Geometrie`
eine `GeometryCHLV95_V1.MultiSurface`. Beide Objekte enthalten darin
je eine einzige `SURFACE` mit fünf Rändern.

| Prozessquelle | TID |
|---|---|
| Chalmbach | `f9303c48-e488-4c89-83b0-4f6aba2fa634` |
| Seichelbach | `c7a1a8b1-279d-4a41-a307-ca97af96adfb` |

Die folgende Abbildung zeigt die Originalkoordinaten im gleichen Massstab.
Der orange Innenrand 5 spart einen Teil der Fläche innerhalb des türkisen
Aussenrands 1 aus. Die violetten Ringe 2, 3 und 4 liegen vollständig in
dieser Aussparung. Damit sind pro Objekt drei Innenränder unzulässig
verschachtelt, wie in [XTF-Normentscheidung 44](../contracts/norm-decisions.md#xtf-decision-44)
erläutert.

![Chalmbach links und Seichelbach rechts. Bei beiden Fliesstiefen umschliesst Innenrand 5 die drei getrennten Innenränder 2, 3 und 4.](images/naturgefahren-ringe.png)

Im Benchmark vom 19. Dezember 2026 meldete interlis-java pro Objekt nur
das erste Ringpaar (2 und 5). Der Fehlerstatus der gesamten Fläche
verhinderte weitere Lageprüfungen. Nach der Korrektur meldet der Validator
in der vollständigen Lieferung mit 140 348 Objekten alle sechs Ringpaare.
Die Tabelle nennt die Belegpunkte in LV95 (E, N in Metern). Der erste
Pfad lautet jeweils `/Geometrie/Surfaces[1]/Surface/RING[n]` mit der
angegebenen Ringnummer n. Der zweite Pfad endet jeweils auf `RING[5]`.

| Eingeschlossener Ring | Chalmbach | Seichelbach |
|---|---|---|
| 2 | (2613390.386, 1249344.221) | (2613396.026, 1249344.685) |
| 3 | (2613400.951, 1249350.200) | (2613405.164, 1249351.609) |
| 4 | (2613406.205, 1249358.408) | (2613407.988, 1249357.129) |

**Gegenproben vom 20. Dezember 2026.** Die Kontrolltransfers enthalten
nur die beiden oben genannten Objekte. Die Ringnummern beziehen sich
immer auf die Abbildung. Die Tabelle nennt die Summe der Befunde für beide Objekte.

| Variante je Objekt | interlis-java | ilivalidator 1.15.1 |
|---|---:|---|
| Ringe unverändert wie im Original | 6 | Akzeptiert |
| Ring 5 vor den drei anderen Innenrändern | 6 | Akzeptiert |
| Ring 5 mit jeweils nur einem der Ringe 2, 3 oder 4 (drei Läufe) | je 2 | Alle akzeptiert |
| Ring 5 entfernt | 0 | Akzeptiert |
| Ringe 2, 3 und 4 entfernt | 0 | Akzeptiert |
| Eine Fläche mit den Ringen 1 und 5 sowie drei eigene Flächen für die Ringe 2, 3 und 4 | 0 | Akzeptiert |

Falls die drei violett umrandeten Bereiche zur Überschwemmungsfläche
gehören, kann das Modell sie als eigene Einzelflächen im selben
`Surfaces`-BAG darstellen. Welche Bereiche tatsächlich überschwemmt
sind, lässt sich aus den Ringen allein nicht ableiten.

### Gemeinsame Ablehnungen

In 13 Dateien aus MOpublic und Bodenfaktor stimmen alle 14 Selbstschnitte
nach TID und auf drei Nachkommastellen gerundeten Koordinaten überein.
Beispiel aus MOpublic 2616 ist `Bodenbedeckung.Geometrie`,
TID `1c02a534-957a-40b2-ba4a-a41048547f15`, bei (2610425.431, 1249393.535).

Bei der [Nutzungsplanung 2617](#gemeinde-2617) lehnen beide Validatoren
dasselbe Objektpaar mit unterschiedlichen Diagnosen ab.

## Offene Prüfungen

Im Benchmark auf `7cd93c6e` endeten 31 Lieferungen ohne nachgewiesene
Verletzung mit `incomplete` und `Unsupported value in VALUE_RANGE`.
ilivalidator 1.15.1 akzeptierte alle 31 ohne Warnung. Die 37 gruppierten
Meldungen enthielten keine Objektstelle. Die [Nachprüfung des Zeichenvorrats](#zeichenvorrat)
ordnet sie den einzelnen Textwerten zu.

Auch bei 107 fachlich abgelehnten Dateien blieben im ursprünglichen Benchmark
Prüfungen offen. Die Zählung der Ablehnungen hatte Vorrang vor der Zählung
offener Fälle. Bei 104 dieser Dateien betraf das die Nutzungsplanung von 2017.
Die drei übrigen Fälle verteilen sich auf die
[DMAV-Fixpunkte von Kammersrohr](#eindeutigkeit-von-metaobjektnamen) und
den [Zeichenvorrat zweier Publikationsmodelle](#zeichenvorrat).

### Kardinalitäten in der Nutzungsplanung

Die Nachprüfung vom 20. Dezember 2026 verwendete die 103 kommunalen und die
kantonale XTF-2.3-Lieferung zu `SO_Nutzungsplanung_20171118` mit den
Prüfsummen und lokalen Modellen des Benchmarks. Auf `19863d2d` markierte
bereits ein einziger nicht aufgelöster Dokumentverweis den ganzen
Quellbasket als unvollständig. Die betroffenen Dokumentbeziehungen wurden
vor der Zählung übersprungen. Die Meldung `Missing runtime context for CARDINALITY`
betraf im Original deshalb sieben **andere** Assoziationen zwischen
Planungsobjekten und ihren Typen.

| Prüfung | Offene Gruppen vorher | Einzelprüfungen vorher | Offene Gruppen nach XTF 46 |
|---|---:|---:|---:|
| Typ je Planungsobjekt `{1}` | 598 | 159 178 | 0 |
| Planungsobjekte je Typ `{0..*}` | 598 | 9 701 | 0 |
| Links je Teilnehmerpaar `{0..1}` | 598 | 159 178 | 0 |
| **Total** | **1 794** | **328 057** | **0** |

Eine Gruppe fasst Anwendungen derselben Regel je Bezugsklasse und Datei
zusammen. Mit [XTF 46](../contracts/norm-decisions.md#xtf-decision-46)
blieb in den 104 Originalen keine Prüfung offen. Alle 27 367
[BID-Fehler](#basket-verweise-in-der-nutzungsplanung) und alle 16
Geometriebefunde blieben unverändert. In 104 Kontrollkopien wurden
ausschliesslich die fehlenden Ziel-BIDs ergänzt. 97 bestanden die Prüfung.
In den Gemeinden 2471, 2517, 2519, 2534, 2579, 2617 und in der kantonalen
Lieferung blieben insgesamt zwölf `GEOMETRY_BOUNDARY_MISMATCH` und vier
`GEOMETRY_SELF_INTERSECTION`. Auch in den Kopien blieb keine Prüfung offen.

ilivalidator 1.15.1 mit `--allObjectsAccessible` akzeptierte 103 Originale.
In [Gemeinde 2617](#gemeinde-2617) beanstandete er eine AREA-Überlagerung.
Er prüfte die Rollenkardinalitäten trotz fehlender Ziel-BIDs. Die verwendete
Bibliothek iox-ili 1.24.6 erfasst die Links im
[LinkPool](https://github.com/claeis/iox-ili/blob/iox-ili-1.24.6/src/main/java/ch/interlis/iox_j/validator/LinkPool.java#L20-L66)
nach Rolle und Objektidentifikation und prüft
[Referenzen und Rollenkardinalitäten getrennt](https://github.com/claeis/iox-ili/blob/iox-ili-1.24.6/src/main/java/ch/interlis/iox_j/validator/Validator.java#L2995-L3027).

**Gegenproben in Kammersrohr (2549).** In Zeile 56 der
[Lieferung](https://data.geo.so.ch/files/2549.ch.so.arp.nutzungsplanung.kommunal_modell_2017.xtf)
verweist die `Grundnutzung` mit TID `90c3b54b-9c60-4749-bebc-ef452e9cff19`
auf den Typ `f942d32f-babc-4079-80e6-9fafb36d79b4`.
`Typ_Grundnutzung_Grundnutzung.Typ_Grundnutzung` verlangt genau einen Typ
(Modellzeilen 471–474). Für die Gegenprobe entfiel nur das Rollenelement
dieser Grundnutzung. Das Typobjekt blieb erhalten.

Die Spalte «offen» zählt die Kardinalitätsgruppen vor und nach der Korrektur.
Die 15 Gruppen im Original umfassten 138 Einzelprüfungen.

| Variante | interlis-java auf `19863d2d` | interlis-java mit XTF 46 | Offen | ilivalidator 1.15.1 |
|---|---|---|---:|---|
| Original | 26 BID-Fehler | 26 BID-Fehler | 15 → 0 | bestanden |
| Alle Ziel-BIDs ergänzt | bestanden | bestanden | 0 → 0 | bestanden |
| Nur eine Ziel-BID fehlt bei `Typ_Grundnutzung_Dokument` | 1 BID-Fehler | 1 BID-Fehler | 18 → 0 | bestanden |
| Original ohne Typverweis | 26 BID-Fehler | 26 BID-Fehler und Typ fehlt | 15 → 0 | Typ fehlt |
| Ohne Typverweis, nur eine Ziel-BID fehlt beim Dokument desselben Typs | 1 BID-Fehler | 1 BID-Fehler und Typ fehlt | 18 → 0 | Typ fehlt |
| Ohne Typverweis, nur eine Ziel-BID fehlt im selben Basket bei `Typ_Ueberlagernd_Flaeche_Dokument` | 1 BID-Fehler | 1 BID-Fehler und Typ fehlt | 18 → 0 | Typ fehlt |
| Ohne Typverweis, nur eine Ziel-BID fehlt im anderen Basket `Erschliessungsplanung` | 1 BID-Fehler und Typ fehlt | 1 BID-Fehler und Typ fehlt | 5 → 0 | Typ fehlt |
| Alle Ziel-BIDs ergänzt, Typverweis fehlt | Typ fehlt | Typ fehlt | 0 → 0 | Typ fehlt |
| Alle Ziel-BIDs ergänzt, eine unbekannte Dokument-TID | Dokument fehlt | Dokument fehlt | 18 → 1 | Dokument fehlt |

Die Teilkorrektur von 25 Ziel-BIDs machte weitere Dokumentbeziehungen
zählbar. Deshalb stieg die Zahl offener Gruppen früher von 15 auf 18.
Jetzt meldet der Validator bei jedem entfernten Typverweis
`CARDINALITY_VIOLATION` am Pfad `/Typ_Grundnutzung` mit Istwert 0 und
Grenzen 1 und 1. ilivalidator meldet dieselbe Verletzung in Zeile 56.

In der letzten Variante erhielt `Dokument` in Zeile 32 die unbekannte
TID `10000000-0000-0000-0000-000000000000`. Neben `REFERENCE_TARGET_MISSING`
bleibt genau die Linkkardinalität von `Typ_Grundnutzung_Dokument` offen.
Ohne das zweite Objekt ist das Teilnehmerpaar unbestimmt. Die Meldung
nennt die Rolle `Dokument` und die TID des bekannten Typs. Für beide
Rollen ist die reine Anzahl mit `{0..*}` bereits entschieden.

### Eindeutigkeit von Metaobjektnamen

**Kammersrohr (2549), INTERLIS 2.4.** Die
[Fixpunktlieferung](https://data.geo.so.ch/files/2549.ch.so.agi.dmav.relational.fixpunkteavkategorie3.xtf)
nennt `CoordSys` im XTF-Header. Seine Referenzsystemklassen erben von
`INTERLIS.METAOBJECT` die Regel `UNIQUE Name`. Die Lieferung enthält
14 `LFP3` und drei `LFP3Nachfuehrung`. Keines dieser 17 Objekte ist
ein Metaobjekt.

Auf `b64eb504` zeigte der Prüfbericht einen globalen Prüfbereich mit
null Kandidaten, null Auswertungen und null unentscheidbaren Kandidaten.
Weil die vordefinierte Basisklasse keinen eigenen Transferdeskriptor hat,
meldete der Validator dennoch
`NO_VIOLATION_IN_AVAILABLE_SCOPE predefined:ILI24:METAOBJECT.NameUnique`.
Seit [XTF 47](../contracts/norm-decisions.md#xtf-decision-47) ist diese
leere Menge im vollständigen Lieferbestand abschliessend geprüft.

| Variante | interlis-java auf `b64eb504` | interlis-java mit XTF 47 | ilivalidator 1.15.1 |
|---|---|---|---|
| Original | 17 UUID-Fehler, eine offene Prüfung | 17 UUID-Fehler, keine offene Prüfung | bestanden |
| TIDs und Referenzen kleingeschrieben | `incomplete` | bestanden | bestanden |
| Zusätzlich nur `CoordSys` aus der Modellliste im Header entfernt | bestanden | bestanden | bestanden |
| Kleingeschriebene UUIDs, doppeltes Paar `NBIdent, Identifikator` bei `LFP3Nachfuehrung` | Fehler `CH020101`, eine offene Prüfung | Fehler `CH020101` | Fehler `CH020101` |
| Kleingeschriebene UUIDs, doppeltes Paar `NBIdent, Nummer` in `LFP3_Gueltig` | Fehler `CH020502`, eine offene Prüfung | Fehler `CH020502` | Fehler `CH020502` |

Im Nummerierungsbereich `SO0200002549` ersetzten wir in einer Kopie den
Identifikator `44` durch `1` und in einer anderen die Nummer `25490024`
durch `11075350`.
Die Duplikate betreffen die fachlichen DMAV-Schlüssel. Die Prüfung der
Metaobjektnamen ist davon unabhängig.

**Gegenprobe mit zwei Metaobjekten.** Für beide Sprachversionen enthielt
ein eigener Basket `b1` zwei Objekte `CoordSys.CoordsysTopic.GravityModel`
mit TIDs `o1` und `o2`. Verwendet wurden `CoordSys` vom 24. November 2015
für 2.3 und vom 25. Februar 2026 für 2.4. Der zweite Name war die einzige
Änderung zwischen den Varianten. Die Ergebnisse waren in beiden Versionen gleich.

| Namen | interlis-java auf `b64eb504` | interlis-java mit XTF 47 | ilivalidator 1.15.1 mit `--allObjectsAccessible` |
|---|---|---|---|
| `Alpha`, `Beta` | `incomplete` | bestanden | bestanden |
| `Alpha`, `Alpha` | `DATASET_UNIQUE_DUPLICATE` | `DATASET_UNIQUE_DUPLICATE` | bestanden |

ilivalidator las jeweils beide Objekte. In der mitgelieferten Version
[ili2c 5.6.9](https://github.com/claeis/ili2c/blob/ili2c-5.6.9/ili2c-core/src/main/java/ch/interlis/ili2c/metamodel/PredefinedModel.java#L564-L573)
erhält die vordefinierte Klasse das Attribut `Name`, aber keine zugehörige
Eindeutigkeitsbedingung. Damit entgeht ilivalidator der doppelte Name.

**Fruchtfolgeflächen Aargau, INTERLIS 2.3.** In der vollständigen
Benchmarklieferung `fff-ag-complete` mit 19 123 Objekten war zuvor
`predefined:ILI23:METAOBJECT.NameUnique` die einzige offene Prüfung.
Mit XTF 47 erreichten `mvstore` und `file-pool` jeweils `passed` ohne
Verletzungen und ohne offene Prüfungen. ilivalidator akzeptierte die
Lieferung ebenfalls. Dieser zusätzliche Test gehört nicht zur Solothurner Statistik.

### Zeichenvorrat

**Zwei bereits abgelehnte Lieferungen.** Bei der kantonalen Nutzungsplanung
im Publikationsmodell 2020 und bei den Wanderwegen entfiel die offene
Prüfung `Unsupported value in VALUE_RANGE` bereits mit
[XTF 45](../contracts/norm-decisions.md#xtf-decision-45). Im strengen Modus
meldete die Nachprüfung auf `b64eb504` zusätzlich 24 Werte von
`Dokumente.OffiziellerTitel` mit typografischen Anführungszeichen oder
Gedankenstrichen sowie bei den Wanderwegen das Gradzeichen in
`Sainte-Croix GARE 2 (N°5)` (TID `1138024`). Im Standardmodus blieben
nur die beiden Geometriebefunde am kantonalen Innenring 29 bzw. die
[zwei Steuerzeichen](#steuerzeichen-in-standortnamen) bestehen. Separate
Kopien ohne diesen Ring bzw. ohne die beiden U+0081 bestanden die Prüfung.
ilivalidator akzeptierte beide Originale und beide Kontrollkopien.

**31 Lieferungen ohne weitere Verletzungen.** Die Nachprüfung vom
20. Dezember 2026 verwendete dieselben 31 XTF-2.3-Dateien
mit geprüften SHA-256-Summen und denselben lokalen Modellen. Auf `de4a235f`
liessen sich alle offenen Anwendungen auf 11 989 TEXT- und 71 MTEXT-Werte
mit insgesamt 23 unterschiedlichen Zeichen ausserhalb von Anhang B zurückführen.
Ein Text zählt bei jedem Vorkommen einmal, auch wenn mehrere Zeichen abweichen.

| Lieferung | Betroffene Werte | Attribut und Beispiele |
|---|---:|---|
| Strassenlärm | 11 155 | `Beurteilung` mit kombinierenden Umlautpunkten U+0308 |
| Nutzungsplanung, 22 Gemeinden im Publikationsmodell 2020 | 479 | 477 × `OffiziellerTitel`, einmal `Typ_Bezeichnung` mit `–` und einmal `Bemerkungen` mit `²` |
| Karst | 324 | `Lithostratigraphische_Formation` mit `彦`, `瑮` und `慆` |
| Richtplan | 38 | `Dokumente` mit Anführungszeichen und Aufzählungszeichen |
| Agglomerationsprogramme | 25 | `Beschreibung` mit `–` |
| Waldwanderung | 18 | `Name` mit `–` oder `’` |
| Religionsgemeinschaften | 12 | `Name`, `Kontaktperson`, `religioese_Tradition` und `Bemerkungen`, etwa mit `ō`, `Ş` oder `ğ` |
| Fischerei | 4 | `Beschreibung` mit `’` |
| Waldmassnahmen | 4 | `Besonderheiten` mit `Ã` und teilweise `¤` |
| Planregister | 1 | `Bezeichnung` mit `„Linde“ GB Nr. 65` |
| **Total** | **12 060** | |

Mit [XTF 45](../contracts/norm-decisions.md#xtf-decision-45) bestehen alle
31 Originale die Standardprüfung. Mit `--strict-charset` lehnt der Validator
alle 31 ab. Er meldet je betroffenem Wert das erste abweichende Zeichen
mit `TEXT_CHARACTER_OUTSIDE_REPERTOIRE`. In beiden Modi bleibt keine
Prüfung dieser Lieferungen offen. Die ursprüngliche Benchmarkstatistik
bleibt unverändert.

**Strassenlärm.** Bei `Belastung` mit TID
`9895eb19-d477-457c-bcfa-ce30ce331e0c` beginnt `Beurteilung` mit
`Planungswert überschritten`. Auf das `u` an Position 14 folgt U+0308.
Das optisch gleiche `ü` (U+00FC) steht in Anhang B. In einer Kontrollkopie
wurden ausschliesslich die 11 155 Folgen U+0075 U+0308 durch U+00FC ersetzt.
Die strenge Prüfung wechselt von 11 155 Fehlern auf `passed`. Beim
Original enthielten Textlog und IliVErrors-Log je 11 155 Befunde. Die
JSON-Ausgabe zeigte mit der Standardgrenze 200 Beispiele.

**Nutzungsplanung 2430.** Bei TID `f217acc0-8d8a-49a7-98d6-ff426de1fc86`
steht unter `/Dokumente[1]/OffiziellerTitel` der Wert
`Welschenrohr: Teilzonen- und Erschliessungsplan „Schürmatten“`.
Das erste abweichende Zeichen ist U+201E an Position 49. In der Kontrollkopie
wurden acht Paare U+201E und U+201C durch `«` und `»` ersetzt. Damit
verschwinden alle acht Fehler der strengen Prüfung. ilivalidator 1.15.1
akzeptierte bei beiden Gegenproben Original und Kontrollkopie.

**Datenqualität.** `Calcaires 彦 Humerlais` (Karst, TID `35812`) und
`Alte StreifschÃ¤den` (Waldmassnahmen, TID `efab6900-d6ef-4e97-b2ee-b51447b0bc68`)
deuten auf frühere Codierungsprobleme hin. Dagegen ist `Zen Dōjō Kriegstetten`
(Religionsgemeinschaften, TID `91`) eine plausible Schreibweise. Die
Zeichenprüfung allein erlaubt keine Aussage über die beabsichtigte Schreibweise.

**Isolierte Gegenprobe.** Ein Modell mit `name : MANDATORY TEXT*8` trennt
die Prüfung des Zeichenvorrats von der Längen- und Steuerzeichenprüfung.
Die [Textprüfung in iox-ili 1.24.6](https://github.com/claeis/iox-ili/blob/iox-ili-1.24.6/src/main/java/ch/interlis/iox_j/validator/Validator.java#L4892-L4908)
prüft die Maximallänge und bei TEXT Tabulator, Wagenrücklauf und Zeilenvorschub.

| Eingabe in XTF 2.3 | Standard | `--strict-charset` | ilivalidator 1.15.1 |
|---|---|---|---|
| `ü` als U+00FC | passed | passed | passed |
| U+0075 U+0308, `„A“` oder `漢` (je separat) | passed | rejected | passed |
| `a&#9;b` oder `123456789` (je separat) | rejected | rejected | rejected |

Beim Tabulator erkennt bereits der XTF-Reader den Darstellungsfehler
im einzeiligen TEXT. Der Validator meldet `MALFORMED_TRANSFER_VALUE`.
Die Bereichsprüfung dieses beschädigten Werts bleibt offen. Bei neun
Zeichen meldet der Validator in beiden Modi `TEXT_TOO_LONG`.
