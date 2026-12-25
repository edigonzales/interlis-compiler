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

Bei `--model` und nachträglich über ein Mapping gewählten XTF-2.4-Dateien
dürfen weitere, unbenutzte Modelle im Header stehen. Für einen tatsächlich
übertragenen Referenzbasket ausserhalb des Plans ist `--ref-model NAME`
erforderlich. Automatisch ermittelte Primärmodelle und direkt über
`--refdata` gelieferte Header werden weiterhin vorab aufgelöst.
Die Referenzobjekte liefern Vergleichswerte und sind keine Prüfsubjekte.

## Validierungsmodelle und Plugins

`--validation-model NAME` aktiviert die virtuellen Sichten aus den `VIEW TOPIC`s
eines zusätzlichen Modells. Die Modellauflösung verwendet dieselben Quellen
wie für die Fachmodelle. Prüfdaten und Referenzdaten behalten ihre eigenen
Transferwurzeln. Im XTF genügt der Header mit den tatsächlichen Fachmodellen.
Mehrere Prüfmodelle lassen sich durch Wiederholen der Option kombinieren.

```sh
interlis-validator --model Points --validation-model HeightChecks points.xtf
interlis-validator --validation-model JavaHeightChecks --plugin ./heights.jar points.xtf
```

`--plugin FILE` lädt pro Angabe genau ein explizit ausgewähltes modulares
Java-25-JAR. Das Modul stellt `guru.interlis.validation.ValidationFunctionProvider`
über `provides` bereit. Lokale Abhängigkeiten liegen in `lib/` neben dem
JAR und werden über die Modulabhängigkeiten aufgelöst. Für jedes Plugin
entsteht eine eigene `ModuleLayer`. Plugins laufen mit den Rechten des
Validatorprozesses. Verwende nur vertrauenswürdigen Code. Es gibt weder
einen automatischen Plugin-Download noch eine Suche im Arbeitsverzeichnis.

Unpassende Registrierungen und doppelte Implementierungen führen zu Exitcode 3.
Fehlt eine benötigte Implementierung, nennt `unchecked` die offene Regel
und die zugehörigen Funktionsnamen. Eine nachgewiesene Verletzung führt auch
dann zu Exitcode 1. Ohne Verletzung bleibt der Lauf unvollständig (Code 5).

Das [Höhenbeispiel](../../examples/sdk/validation/functions/README.md) enthält
alle Modelle, ein XTF, die Java-Implementierung und den Bau des Plugins.
Die CLI registriert `ObjectPool_V1_0.allObjects` und `filter` für die
Modellversion `2025-06-25`. Sie registriert auch `Text_V2.substring`,
`Math_V2_1.add`, `mod`, `toNumeric` und `sum` sowie `Elements_V1_0.coalesceN`,
`concat` und `valuesOfPathAnyStructure`. Für diese
[Funktionsversionen und Pfade](../contracts/transfer-and-validation.md#text-math-und-elements)
genügen die importierten ILI-Modelle. Das externe [DMAV-Paket](https://github.com/edigonzales/dmav-validation)
liefert die Topologiefunktionen, GWR, Testdaten und Modellprofile. Bei einem
direkten Aufruf wird die Topologie mit `--plugin dmav-topology.jar` aktiviert.

`--parameter Modell.Name=Wert` ist wiederholbar. Die Deklaration im kompilierten
Modell bestimmt den Typ. Die CLI akzeptiert Text, dezimale Zahlen ohne Exponent
und die booleschen Werte `true` und `false`. Der Wert darf weitere Gleichheitszeichen
enthalten. Unbekannte und doppelte Parameter sowie unpassende Werte sind
Optionsfehler (Exitcode 2). Unbelegte Modellparameter lassen betroffene Prüfungen
mit `MISSING_RUNTIME_CONTEXT` offen. Das SDK verwendet `RuntimeBindings`.

## INI-Konfiguration

`--config` wählt eine einzige UTF-8-Datei oder eine lokale `ilidata:`-Kennung.
Regeln und Verweise dürfen gemeinsam in jeder Datei stehen. Für die
[Beispielmodelle](../../examples/sdk/validation/functions) genügt diese Datei
`checks.ini` im Beispielverzeichnis.

```ini
["PARAMETER"]
additionalModels="HeightChecks"

["HeightChecks.Checks.Measured.NonZero"]
message_de="Die Höhe darf nicht null sein."
message_fr="La hauteur ne doit pas être nulle."
```

```sh
interlis-validator --config checks.ini --explain-config --json
interlis-validator --offline --config checks.ini --language fr points.xtf
```

Mit `--explain-config` zeigt die CLI die wirksamen Werte, die beteiligten
Dateien, die Herkunft und überschriebene Werte. Ohne Primärdateien und
`--model` bleiben Modellbedingungen offen. Mit Dateien werden nur die
Primärheader geprüft. Die CLI prüft vorhandene Mapping-Dateien, führt keine
Fachregeln aus und lädt keine Plugins. Die Bindung an die Deklarationen
und die Auswahl tatsächlicher Referenzen erfolgen im Validierungslauf.

### Allgemeine und bedingte Zusatzmodelle

`["PARAMETER"]` gilt für die ganze Lieferung. Wer dieselbe INI für mehrere
Fachmodelle einsetzt, kann Prüfmodelle gezielt zuordnen. Eine Datei
`regional.ini` kann beispielsweise eine gemeinsame Basiskonfiguration und
eine eigene Meldungsdatei einbinden.

```ini
[CONFIGURATION]
baseConfig=file:base.ini
org.interlis2.validator.config=file:messages.ini

[interlis.validator.model.Points]
additionalModels="HeightChecks"

[interlis.validator]
language=fr
scope=449
refmapping=file:mapping.xtf
```

`HeightChecks` wird hier nur für das gewählte Primärmodell `Points` aktiviert.
Die View definiert die fachliche Auswahl. `--validation-for NAME` begrenzt die
bedingte Aktivierung auf angegebene Primärmodelle. Globale und explizite
`--validation-model`-Angaben bleiben aktiv.

| Abschnitt | Unterstützte Einstellungen |
|---|---|
| `[CONFIGURATION]` | `baseConfig`, `org.interlis2.validator.config`, `ch.interlis.referenceData` |
| `[ch.ehi.ilivalidator]` | `config`, `models`, `refmapping`, `allObjectsAccessible=true` |
| `["PARAMETER"]` | `additionalModels`, `validation="on"` |
| `[interlis.validator]` | `scope`, `language`, `refModels`, `refdata`, `refmapping` |
| `[interlis.validator.model.NAME]` | `additionalModels` |
| Vollständiger Constraintname in eckigen Klammern | `message` und `message_Sprachcode` |

Die letzten beiden Modellformen und `[interlis.validator]` gehören zum
Konfigurationsformat dieses Validators. Die unterstützten ilivalidator-Schlüssel
sind eine Teilmenge. `allObjectsAccessible=true` bestätigt die Vorgabe
`supplied-dataset`. Eine explizite CLI-Option `--partial` hat Vorrang.
Unbekannte Optionen, `skipBaskets`, `degeneratedArcValidation=off`,
Attributplatzhalter in INI-Meldungen sowie Abschalten oder Umstufen von
Constraints führen zu Code 2. Eine INI kann keine Plugins laden.

Die CLI hat Vorrang vor der aktuellen Datei, deren `config`-Verweisen,
`baseConfig` und Standardwerten. `config` und
`org.interlis2.validator.config` bezeichnen denselben Schlüssel. Bei mehreren
durch Semikolon getrennten Basen gewinnt für Einzelwerte die erste.
`models` ersetzt die geerbte Primärmodellauswahl. `additionalModels`,
`refModels`, `refmapping` und `refdata` ergänzen die geerbten Listen in
Anwendungsreihenfolge. Gleiche Einträge erscheinen nur einmal. Ein eigenes
`NULL` entfernt die geerbte Einstellung oder leert die betreffende Liste.
Zyklische Verweise und doppelte Schlüssel in derselben Datei sind Fehler.
Kommentare beginnen auf einer eigenen Zeile mit `;`, `#` oder `!!`.

`--language` wählt einen zwei- oder dreistelligen Kleinbuchstabencode, Vorgabe
`de`. Vorrang haben die sprachspezifische und dann die allgemeine INI-Meldung.
Danach folgen die entsprechenden Modellmetadaten und der Standardtext.
Die Ausgabe verwendet denselben Text auf der Konsole, in JSON und in beiden Logs.

### Lokale Referenzdaten und Scope

```sh
interlis-validator --offline --repository ./models --data-repository ./data \
  --config ilidata:regional.validation --scope 449 \
  --refmapping file:./mapping.xtf --ref-model ExtraCatalog input.xtf
```

`--data-repository` erwartet ein lokales Verzeichnis mit `ilidata.xml`.
Der Katalog muss ein XTF-2.3-FULL-Transfer mit `DatasetIdx16` in der Version
`2018-11-21` oder `2022-10-10` sein. Die Modellversion im Header wählt den
Leseplan. Das Attribut `version` des Datensatzes steuert zusammen mit
`precursorVersion` die Auswahl der Daten. Unbekannte Modellversionen und
fehlerhafte Transferstrukturen ergeben einen Konfigurationsfehler.
`--repository` bestimmt weiterhin die Modellquellen. `--config`, `--refmapping`
und `--refdata` akzeptieren Dateipfade, lokale `file:`-URIs und
`ilidata:`-Kennungen aus den angegebenen Katalogen. `--data-repository`,
`--refmapping`, `--ref-model` und `--refdata` sind wiederholbar.
Pfade gelten relativ zur deklarierenden INI, zur Mapping-XTF, zum Katalog
oder auf der Kommandozeile zum Arbeitsverzeichnis. Im URI-Feld einer
Mapping-XTF ist beispielsweise `file:../data/catalog.xtf` zulässig.
`./catalog.xtf` allein ist dort ungültig.

Der fachliche `--scope` ist Text und erhält führende Nullen. Der Wert bindet
`IliVRuntime_V1_0.Scope`, sofern deklariert. Ohne explizites `--scope` dient
`--parameter IliVRuntime_V1_0.Scope=…` als CLI-Wert.
`--scope-parameter Modell.Name` bindet denselben Wert zusätzlich nach dem
deklarierten Parametertyp. Der JSON-Bericht trennt `validationScope` vom
Prüfumfang `scope`.

Der Host kombiniert alle passenden Einträge des
[Mapping-Modells](http://models.ilitools.ch/contrib/IliVRefData_V1_0.ili).
Er berücksichtigt Topic und Scope gemeinsam, nur Scope sowie nur Topic.
Ohne Scope greifen nur scopelose Topic-Einträge. Ignorierte Einträge
bleiben inaktiv. Ein ausdrücklich konfiguriertes Mapping ohne jeden Treffer
führt zu Code 5 und `completed: false`, auch bei direkten Referenzen.
Die Felder `primaryTopics`, `unmatchedTopics` und `mappedReferences`
beschreiben die Auswahl. Weitere Regeln stehen im
[Hostvertrag](../contracts/transfer-and-validation.md#lokale-referenzdatenauswahl).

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
| 0 | `passed` | Prüfung im gewählten Umfang abgeschlossen und ohne Fehler, Warnungen sind möglich |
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

Bei ausgewerteten View-Constraints enthält JSON zusätzlich `viewConstraints`.
Jeder Eintrag nennt `view`, `constraint`, `status` und `occurrences`.
`CHECKED` zählt auch Auswertungen mit einer Verletzung. `UNDEFINED_BY_DATA`
kennzeichnet fachlich undefinierte Werte und bleibt von einer fehlenden
Implementierung unterscheidbar.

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

## CSV-Referenzdaten

Primäre CLI-Eingaben bleiben XTF. Eine INI definiert eine benannte,
modellgebundene CSV-Quelle. Das Beispiel liest die Spalten number und
label als Attribute Code und Name.

```ini
[interlis.validator.datasource.places]
format=csv
class=Directory.Entries.Place
source=file:places.csv
delimiter=";"
map.number=Code
map.label=Name
ignoreUnmappedColumns=true
cacheTTL=PT12H
```

```sh
interlis-validator --config checks.ini --refdata datasource:places data.xtf
```

Alternativ darf ein `IliVRefData_V1_0`-Eintrag `datasource:places` als
refdata angeben. Die zusätzliche Einstellung `topic=Model.Topic` aktiviert
eine Quelle automatisch bei einem passenden primären Basket. Die Auswahl
erfolgt einmal pro Name. Bei später Auswahl muss das Zielmodell bereits
im kompilierten Modellverbund stehen oder per `--ref-model` angegeben werden.
Die Referenzobjekte tragen nicht zur Anzahl geprüfter Objekte bei.

- `source` akzeptiert lokale Pfade relativ zur deklarierenden INI,
  `file:`, eine lokale `ilidata:`-Kennung für eine Datei vom Typ `text/csv`
  oder eine HTTP(S)-URL. Der Platzhalter `${today:dd-MM-yyyy}` im URL-Text
  verwendet den aktuellen Tag in Europe/Zurich.
- Der Default ist UTF-8, Kopfzeile, Komma, doppelte Anführungszeichen und
  leeres Feld für Abwesenheit. `encoding`, `delimiter`, `quote`, `nullLiteral`
  und `tidColumn` passen das an. Bei `header=false` ist `columns=a,b,c`
  erforderlich. Gleichnamige Attribute werden automatisch gebunden.
  `map.<Spalte>` verlangt die Spalte explizit.
- Nur `--online-refdata` erlaubt Downloads ausgewählter CSV-Quellen.
  `--offline` schliesst diese Freigabe aus. `--offline-models` hält die
  Modellauflösung auch bei freigegebenen CSV-Downloads lokal.
  `--explain-config` zeigt die Einstellungen ohne Abruf.
- Der Cache liegt unter `~/.interlis/reference-data`. Für den Schlüssel
  zählen URL-Vorlage und Leseoptionen. Ein Tageswechsel verkürzt die TTL
  von standardmässig zwölf Stunden nicht. Pro Download sind höchstens
  256 MiB zulässig. Bei einem Fehler bleibt die bisherige Datei erhalten.
  Ein fehlender frischer Offline-Stand führt zu Code 5, nachgewiesene
  Verletzungen haben Vorrang. Eine explizit angegebene fehlende Datei
  oder ein fehlgeschlagener Download ergibt Code 3.
- JSON zeigt `inputs[].format=csv`, `datasource` und bei fehlendem
  Offline-Stand `unavailableSources`. Der [Transfervertrag](../contracts/transfer-and-validation.md#csv-als-transferadapter)
  beschreibt Typen, Grenzen und Fehlerbehandlung.
