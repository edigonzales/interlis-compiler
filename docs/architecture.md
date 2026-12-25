# Architektur

Der Compiler bildet aus versionierten Quellen einen getypten semantischen
Graphen. Workspace und Hosts verwalten Quellen, Revisionen, Beschaffung und
Veröffentlichung. Projektionen verwenden die öffentlichen semantischen
Sichten. Der Compiler benötigt dafür weder Dateisystem noch Netzwerk, JDBC,
Editortransport oder grafische Laufzeit.

## Module

Die folgende Tabelle nennt direkte Projektabhängigkeiten aus den
JPMS-Deskriptoren. Java-Pakete und Module verwenden die Basis `guru.interlis`.
Die Gradle-Teilprojekte deklarieren die konkreten Abhängigkeiten und Scopes.

| JVM-Modul | Direkte Projektabhängigkeiten | Zuständigkeit |
|---|---|---|
| `interlis-model` | – | Quellenwerte, Diagnostik, Laufkontext, semantischer Graph und Schemasicht |
| `interlis-compiler` | model | Parseradapter, eigene Syntax, Bindung, Analyse und Gültigkeitsgate |
| `interlis-workspace` | compiler, model | Versionierte Änderungen, Resolver-SPI, Invalidierung und Sprachabfragen |
| `interlis-repository` | workspace, model, compiler, transfer, xtf | Datei-/HTTP-Host, Indexe, Beschaffung, Cache und Lock |
| `interlis-projection` | compiler, model | Diagramm-DTOs, Dokumentationsprojektion und Rendering |
| `interlis-transfer` | model | Formatunabhängige Transferpläne, Objektwerte und Streaming-Protokoll |
| `interlis-validation` | transfer | Revisionsgebundener Regelplan sowie lokale und datensatzweite Validierung neutraler Transferereignisse |
| `interlis-validation-host` | validation, repository, compiler, transfer, xtf, csv | INI, bedingte Modellauswahl, Scope, Meldungen, lokale Referenzen und HTTP-Cache |
| `interlis-validation-functions` | validation, compiler | Provider für ObjectPool, Text, Math und Elements, INTERLIS-Fragmentparser für Filter und Pfade |
| `interlis-validation-jts` | validation, JTS | Optionales JVM-Modul für analytische Geometrieoperationen |
| `interlis-validation-mvstore` | validation, H2 MVStore | Optionaler JVM-Speicher für einen Datensatzlauf |
| `interlis-xtf` | transfer, model | XML-Adapter für XTF 2.3 und 2.4 |
| `interlis-csv` | transfer, model | Modellgebundener CSV-Reader für ein flaches Klassenformat |
| `interlis-explorer` | model, transfer, xtf | [Lokaler DuckDB-Store](contracts/explorer.md) für XTF 2.3 und 2.4 FULL, typisierte IQL und schreibgeschützte SQL-Abfragen |
| `interlis-explorer-host` | model, compiler, workspace, repository, transfer, xtf, explorer | Modellbeschaffung, Transferplanung und temporäre XTF-Importsitzung ohne Desktop |
| `interlis-explorer-gui` | model, repository, transfer, explorer, explorer-host, validation, validation-jts | Swing-Adapter für Objektinspektion, Abfragen, Navigation und Einzelobjektprüfung |
| `interlis-compiler-cli` | compiler, model, repository, workspace, projection | CLI, Prozessgrenzen, Präsentation und Ausgabe |
| `interlis-validator-cli` | compiler, workspace, repository, transfer, xtf, csv, validation, validation-host, validation-functions, validation-jts, validation-mvstore, Gson | JVM-Host für Modellbeschaffung, XTF-Dateien und Validatorausgabe |
| `interlis-compiler-gui` | model, compiler, workspace, repository | Desktop-Prüfung lokaler Modelle, Meldungstabelle und Quellnavigation |
| `interlis-lsp` | workspace, compiler, projection, model, repository | LSP-/Editorhost, Scheduling und Ausgaben |
| `interlis-wasm-bridge` | workspace, compiler, projection, model | Gemeinsames JSON-Protokoll und Sitzungen |

Gradle baut alle JVM-Module. TeaVM und Web Image beziehen ihre
Laufzeitclosure aus direkten Gradle-Projektabhängigkeiten. Der Browserharness prüft den Compiler und zeigt Diagramm-DTOs.
Der produktive Renderer liegt im Repository der VS-Code-Extension.

`interlis-dbeaver` ist ein OSGi-Bundle für DBeaver CE 26.2.4 mit Java 25.
Es verwendet den Explorer-Host, Core, Modell, Transferplan und Repository-Dienste.
Neue Verbindungen leiten ihre Modellwurzeln aus der XTF-Datei ab und suchen
zuerst im Transferordner, danach in zusätzlichen Suchorten und zuletzt in
`https://models.interlis.ch/`. Der Explorer-Host und das Validator-CLI
verwenden dieselbe Auflösung für geordnete Modellverzeichnisse und Modellindizes.
Der Verbindungstyp INTERLIS importiert im DBeaver-Verbindungsjob. Die Datenquelle
besitzt die Sitzung und veröffentlicht den aus Transferplan und Store erstellten
Navigator erst nach erfolgreichem Import. Navigatorzugriffe lesen nur diesen
unveränderlichen Stand; Store-Zugriffe laufen je Sitzung serialisiert.
Der IQL-Editor bindet Vorschläge an Dokumentrevision, Cursor und aktive
Sitzung. Syntaxfarben und Vorschläge verwenden die IQL-Dienste des Cores;
für Modellvorschläge liest der Editor nur den bereits importierten
Transferplan. Die automatische und manuelle Vervollständigung verwenden
dieselben Vorschläge.
Die IQL-Ausführung leiht den Store im Abfragejob aus und übernimmt eine
begrenzte typisierte Vorschau aus dem Cursor. Das native DBeaver-Raster
sortiert und filtert diese Vorschau lokal. Seine Zeilen tragen die Herkunft
aus der erzeugenden Sitzung; Zellherkunft bleibt separat.
Der Objektinspektor zeigt die gemeinsame Inspektionshierarchie an. Ein
Sprung lädt die eindeutige Zielposition im Objektjob derselben Sitzung.
Die View übernimmt nur erfolgreiche, noch aktuelle Ladevorgänge. Ihr Verlauf
speichert Objektposition, expandierte Pfade und Detailauswahl pro Besuch.
Die Rasterauswahl bleibt dabei unverändert und bestimmt den Ausgangspunkt
eines neuen Verlaufs.
Das Bundle packt die privaten Laufzeitabhängigkeiten einschliesslich DuckDB JDBC
und seiner nativen Bibliotheken ein. Der Explorer-Store wählt den Treiber aus
seinem eigenen Klassenlader. Eclipse, DBeaver und Gson 2.14.0 kommen von der
Target-Plattform. Das Plugin importiert das Gson-Paket explizit.
[Plugin-Tests, p2-Paketierung und die isolierte Testinstanz](usage/dbeaver.md)
werden unabhängig vom regulären JVM-Check aufgerufen. Plugin-Aufgaben beziehen
DBeaver CE 26.2.4 automatisch oder verwenden ein lokales Target.

Artefaktkoordinate, Dateiname und Modulname sind getrennte Identitäten.
Die JVM-Deskriptoren bestimmen die tatsächlichen Packageexports.
`guru.interlis.model.internal` ist qualifiziert für Compiler und Validator exportiert. `guru.interlis.model.calculation` stellt Compiler, Validator und Explorer über einen qualifizierten Export die Pfadkardinalitäten von Assoziationen, Einheitenfaktoren und kanonischen Unicode-Gewichte bereit. Die Gson-Reflection ist für LSP-Datentypen qualifiziert geöffnet. ANTLR und interne
Compilerklassen bleiben in der Implementierung.

Der Transferkern prüft die Integrität seiner neutralen Ereignisfolge.
Formatadapter verwenden Modell und Transferplan für das Wire-Layout und
melden nicht unterstützte Kodierungen explizit. Modellbasierte Datenvalidierung
ist eine separate Aufgabe; dekodierbare Verstösse bleiben als Transferwerte erhalten.
`interlis-xtf` erhält auch abgrenzbare Darstellungsfehler in bekannten
Feldern als Wertzustand und setzt die Ereignisfolge fort.
Die planunabhängige XTF-Headerabfrage liegt ebenfalls im Codec. Der
Explorer-Host verwendet sie für Modellbeschaffung und Readerwahl. Er
kompiliert über das Compiler-Gate und besitzt pro Sitzung einen temporären
Store. Swing verwendet dieselbe Sitzung für die Anzeige und erstellt
seinen lokalen Validierungsplan aus ihrem Transferplan.
`interlis-validation` bindet Regeln an denselben Schema-Snapshot und prüft
neutrale Transferereignisse. Der Plan ist unveränderlich. Die lokale Sitzung
hält Basketkontext, Zähler und begrenzte Diagnosebeispiele. Die
Datensatzsitzung erfasst Darstellungsfehler bei der Aufnahme vor der
Auswahl der gespeicherten Werte. Sie verwendet einen vom Host
bereitgestellten Byte-Speicher.
Der Regelplan verweist auf die Revision des gebundenen Schemas.
Bei einer Einzelobjektprüfung liefert der Host das Objekt mit dem originalen
Basketkontext. Der Explorer führt die lokale Prüfung mit der JTS-Engine
ausserhalb der Swing-Ereignisverarbeitung aus.
Die Laufzeitabhängigkeiten des Validators bleiben Modell und Transferkern.
Der Host kann `interlis-validation-mvstore` für dateigestützte Prüfungen
wählen. Dieses Modul besitzt die temporären Dateien und bindet H2 MVStore.

Der [Validierungshost](usage/sdk.md#konfiguration-und-referenzdaten) löst
die Konfiguration vor der Modellplanung auf. Er verwendet die lokalen
DatasetIdx16-Kataloge aus `interlis-repository`. Für die Versionswahl teilen
sich Repository und Validator-CLI die Headerabfrage des XTF-Codecs über den
qualifizierten Repository-Export `guru.interlis.repository.header`. Das
Repository bereitet für jede verwendete Modellversion einen eigenen Transferplan
mit gebundenen Feldern vor. Nur der Plan ist über Kataloge hinweg wiederverwendbar.
Das unabhängige Mapping-Schema
enthält die unveränderte ilitools-Quelle `IliVRefData_V1_0` vom 1. Oktober 2025.
Die Primärtopics entstehen bei der Dekodierung. Das gebundene Fachschema bleibt
bei der anschliessenden Referenzauswahl unverändert.

Das [Funktions-API](contracts/transfer-and-validation.md#java-funktionen)
liegt in `interlis-validation`. Der Host wählt die Provider und übergibt
ihre Bindungen bei der Planung. Die CLI registriert die mitgelieferten
Provider aus `interlis-validation-functions` über denselben Vertrag.
Sie verwenden ausschliesslich öffentliche Schnittstellen. Die optionale
Geometrieengine besitzt die räumlichen Indizes. Die Datensatzsitzung
begrenzt die Lebensdauer von Auswahlen, Indizes und Flächenvereinigungen auf ihren Prüflauf.
Externe Provider können numerische Punktmengen halten. Die Geometrieengine verwaltet
räumliche Segmentindizes und die vorbereiteten Ringe der Flächenprüfung.
Die Mengenauswertung liefert externen Funktionen die ausgewählten Zeilen von
`ALL` mit ihrem Ursprung. ObjectPool bindet Filter über die öffentlichen
Syntax- und Validierungsdienste. Das externe [DMAV-Plugin](https://github.com/edigonzales/dmav-validation) verwendet den
abstrakten Geometriedienst, die JTS-Typen bleiben im Geometriemodul.
Nur die Validator-CLI lädt lokale Module
per `ServiceLoader` in eigene JPMS-Layer. Der Compiler bindet Deklarationen
und Attributpfade unabhängig von der Wahl der Implementierung. Die
Transferplanung isoliert die tatsächlich übertragenen Modellwurzeln vom
gemeinsamen Schema für Fach- und Validierungsmodelle.

## Quellen, Identitäten und Zustände

`SourceText` enthält opake `SourceId`, Revision und exakten Text.
`SyntaxSnapshot` bewahrt Tokens, Knoten, Trivia und Syntaxdiagnostik.
`AnalysisSnapshot` bindet den Eingabestand an Syntaxsichten, Abdeckung,
Diagnosen, Graph und Abfrageindizes. Ein partieller Stand kann Navigation
ermöglichen, obwohl eine Bindung oder ein Typ noch ungeklärt ist.
`CompilationGate` veröffentlicht ein unveränderliches `CompiledSchema` für
eine vollständig geprüfte, gültige Closure.

Quellrevisionen steigen pro Quelle, Workspace-Revisionen pro Workspace.
`SnapshotId` schützt vor gemischten Abfragen. Symbolidentitäten sind opak und
bleiben innerhalb einer Sitzung bei eindeutiger Wiedererkennung stabil.
Typ-, Scope- und Ausdrucksidentitäten gehören zu ihrem Snapshot. Qualifizierte
Namen dienen der Sprachsemantik und ersetzen keine dauerhafte Identität.
Fachliche Reihenfolgen liegen in geordneten Werten. Maps dienen als Indizes.
Ein veröffentlichter Snapshot bleibt nach Schliessen des Workspace lesbar.

## Aufbau des semantischen Graphen

`GraphBuilder` komponiert die lauflokalen Fachbinder und ruft sie in einer
festen Reihenfolge auf. Der Deklarationsindex enthält die Eingaben für die
Namensauflösung und den bedarfsweisen Aufbau. Die Deklarationsbindung
liefert bereits vorhandene Symbole und baut weitere Deklarationen bei
Bedarf auf. Die Typbindung kann einen Domänen- oder Attributtyp
reservieren und auflösen, bevor die zugehörigen Constraints gebunden
werden. Rekursionsmengen und fachliche Memos gehören den jeweiligen
Bindern.

`SemanticBuildState` speichert den entstehenden Graphen. Seine lesende
Sicht ist intern und lauflokal. Typisierte Schreiboperationen unterscheiden
die Definition und Vervollständigung von Symbolen, Typ- und
Ausdrucksdaten sowie Basiskanten und effektive Member. Die Fachbinder
erhalten die zu ihrer Aufgabe passenden Schreiboperationen. Referenzen
verwenden eine gemeinsame Registrierung und Sequenz. Geordnete
Zwischenstände erhalten die ursprüngliche Reihenfolge und Herkunft.

Namensbindung, Typbindung, Ausdrücke, Objektpfade, Constraints,
Vererbung und Übersetzung haben eigene Zuständigkeiten. Benannte
Kollaboratoren und Rückaufrufe verbinden die bedarfsweisen Operationen
in einem Lauf. Ein Arbeitsbudget zählt auch bereits verbrauchte
Overlayarbeit. Die Diagnostik schreibt in den laufgebundenen Collector.

Die Übersetzungsbindung prüft und ergänzt die gebundenen Paare bis zum
Abschluss. Nach Transfernamespace und Predefined-Abschluss friert der
Speicher den Graphen ein. Die Coverage wird für den Lauf ermittelt.
`CompilationGate` verwendet Analyse, Diagnostik und Closure für die
einzige Entscheidung über die gültige Schemasicht.

## Lauf und Hostgrenzen

1. Der Host erfasst Quellen und Konfiguration und beschafft fehlende
   Abhängigkeiten nach expliziter Policy.
2. Der Workspace hält eine unveränderliche Eingabesicht samt Revisionen,
   Resolverprovenienz und Overlay-Fingerprint fest.
3. Compilerphasen parsen, sammeln Deklarationen, binden Namen und prüfen
   Typen und fachliche Regeln. Die Engine publiziert Analyse und
   typisierten Ausgang. Das Gate entscheidet über die Schemasicht.
4. Der Host verwirft veraltete Ergebnisse vor Übernahme oder Veröffentlichung.
   Darstellung und Layout bleiben vom Compiler getrennt.

Compiler-CLI und Compiler-GUI teilen die lokale Standardsuche im
Repository-Modul. Nur diese Hosts erhalten über einen qualifizierten
JPMS-Export Zugriff auf `guru.interlis.repository.internal`. Die Suche
unterscheidet lexikalische Dateikandidaten und ausgewählte Quellen.
Der Repositorylauf prüft die
Closure mit dem gemeinsamen Resolver und führt die Syntax neu geladener
Quellen im selben Lauf weiter. Die endgültige Compile- oder Analysesicht
verwendet diese Syntax nach Prüfung von Revision, Inhalt und Parseprofil.

Die Compiler-GUI verwendet alle expliziten Dateien als `BySource`-Wurzeln.
Dateivorschau, Syntaxdienst, Auflösung und Kompilierung arbeiten im
Hintergrund. Der Swing-Ereignisthread übernimmt nur Ergebnisse der aktuellen
Auswahl bzw. Sitzung. Meldungen verweisen auf unveränderliche Quellen des
Laufs. Die Quellansicht bildet Syntaxbereiche und Diagnosen auf denselben
UTF-16-Ausschnitt ab. Eine fehlende oder unpassende Syntax lässt den Text
ungefärbt. Die Gültigkeit entscheidet das Compiler-Gate.

Im LSP-Host verwaltet `LspDocumentRegistry` die akzeptierten Dokumentstände
und `LspFileIdentityRegistry` die vom Dateisystem bestätigten Identitäten.
`LspInputReadiness` ordnet Dokumentoperationen und Anfragen während laufender
Dateiaufnahmen. `AnalysisScheduler` serialisiert Zustandsänderungen auf der
Owner-Queue. Sie bindet Wurzeln und Konfiguration an die Workspace-Revision.
Die Worker erstellen daraus den Capture, parsen und lösen Modelle auf.
Die Owner-Queue übernimmt Repository-Updates und Analyseergebnisse nur für
den erwarteten Stand. Diagnosen werden aus einer akzeptierten Quellsicht
veröffentlicht.

Laufbeobachtung und Abbruch gelten pro Operation. Ein interner Fehler erzeugt
einen eigenen Ergebniszustand. Projektoren weisen ihre Fähigkeiten explizit
aus und melden ununterstützte Elemente, bevor Daten verloren gehen. Die [Transfer- und Validierungspläne](contracts/transfer-and-validation.md)
gehören zu genau einem geprüften Schema und einem expliziten Profil.
