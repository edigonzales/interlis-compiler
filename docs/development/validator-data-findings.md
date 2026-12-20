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
dieser Dateien. In Gemeinde 2617 meldet er eine Flächenüberlagerung.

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
  Die Kopie erreichte `passed`.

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
  verschwanden alle 17 Verletzungen. Eine Prüfung blieb offen
  (`METAOBJECT.NameUnique`). Die Prüfung der stabilen OIDs entspricht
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
| Nutzungsplanung 2519 und kantonal, jeweils beide Modellfassungen | `Erschliessung_Flaechenobjekt.Geometrie`, `01bd25a4-ba4f-40a6-be64-0fa4a7bdf0ce` bzw. `4bf5282a-d24b-4d35-a14d-a69e2c4d8b69` | Als Selbstschnitt gemeldetes gemeinsames Randintervall |
| `ch.so.afu.naturgefahren.xtf` | `Fliesstiefen.Geometrie`, u. a. `f9303c48-e488-4c89-83b0-4f6aba2fa634`, erste Fläche, Ring 2 | Zwei Meldungen `GEOMETRY_HOLE_OUTSIDE_SHELL` wegen verschachtelter Löcher |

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

### Gemeinsame Ablehnungen

In 13 Dateien aus MOpublic und Bodenfaktor stimmen alle 14 Selbstschnitte
nach TID und auf drei Nachkommastellen gerundeten Koordinaten überein.
Beispiel aus MOpublic 2616 ist `Bodenbedeckung.Geometrie`,
TID `1c02a534-957a-40b2-ba4a-a41048547f15`, bei (2610425.431, 1249393.535).

In der Nutzungsplanung 2617 (Modell 2017) nennt ilivalidator die
Überlagerung der Grundnutzungen `9f190114-819b-491b-9eea-c3a8f404d1e1`
und `e4f062db-339b-11ea-84f4-84a93e6c8258`. Unser Validator meldet
zwei Randkonflikte für dasselbe Paar und zusätzlich Basket-Verweise.

## Offene Prüfungen

31 Lieferungen haben bei uns keine nachgewiesene Verletzung, aber den
Status `incomplete` mit `Unsupported value in VALUE_RANGE`. ilivalidator
akzeptiert alle 31. Betroffen sind 22 kommunale Nutzungsplanungen im
Publikationsmodell sowie Karst, Religionsgemeinschaften, Agglomerationsprogramme,
Planregister, Richtplan, Strassenlärm, Fischerei, Waldmassnahmen und
Waldwanderung. Der Bericht nennt für diese offenen Regeln keine Objektstelle.

Auch bei 107 fachlich abgelehnten Dateien bleiben Prüfungen offen.
Bei den 104 Lieferungen des Nutzungsplanungsmodells von 2017 betrifft das
`Missing runtime context for CARDINALITY`. Die Zählung der Ablehnungen
hat Vorrang vor der Zählung offener Fälle.
