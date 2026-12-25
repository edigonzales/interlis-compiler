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
| `interlis-xtf` | transfer, model | XML-Adapter für XTF 2.3 und 2.4 |
| `interlis-csv` | transfer, model | Modellgebundener CSV-Reader für ein flaches Klassenformat |
| `interlis-compiler-cli` | compiler, model, repository, workspace, projection | CLI, Prozessgrenzen, Präsentation und Ausgabe |
| `interlis-compiler-gui` | model, compiler, workspace, repository | Desktop-Prüfung lokaler Modelle, Meldungstabelle und Quellnavigation |
| `interlis-wasm-bridge` | workspace, compiler, projection, model | Gemeinsames JSON-Protokoll und Sitzungen |

Gradle baut alle JVM-Module. TeaVM und Web Image beziehen ihre
Laufzeitclosure aus direkten Gradle-Projektabhängigkeiten. Der Browserharness prüft den Compiler und zeigt Diagramm-DTOs.
Der produktive Renderer liegt im Repository der VS-Code-Extension.

Der [INTERLIS Object Explorer](https://github.com/edigonzales/interlis-explorer)
bezieht das Compiler-SDK über Maven. Seine IQL-Auswertung verwendet den
qualifizierten JPMS-Export an `guru.interlis.explorer`. Der Explorer und die
Validator-CLI verwenden die gemeinsame Auflösung von Modellquellen in
`interlis-repository`.

Artefaktkoordinate, Dateiname und Modulname sind getrennte Identitäten.
Die JVM-Deskriptoren bestimmen die tatsächlichen Packageexports.
`guru.interlis.model.internal` ist qualifiziert für Compiler und Validator exportiert. `guru.interlis.model.calculation` stellt Compiler, Validator und Explorer über einen qualifizierten Export die Pfadkardinalitäten von Assoziationen, Einheitenfaktoren und kanonischen Unicode-Gewichte bereit. ANTLR und interne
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

Der [Validator](https://github.com/edigonzales/interlis-validator) bindet seinen Regelplan an denselben Schema-Snapshot.
Die [Host- und Funktionsmodule](https://github.com/edigonzales/interlis-validator/blob/main/docs/architecture.md) sowie die CLI liegen dort.
Die TeaVM-Prüfung nutzt ausschliesslich für die lokale Validierungsprobe den
veröffentlichten Prüfkern mit den hiesigen Modell- und Transfermodulen.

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

Im externen [Language Server](https://github.com/edigonzales/interlis-language-server) verwaltet `LspDocumentRegistry` die akzeptierten Dokumentstände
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
