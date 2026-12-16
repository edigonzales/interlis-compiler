# Compiler-CLI

Die [Compiler-Anleitung](compiler.md) führt anhand von Beispielen in die Bedienung ein.

`./gradlew :interlis-compiler-cli:installDist` erzeugt den modularen
Launcher unter `interlis-compiler-cli/build/install/interlis-compiler/bin`. Im entpackten
SDK liegt er unter `cli/bin`. Windows verwendet `interlis-compiler.bat`.
`help` dokumentiert die verfügbaren Befehle und ihre Optionen.

```sh
interlis-compiler-cli/build/install/interlis-compiler/bin/interlis-compiler check \
  --root Survey --diagnostic-language de \
  testdata/models/base24.ili testdata/models/survey24.ili
```

## Befehle, Ein- und Ausgaben

Die gleichwertigen Befehle `check` und `compile` lösen Importe auf und prüfen
die angeforderten und importierten INTERLIS-Modelle auf Syntax- und
Semantikfehler. Mit `--root` bleiben zusätzliche lokale Dateien als mögliche
Eingaben verfügbar.

`analyze` liefert den Analysestand und kann bei fachlichen Fehlern eine partielle
Sicht mit Diagnosen ausgeben. `diagram` unterstützt `--format mermaid`
(Standard), `--format plantuml` und `--format json`. Mermaid und PlantUML
stellen geeignete binäre Assoziationen als Kanten mit Rollen und Kardinalitäten
an beiden Enden dar. Komplexe Assoziationen bleiben als gekennzeichnete Knoten
sichtbar. Aufzählungsdomänen, abstrakte Klassen, Strukturen und übrige Domänen
werden mit Stereotypen gekennzeichnet. `version --json` unterscheidet Projekt-,
API-, Protokoll-, Diagnosekatalog-, Format- und Diagrammversion.

Skripte, die Versionsangaben bisher über `capabilities` gelesen haben,
verwenden `version --json`. Der bisherige Befehl wurde entfernt.

`version` zeigt in der ersten Zeile die vollständige Buildrevision.
In `version --json` und im SDK-Versionsmanifest steht sie im optionalen
Stringfeld `gitCommit`. Der SHA bezeichnet den committeten Stand zum
Buildzeitpunkt. Das Banner von `check` verwendet die ersten acht
Hexzeichen. Die Ausgabe von `version` nennt auch die laufende JVM und
die Parserherkunft.

Exitcodes sind 0 für den erfolgreichen Befehl, 1 für fachliche Ablehnung
oder Betriebsfehler, 2 für Bedienfehler, 3 für interne Fehler und 4 für Abbruch.
In `format --check` bezeichnet 1 auch einen Formatierungsbedarf.
`--json` schreibt bei den unterstützten Befehlen ein vollständiges
JSON-Ergebnis nach stdout. Textdiagnosen gehen nach stderr. Datenströme und
Dateien bleiben UTF-8 und frei von automatisch eingefügten ANSI-Sequenzen.

Fatale lokale Ladefehler nennen die Quellen-URI und den konkreten Ladegrund,
etwa ungültiges UTF-8. Das JSON-Ergebnis führt dafür den Code `ILI-RES-0003`
und die Diagnoseargumente `source` und `reason`. Der Exitcode ist 1.

Ein Abbruch ergibt Exitcode 4 und `cancellation.reason` im JSON-Ergebnis.
Überschreitet eine Quelle bei der Workspace-Aufnahme die UTF-16-Grenze,
steht zusätzlich `cancellation.updateCode` auf `SOURCE_LIMIT_EXCEEDED`.
Interne Fehler ergeben Exitcode 3 und `failureId`.

Bei einer Ablehnung durch das Compiler-Gate enthält das JSON-Ergebnis von
`check` und `compile` zusätzlich das Objekt `rejection`. `reasons`
enthält die stabilen Namen der Ablehnungsgründe, zum Beispiel `SOURCE_ERRORS`
oder `MISSING_INPUT`. `unsupportedFeatureIds` enthält die IDs fehlender
Sprachunterstützung und ist sonst leer. Das Objekt ergänzt die bestehende
Antwort mit `status` und `diagnostics`.

## JVM-Einstellungen der Compiler-CLI

Die Startskripte der Compiler-CLI setzen unter Unix und Windows standardmässig
`-XX:TieredStopAtLevel=1`. Damit begrenzt HotSpot die JIT-Kompilierung auf
die erste Stufe (C1). Das spart bei kurzen Prüfungen oft Zeit und Speicher.
Die Einstellung gilt auch für die CLI im SDK und im Plattform-ZIP.
Wer die Java-API direkt aufruft, behält die Einstellungen der eigenen JVM.

Das Plattform-ZIP enthält einen beim Build erzeugten AOT-Cache für
schnellere Starts. Fehlt `runtime/lib/compiler.aot` oder kann HotSpot
die Datei nicht verwenden, läuft die CLI ohne diesen Cache weiter.
Hinweise dazu erscheinen auf `stderr`. Die CLI legt beim Start keinen
Ersatz an. Mit `INTERLIS_COMPILER_OPTS=-XX:AOTMode=off` lässt sich der
AOT-Cache abschalten. Der Modellcache für HTTP-Zugriffe bleibt davon
unabhängig.

Bei vielen gemeinsam kompilierten Modellen kann C1 die Laufzeit verlängern.
Mit `INTERLIS_COMPILER_OPTS` lassen sich alle vier HotSpot-Stufen freigeben.
In einer POSIX-Shell gilt die folgende Einstellung nur für diesen Aufruf.

```sh
INTERLIS_COMPILER_OPTS="-XX:TieredStopAtLevel=4" \
  interlis-compiler check Modell.ili
```

Unter Windows gilt die Einstellung in der aktuellen Eingabeaufforderung
(`cmd.exe`), bis du die Variable wieder löschst oder das Fenster schliesst.

```bat
set "INTERLIS_COMPILER_OPTS=-XX:TieredStopAtLevel=4"
interlis-compiler.bat check Modell.ili
```

## Diagnosen und Farbe

`--diagnostic-language de|en` wählt die Sprache der Diagnosen und
Laufmeldungen. Standard ist Englisch. Die Textdiagnose beginnt mit
`Error:`, `Warning:`, `Info:` oder `Hint:`, gefolgt von der Quellposition
soweit verfügbar und der Meldung. Dateipfade im Arbeitsverzeichnis
erscheinen relativ, externe Dateipfade absolut. HTTP-Adressen werden
bereinigt. Diagnosecodes stehen in der strukturierten Ausgabe.
`--diagnostic-context` ergänzt bei `check`, `compile`, `analyze`, `diagram` und
`format` sichere Quellausschnitte, verwandte Fundstellen und Hinweise.
Quellframes zeigen bis zu drei revisionstreue
Zeilen mit höchstens 160 sichtbaren Spalten. Bei unsicherer Unicodebreite
ersetzt ein UTF-16-Hinweis das Caret. Steuerzeichen werden druckbar escaped.

Seit `cli-standard/v2` zeigen `check`, `compile`, `analyze` und `diagram`
standardmässig Laufmeldungen auf stderr, auch bei Umleitung und in CI.
Entferne `--verbose` aus bestehenden Aufrufen. Die CLI lehnt den früheren
Schalter mit Exitcode 2 ab. Für das bisherige stille Verhalten verwende
`--quiet`. Diagnosen, Warnungen, Fehler und Abbruchgründe bleiben sichtbar.
`--diagnostic-context` funktioniert auch mit `--quiet`.

Die CLI meldet lokale Suchen, Repositorysuchen, Modellauswahlen und tatsächliche
Downloads laufend. Die Auswahl nennt Modellname, Version und
bereinigte Quelladresse auf einer Zeile. `cache hit` zeigt den
vollständigen Pfad einer tatsächlich gelesenen
persistenten Modellcachedatei. Beim Lock-Replay folgt die ursprüngliche
Quelladresse. Metadatentreffer werden über die strukturierte Laufbeobachtung
erfasst. Explizite Pins sowie das Lesen und erfolgreiche Schreiben von
Locks erscheinen ebenfalls auf stderr.

Die Laufanzeige beginnt
mit der Compilerversion und, wenn beim Build verfügbar, der Kurzform
der Buildrevision. Sie endet mit dem Laufstatus und der lokalen Uhrzeit
im Format `yyyy-MM-dd HH:mm:ss`. Die Abschlussmeldung unterscheidet Erfolg,
Fehler und Abbruch.
`--json` und `--explain-config` schalten die Laufanzeige aus.
`diagram --format json` schreibt das Diagramm auf stdout und zeigt die
Laufmeldungen auf stderr, sofern du kein `--quiet` angibst.
Adressen und Pfade in der Suchanzeige stehen in spitzen Klammern.

Nach `Info: ` stehen neun Zeichen für die Tätigkeit und ein Leerzeichen.
Der erste Wert beginnt in beiden Sprachen in Spalte 17. Eine Leerzeile trennt
die lokale Suche von der Repositorysuche. Weitere Leerzeilen stehen vor und
nach dem Meldungsblock. Ohne Zwischenmeldungen folgen Version und Abschluss
direkt aufeinander.

Bei einer lokalen Suche in einem einzigen Verzeichnis nennt `skipping` nur
den Dateinamen. Bei mehreren Verzeichnissen erscheint der vollständige Pfad.

Beispiel für eine erfolgreiche Suche und Prüfung

```text
Info: interlis-compiler 0.2.0-SNAPSHOT (150b2c4b)

Info: scan      </project/models>
Info: skipping  <Old.ili> (invalid UTF-8)

Info: lookup    <Units> in <https://models.interlis.ch/>
Info: selected  <Units> (2012-02-20) from <https://models.interlis.ch/refhb23/Units-20120220.ili>
Info: cache hit </home/user/.interlis-cache/45a233d3f2a681f2573965fb9ee6a98d279bdadbca94107874a22aa0c733a92d>

Info: ...compiler run done 2026-12-04 14:30:00
```

Beispiele für explizite Pins, einen Download und das erfolgreiche Schreiben
eines Locks

```text
Info: pin model <Text> (2018-11-19)
Info: pin URI   <https://models.interlis.ch/ilimodels.xml>
Info: download  <https://models.interlis.ch/refhb23/Text.ili>
Info: save lock <project.lock>
```

Beim Lock-Replay bleiben die früheren Suchschritte als Provenienz erhalten.
Die Quelladresse der gelesenen Cachedatei folgt auf einer eingerückten Zeile.

```text
Info: read lock <project.lock>
Info: cache hit </home/user/.interlis-cache/45a233d3f2a681f2573965fb9ee6a98d279bdadbca94107874a22aa0c733a92d>
      source:   <https://models.interlis.ch/refhb23/Units-20120220.ili>
```

Fachliche Fehler und Ressourcenabbrüche im Textmodus

```text
Error: models/MyModel.ili:42:17: The name 'Parcel' cannot be resolved at this location.
Error: compiler run cancelled: resource limit exceeded
```

Auszug aus der entsprechenden strukturierten Diagnose eines Namensfehlers

```json
{"code":"ILI-SEM-0001","severity":"ERROR","message":"The name 'Parcel' cannot be resolved at this location."}
```

`--color=auto|always|never` oder `--color MODE` gilt für die fünf
Diagnosebefehle. AUTO färbt nur sicher interaktives stderr. Umleitung,
nichtleeres `NO_COLOR` und `TERM=dumb` deaktivieren AUTO. Unter Windows bleibt
AUTO konservativ farbfrei. ALWAYS und NEVER legen die Entscheidung explizit
fest. JSON, Format-/Diagramm-stdout und Ausgabedateien bleiben farbfrei.

## Repositories und Locks

Bei `check`, `compile`, `analyze` und `diagram` sucht der CLI-Host fehlende
Modelle standardmässig zuerst in den Verzeichnissen der angegebenen
`.ili`-Dateien. Die Suche liest Modellköpfe aus den unmittelbar benachbarten
`.ili`-Dateien und lädt die ausgewählten Dateien für die fachliche Prüfung.
Für weiterhin fehlende Modelle
folgt `https://models.interlis.ch/`. Ein Aufruf mit vollständig lokal
aufgelösten Modellen benötigt keinen Netzwerkzugriff. Mit `--offline`
verwendet der HTTP-Fallback nur verifizierte Cacheinhalte.

Bei der offenen lokalen Suche überspringt die CLI optionale Nachbardateien
mit ungültigem UTF-8. Die Laufanzeige nennt die betroffene Datei und den Grund
als Suchinformation. Explizit übergebene, gepinnte und im Lock festgelegte
Dateien müssen gültiges UTF-8 enthalten.

Eine explizite Repositoryliste ersetzt diese Standards. `--repository`
ist wiederholbar. `--repositories "aaa.xml;bbb.xml"` fügt mehrere Einträge
in der angegebenen Reihenfolge ein und lässt sich mit `--repository`
kombinieren. Jeder Eintrag ist ein Verzeichnis oder eine Basis-URL mit
`ilimodels.xml` oder ein direkter Pfad beziehungsweise eine URL zu einem
XML-Modellindex. Relative Modelldateien beziehen sich auf das Verzeichnis
des Indexes. Mit `--root` kann ein Modell auch ohne lokale Datei
ausgewählt werden. Zur Auswahl und Reproduktion dienen `--model-pin`,
`--source-pin`, `--read-lock` und `--write-lock`. Weitere Optionen sind
`--cache`, `--no-cache`, `--offline`, `--warnings allow|reject`,
`--config FILE` und `--explain-config`.

`--config` liest explizite UTF-8-Java-Properties bis 1 MiB. Unbekannte
und doppelte Schlüssel sind Bedienfehler. CLI-Werte ersetzen den jeweiligen
Dateiwert. `--explain-config` gibt die wirksamen Werte und ihre Herkunft als
JSON aus und redigiert Zugangsdaten und Queries. Lokale Pfade beziehen sich
auf das Arbeitsverzeichnis. Die [Repositoryregeln](../contracts/repositories.md)
beschreiben Indexauswahl, Cachefristen, Offlinebetrieb, Netzwerk und Locks.

Ein Lock dokumentiert die tatsächlich aufgelösten Quellen. Beim erneuten
Lesen eines Locks für die Standardsuche müssen darin erfasste benachbarte
Modelldateien weiterhin an ihrem gespeicherten Pfad verfügbar sein.
`check` und
`compile` schreiben ihn nach erfolgreicher Kompilierung, `diagram` nach
erfolgreicher Projektion und `analyze` nach abgeschlossener Analyse
einschliesslich fachlicher Diagnosen. Ausgabekollisionen mit Eingabe- oder
Repositoryquellen werden geprüft.

## Formatieren

`format` arbeitet auf lokalen Quellen und unterstützt keine
Repositoryoptionen. `--check` prüft Formatierungsbedarf, `--write` ersetzt
die gelesene Datei nach erneuter Inhaltsprüfung atomar. Der Formatter
verwendet den Solothurner Stil, Formatversion 2.0. Die Zielbreite
`--max-line-width` ist weich und liegt zwischen 40 und 240 Codepoints.
Standard sind 120. Der [Formatvertrag](../contracts/formatting.md) beschreibt
werttragende Texte, Zeilenenden und Sicherheitsregeln.

## Netzwerkeinstellungen

Die Repositorybefehle unterstützen `--connect-timeout SECONDS`,
`--read-timeout SECONDS`, `--request-timeout SECONDS|off`,
`--proxy HOST`, `--proxyPort PORT` und `--no-proxy`. Die Defaults sind
15 Sekunden für Verbindungen, 40 Sekunden für Leseinaktivität und kein
Requestgesamtlimit. Die JVM liefert die Proxywahl, sofern kein Modus
explizit gesetzt ist. Ein manueller Proxy verwendet standardmässig Port 80.

Die Properties verwenden dieselben Namen ohne führende Bindestriche.
Die CLI überschreibt die Datei. Auf derselben Ebene schliesst aktives
`no-proxy` einen Proxyhost und Proxyport aus. CLI-`--no-proxy` entfernt
Host und Port aus der Datei. CLI-`--proxy` setzt einen expliziten Host und
übernimmt gegebenenfalls den Dateiport. Ein Port allein erfordert einen
wirksamen Host. `--explain-config` zeigt die abgeleitete Proxywahl
`system`, `direct` oder `http` und ihre Herkunft. Die Validierung erfolgt
vor Quellenzugriff und Netzbeschaffung.

Der Standardcache liegt unter `~/.interlis-cache`. Eine abweichende
`--cache`-Ablage oder `--no-cache` gilt für diesen Prozess. Offline benutzt
ausschliesslich vorhandene verifizierte Inhalte. Ein fehlender erforderlicher
Cacheeintrag führt zu `OFFLINE` mit Quelle und Grund. Locks binden ihre
Bytes über den Digest und frieren ungepinnte lokale Projekttexte nicht ein.

Unter `by-url` zeigt die Datei `.current.xml` den zuletzt vollständig
geladenen Stand einer URL. Für `https://models.example.ch/ilimodels.xml`
liegt sie unter `by-url/https/models.example.ch/ilimodels.xml/.current.xml`.
Der darin angegebene SHA-256 bezeichnet die Datei mit den Originalbytes
direkt im Cacheverzeichnis. Für die freie Offline-Suche nach der
Layoutumstellung füllt ein Online-Lauf die neuen URL-Zuordnungen.
Vorhandene Lockdateien können ihre gespeicherten Inhaltsbytes weiterhin
direkt laden.

## Einbettung und Ausgabegrenzen

Das Kommandoschema ist die gemeinsame Quelle für Parser und Hilfe. Es
prüft unbekannte oder doppelte Optionen, fehlende Werte und `--`. Die
geparsten Vorkommen sind geordnet und unveränderlich. Ein eingebetteter
Host übergibt Arbeitsverzeichnis, Home, Streams und Compiler-Dienste
explizit. Injizierte Streams bleiben beim Aufrufer. Der Host schliesst
seinen eigenen Lauf erst nach Ausgabe und Flush ab. Ein erfolgreicher
Compilerkindlauf kann deshalb zu einem operationalen Hostfehler führen.

Datei- und Lockziele werden vor dem Schreiben geprüft. Nach Auflösung
prüft der Host zusätzlich Kollisionen gegen die tatsächlich geladene
Closure. Der Ergebniswert listet fertiggestellte Artefakte in Reihenfolge
mit Art, URI und Bytezahl, auch wenn ein späterer Schreib- oder
Flushschritt scheitert. Eine vorhandene Gate-Ablehnung bleibt strukturiert
im Ergebnis erhalten.
