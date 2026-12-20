# Validator-Kommando

Der JVM-Validator prüft XTF 2.3 und 2.4 mit der bestehenden Datensatz- und
JTS-Geometrieprüfung. Er erkennt das Format am XML-Header. Die Dateiendung ist
frei. Die [Transferverträge](../contracts/transfer-and-validation.md) beschreiben die unterstützten Daten.

## Installation

Der Paketbau benötigt ein Java-25-JDK.

```sh
./gradlew validatorAppZip
```

Das ZIP `interlis-validator-<version>-<plattform>.zip` liegt unter
`build/distributions/apps/` und enthält Java 25. Nach dem Entpacken ist der Einstieg
`interlis-validator/bin/interlis-validator` auf macOS und Linux und
`interlis-validator\bin\interlis-validator.bat` auf Windows. Der Launcher
verwendet das enthaltene Java aus `runtime/` und die JARs aus `lib/`. Relative Eingabepfade beziehen
sich auf das aktuelle Arbeitsverzeichnis.

```sh
/path/to/interlis-validator/bin/interlis-validator \
  --offline daten-a.xtf daten-b.xtf --refdata katalog.xtf --json
```

Für eine lokale Prüfung aus dem Repository verwende den
[Schnellstart](../../README.md#eine-xtf-lieferung-prüfen).
Der dort verwendete Launcher aus `installDist` benötigt Java 25 auf dem Host.

## Eingaben und Modellauflösung

Alle positionalen Dateien bilden einen gemeinsamen Prüfbestand. Globale
Regeln und Referenzen werden über die Dateigrenzen hinweg geprüft.
`--refdata FILE` ergänzt Referenzdaten und ist wiederholbar. Referenzobjekte
können Ziele und Zeugen sein. Als Prüfsubjekte zählen die ausgewählten
Objekte der Primärlieferung.

Standardmässig sucht das Kommando in den Verzeichnissen der Primärdateien,
danach in denen der Referenzdateien und schliesslich in
`https://models.interlis.ch/`. Wiederholtes `--repository LOCATION` ersetzt
diese Auswahl in der angegebenen Reihenfolge. Ein lokales Verzeichnis ohne
Index wird nichtrekursiv nach `.ili`-Dateien durchsucht. Mit `--offline` stehen
lokale Quellen und passende Einträge im Standardcache `~/.interlis-cache`
zur Verfügung.

Wiederholtes `--model NAME` bestimmt die primären Modellwurzeln. Standardmässig
stammen sie aus den primären Transferheadern. Alle Dateien werden gegen
dieselbe kompilierte Modell-Closure geprüft. Das Kommando gleicht die tatsächlich
gelesenen Modelldeklarationen jeder Datei mit ihrer Vorprüfung ab. Abweichende
Deklarationen im dekodierten Header führen zu einem technischen Abbruch.
Mit expliziter Modellwahl muss
jeder Primärheader ein passendes Modell deklarieren. Die explizit gewählten
Modelle folgen der normalen Versionswahl des Repositorys. Der Reader prüft
die im XTF-2.3-Header gelieferte Version gegen das ausgewählte Modell.
Ein Primärbasket ausserhalb
der gewählten Topics wird abgelehnt. `--` beendet die Optionserkennung.

## Prüfumfang und Speicher

Die CLI verwendet eine JTS-Geometrieengine. Sie prüft unter anderem
Einzelgeometrien, AREA-Partitionen und gebundene Flächenfunktionen.
[Prüfprofile und Grenzen](../contracts/transfer-and-validation.md#datensatzvalidierung)
beschreiben lokale und datensatzweite Regeln.

Der Standardumfang ist `supplied-dataset`. `--partial` prüft einen partiellen
Bestand. Beispielsweise kann ein fehlendes externes Referenzziel darin
offenbleiben. Nachweisbare Verletzungen werden in beiden Modi gemeldet.

`--storage memory` ist der Standard und hält die Daten im Arbeitsspeicher.
`--storage mvstore` und `--storage file-pool` verwenden ein privates
Laufverzeichnis. Ein Objekt belegt einen logischen Speichereintrag mit
separat lesbarem Objektkopf und optionaler Nutzlast. Die Speicherstatistik
erfasst alle gespeicherten Schlüssel und Werte. Bei MVStore zählt dazu
auch der Schlüssel der separat adressierten Nutzlast.
Der File-Pool hält Schlüssel und Dateipositionen im JVM-Heap. Er hängt Werte
auch beim Überschreiben an die Datei an. Frühere Werte zählen deshalb bis
zum Schliessen zur Dateigrösse.
`--temp-dir DIRECTORY` wählt für die dateibasierten Speicher ein bestehendes
Wurzelverzeichnis. Standardmässig dient `java.io.tmpdir` als Wurzel.
Das Laufverzeichnis wird beim Schliessen des Speichers entfernt. Speicher- und
Ressourcenfehler führen zu Exitcode 3.

Die Reader prüfen weiterhin XML-Tiefe, einzelne Werte und Parserfortschritt.
Die Validierung meldet noch bestehende Grenzen der Zahlen- und
Ausdrucksverarbeitung als technische Fehler.

## Zeichenvorrat prüfen

```sh
interlis-validator --strict-charset --log zeichenvorrat.log daten.xtf
```

Ohne diese Option akzeptiert der Validator zusätzliche Zeichen ohne
Hinweis oder offene Prüfung. In INTERLIS 2.3 setzt er dabei einen
entsprechenden Kontrakt voraus. `--strict-charset` prüft den
[Zeichenvorrat gemäss XTF 45](../contracts/norm-decisions.md#xtf-decision-45).

| Version | Geprüfter Zeichenvorrat | Folge einer Abweichung |
|---|---|---|
| 2.3 | Standardvorrat gemäss Anhang B | Fehler, Exitcode 1 bei abgeschlossener Prüfung |
| 2.4 | `CHARSET` des Modells, sonst Anhang D | Hinweis ohne Einfluss auf den Exitcode |

`TEXT_CHARACTER_OUTSIDE_REPERTOIRE` nennt die erste abweichende Stelle
je Wert. Die Position zählt Unicode-Codepunkte ab 1. Der Validator behält
die Originalschreibweise bei. Unzulässige Steuerzeichen und zu lange
Texte sind in beiden Modi Fehler.

## Vollständige Logdateien

```sh
interlis-validator --log pruefung.log --xtflog fehler.xtf \
  --json --max-diagnostics 10 daten.xtf
```

Das Beispiel liefert höchstens zehn Diagnosen auf stdout. Beide Dateien
enthalten alle Fehler und Hinweise in der Reihenfolge ihrer Feststellung.
Du kannst jede Option auch einzeln verwenden. Ohne diese Optionen entstehen
keine Logdateien.

- `--log FILE` schreibt UTF-8-Text mit einem Eintrag pro Zeile. Bei
  Geometriebefunden stehen dort auch die verfügbaren Koordinaten und Pfade.
- `--xtflog FILE` schreibt für Eingaben in XTF 2.3 und 2.4 einen XTF-2.3-Transfer
  nach [IliVErrors vom 10.06.2016](../../interlis-validator-cli/src/test/resources/IliVErrors.ili).
  Das Modell dient auch als Testvorlage und stammt aus ilivalidator 1.15.1.
  Die Ausgabe benötigt keinen zusätzlichen Modellabruf.

Beide Logs nennen Werkzeugversion, Startzeit, Prüfumfang, Eingaben und
Modelle. Sie enthalten auch Compiler- und Transferfehler sowie offene Prüfungen.
Der letzte Eintrag nennt Status, Exitcode, Phase, Anzahl Verletzungen und
Laufzeit in Millisekunden. Nach Datensatzabschluss folgen auch die Zahlen
der Primärobjekte und offenen Prüfungen. Bei einem Eingabefehler oder
kontrollierten Abbruch bleiben die bisherigen Befunde erhalten. Die Ursache
und der Hinweis `Interrupted` kennzeichnen den unvollständigen Lauf.
Die Anzahl der Verletzungen ist dann eine Untergrenze.

### Fehler in einem GIS lokalisieren

Öffne die Klasse `IliVErrors.ErrorLog.Error` und filtere auf `Type = Error`.
Der Basket enthält auch Laufhinweise und Warnungen. Die TID des Logobjekts
ist eine laufende Kennung. Das Attribut `Tid` verweist auf das betroffene
Transferobjekt. Soweit bekannt, nennen `ObjTag`, `IliQName`, `DataSource` und
`Line` die Klasse, die Modelldeklaration, die Quelle und die Zeile.
Für lange Werte gelten die Feldgrenzen des Logmodells.

`TechDetails` enthält JSON mit den vollständigen Diagnoseangaben, darunter
Code, Argumente, Daten- und Regelort, verfügbare BID, TID und OID sowie
weitere beteiligte Datenorte. Bei einem räumlichen Beleg stehen die
Segmentpfade unter `geometryEvidence.location` und
`geometryEvidence.relatedLocations`. Die Werte `witness.x` und `witness.y`
behalten die Genauigkeit des gemeldeten Punkts. Ein berechneter Schnittpunkt
kann bereits in der Geometrieengine gerundet worden sein.

`Geometry` enthält den Fehlerpunkt auf Zentimeter gerundet, wenn sich
EPSG:2056 aus dem Modell belegen lässt und der Punkt im Wertebereich von
IliVErrors liegt. Andernfalls nennt `geometryOmitted` beim räumlichen Beleg
den Grund. Es gibt keine Koordinatentransformation und keinen weiteren Layer.

### Ausgabepfade und Schreibfehler

Wähle zwei unterschiedliche Pfade in bestehenden Verzeichnissen.
Primär- und Referenzdaten sowie verwendete lokale Modellquellen sind
geschützt. Symbolische Links als Logziel werden abgelehnt.
Der Validator schreibt zunächst temporäre Dateien im jeweiligen Zielverzeichnis.
Erst wenn beide Ausgaben erfolgreich geschlossen sind, ersetzt er jedes Ziel
einzeln atomar. Das gilt auch für ein erfolgreich geschriebenes Abbruchprotokoll.
Ein Schreib- oder Ersetzungsfehler führt zu Exitcode 3. Das betroffene Ziel
bleibt erhalten. Eine bereits ersetzte andere Datei wird nicht zurückgesetzt.
Bei einem erzwungenen Prozessende ist kein Abschluss garantiert.

## Ausgabe und Exitcodes

Der Textmodus schreibt auf stderr. `--json` schreibt genau ein UTF-8-Dokument
auf stdout. `--verbose` meldet Laufhinweise auf stderr. Mit
`--max-diagnostics N` lässt sich die Anzahl der Diagnosebeispiele in Konsole und JSON
begrenzen. Der Standard ist 200. Die Gesamtzahl der Verletzungen bleibt
auch bei gekürzten Beispielen sichtbar. `--help`, `--version` und
`--version --json` benötigen keine Eingabedatei.

| Code | JSON-Status | Bedeutung |
|---|---|---|
| 0 | `passed` | Prüfung im gewählten Umfang abgeschlossen und ohne Befund |
| 1 | `rejected` | Fachliche Ablehnung eines Modells, Transfers oder Datensatzes |
| 2 | `usage-error` | Bedienfehler |
| 3 | `operational-error` | Betriebs-, Ressourcen-, interner oder Ausgabefehler |
| 4 | `cancelled` | Kontrollierter Abbruch |
| 5 | `incomplete` | Relevante Prüfung offen und keine Verletzung nachgewiesen |

JSON enthält `tool`, `version`, `status`, `exitCode`, `phase`, `completed`
und `inputs`. Die Liste `inputs` nennt erkannte Dateien mit `path`, `role`
und `format` (`xtf23` oder `xtf24`). Bei einem Datenlauf erscheint
`scope` als `supplied-dataset` oder `partial-dataset`.
`completed` bestätigt das Erreichen des Dateiendes aller Eingaben, den
Datensatzabschluss und das Schliessen der Ressourcen. Die Prüfung läuft bei
abgrenzbaren Darstellungsfehlern in bekannten Feldern bis zum Ende weiter.
Bei erreichtem Abschluss liefert sie Exitcode 1, `completed: true` und
die festgestellten Wertbefunde. Offene Regelanwendungen erscheinen
in `unchecked`. Bei einer offenen Beziehungsprüfung nennt die Meldung
die Assoziation, gegebenenfalls die Rolle, die Anzahl offener Anwendungen
und den Grund für das erste Beispiel. Die verfügbaren Angaben zu Quelle,
Basket und Objekt helfen beim Auffinden. Textlog und IliVErrors-Log
enthalten dieselbe gruppierte Meldung.

Nach abgeschlossenem Datenlauf folgen `objects` (geprüfte Primärobjekte), `violations`, `diagnosticsTruncated`,
`diagnostics` und `unchecked`. `violations` zählt nur Fehler. Hinweise
belegen ebenfalls einen Platz unter den Diagnosebeispielen und zählen
für `diagnosticsTruncated`. Ein Diagnosebeispiel enthält den Code und die
Meldung sowie bei Datenbefunden `severity` (`ERROR` oder `INFO`), `arguments`, `location`, `ruleLocation` und
`relatedLocations`. Ein `MALFORMED_TRANSFER_VALUE`-Befund nennt in
`location` die Eingabe als `input`, verfügbare XML-Positionen als `line`
und `column` und gegebenenfalls die betroffene Referenzkomponente als
`component`. Ein räumlich belegter Geometriebefund ergänzt
`geometryEvidence` mit `code`, `detail`, `location`, `relatedLocations` und
`witness`. Bei einem Lückenbefund enthält `relatedLocations` die weiteren
beteiligten Flächen mit ihren Randpfaden, einschliesslich eingeschlossener
Inseln derselben Lücke. Bei nativen XTF-AREA-Werten kann
`GEOMETRY_BOUNDARY_MISMATCH` abweichende Transferdaten einer geometrisch
gemeinsamen Kante melden. Der Punkt enthält `kind` und die Ordinaten `x` und
`y` als Dezimalstrings in Achsenreihenfolge und Einheiten des Modells. `kind`
unterscheidet `intersection`, `shared-boundary`, `contained-boundary`, `outside-boundary`,
`gap-boundary` und `vertex`. Ein berechneter Punkt kann gerundete Ordinaten
haben. Die Textausgabe nennt den Punkt als `XY=(x, y)` zusammen mit den
beteiligten Datenorten. Bei verletzten Geometrieconstraints beschreibt
`geometryEvidence` den konkreten Geometriekonflikt innerhalb der Diagnose
für die verletzte Regel.

Vor dem Datensatzabschluss meldet das Kommando die
betroffene Phase und die bis dahin verfügbaren Diagnosen. Ist `completed`
false, zählt `violations` nur die bis zur Unterbrechung beobachteten
Verletzungen. Die Versionsabfrage
verwendet den Status `ok` und die Phase `version`.

Bei nachgewiesenen Verletzungen und zugleich offenen Regeln gilt Exitcode 1.
Technische Fehler und kontrollierte Abbrüche führen auch nach bereits
beobachteten Verletzungen zu Exitcode 3 beziehungsweise 4. Schlägt das
Schreiben fehl, ist ein vollständiges JSON-Dokument unter Umständen nicht
mehr verfügbar.
