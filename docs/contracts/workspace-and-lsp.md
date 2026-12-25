# Workspace

Workspace und Adapter besitzen Versionen und Nebenläufigkeit explizit. Signaturen folgen der Javadoc. Der [Serververtrag](https://github.com/edigonzales/interlis-language-server/blob/main/docs/contracts/lsp.md) beschreibt den externen LSP-Adapter.

<a id="zustandsmodell-und-eigentümerschaft"></a>
## Zustandsmodell und Eigentümerschaft

<a id="klassen-und-verantwortlichkeiten"></a>
### Klassen und Verantwortlichkeiten

| Klasse/Interface | Paket | Verantwortung |
|---|---|---|
| `Workspace` | `guru.interlis.workspace` | Öffentliche synchrone API für Quellen, Analysen und Kompilierung. |
| `Workspaces` | `guru.interlis.workspace` | Öffentliche Fabrik für einen unmittelbar nutzbaren leeren Workspace. |
| `DefaultWorkspace` (package-private) | `guru.interlis.workspace` | Zustandsautomat, Cachebesitz und Orchestrierung; keine Host-I/O. |
| `WorkspaceState` | `guru.interlis.workspace` | Unveränderliche Übersicht über Revision, Quellrevisionen und Konfigurationsfingerprint. |
| `SourceUpdate` | `guru.interlis.workspace` | Eine bedingte Änderung genau einer Quelle. |
| `SourceExpectation` | `guru.interlis.workspace` | `Absent` oder `At(SourceRevision)` als optimistische Vorbedingung. |
| `SourceChange` | `guru.interlis.workspace` | `Replace(String)` oder `ApplyEdits(List<TextEdit>)`. |
| `TextEdit` | `guru.interlis.source` | Ersetzung eines halb offenen UTF-16-Bereichs im dokumentierten Ausgangstext. |
| `UpdateReceipt` | `guru.interlis.workspace` | Tatsächlich angenommene Revisionen, Änderungsstatus und Invalidierungszusammenfassung. |
| `AnalysisRequest` | `guru.interlis.workspace` | Wurzelauswahl, Analyseumfang und erwarteter Workspace-Stand. |
| `WorkspaceCompileRequest` | `guru.interlis.workspace` | Wurzelauswahl und erwarteter Stand für das Produktions-Gate. |
| `WorkspaceCapture` | `guru.interlis.workspace` | Eingefrorener Eingabesatz für einen einzelnen Lauf. |
| `WorkspaceCompilation` | `guru.interlis.workspace` | Ergebnis und strikter Capture desselben Compilerlaufs. |
| `AnalysisAcceptance` | `guru.interlis.workspace` | `ACCEPTED` oder `STALE_NO_COMMIT` für die bedingte Übernahme eines abgeschlossenen Analyselaufs. |
| `LanguageQueries` | `guru.interlis.compiler.query` | Reine IDE-Abfragen auf einem expliziten `AnalysisSnapshot`. |

Der Workspace gehört genau einem orchestrierenden Aufrufer. Seine mutierenden Methoden und Methoden, die interne Caches ändern, sind nicht reentrant und nicht gleichzeitig auf derselben Instanz aufrufbar. Der JVM-Host serialisiert solche Aufrufe. Mehrere Instanzen dürfen unabhängig parallel laufen. Unveränderliche Snapshots dürfen gleichzeitig gelesen werden.

Diese Einschränkung ist Teil der öffentlichen Javadoc. Sie darf nicht durch einen versteckten prozessweiten Lock umgesetzt werden. Ein interner `busy`-Guard darf fehlerhafte Reentranz früh als API-Vertragsverletzung erkennen; er ersetzt keine dokumentierte Threadsicherheit.

<a id="revisionen"></a>
### Revisionen

`SourceRevision` ist eine streng zunehmende, positive Revision je `SourceId`. Der Workspace vergibt sie. `WorkspaceRevision` beginnt bei 0 und steigt bei jeder tatsächlich wirksamen Quell- oder Konfigurationsänderung. Die Zähler sind sitzungslokal; ihre Werte begründen keine Gleichheit zwischen Sitzungen.

Bis zum Schliessen behalten entfernte Quellen intern einen kleinen Revisions-Tombstone. Wird dieselbe URI erneut angelegt, darf ihre Revision nicht wieder bei 1 beginnen. Das verhindert die irrtümliche Akzeptanz alter Quellverweise. Ein Überlauf wird vor einer Mutation als `REVISION_EXHAUSTED` zurückgewiesen; ein Wrap-around ist verboten.

Identischer Text mit identischer fachlicher Konfiguration ist ein No-op: keine neue SourceRevision und keine neue WorkspaceRevision. Die eingehende LSP-Dokumentversion kann trotzdem steigen. Diese Zuordnung hält der LSP-Adapter separat.

Ein `SourceId` ist ein opaker kanonisierter URI-String. Der Workspace führt keine `realpath`-, Netz-, Gross-/Kleinschreibungs- oder Unicode-Normalisierung durch. Die hostseitigen URI-Regeln und die Herkunft der kanonisierten Werte stehen in [Repositoryvertrag](repositories.md).

<a id="öffentliche-api"></a>
### Öffentliche API

Die folgenden Signaturen bilden den verbindlichen API-Umfang. Imports und Implementierungen sind ausgelassen; die benannten Parametertypen werden in diesem Kapitel oder den verlinkten Grundlagen definiert.

`WorkspaceConfiguration` besitzt folgenden verbindlichen öffentlichen Konstruktor und Default-Einstieg. `ResolutionPolicy` und `ResolverCatalog` stammen aus `guru.interlis.workspace.resolution` gemäss [Repositoryvertrag](repositories.md).

Die Implementierung ergänzt Nullprüfungen und defensive Übernahme unveränderlicher Policy-/Katalogwerte. Die nichtnegativen Felder `maxSyntaxEntries` und `maxRetainedSourceUtf16Units` von `CacheLimits` begrenzen die Anzahl und aufsummierte Textlänge der behaltenen Syntaxsnapshots. Bei `maxSyntaxEntries=0` entfällt die Aufbewahrung nach der Analyse. Die letzte Analyse bleibt als Wiederverwendungshinweis verfügbar, solange ihre Syntaxsnapshots in die Grenzen passen. Auch bei Verdrängung bleibt die fachliche Analyse verwendbar.

Die genannten Cachedefaults sind ausdrücklich anfängliche Betriebseinstellungen und keine gemessene Leistungs- oder Heapgarantie. Objektgraphen, laufende Berechnungen und vom Aufrufer gehaltene Snapshots sind zusätzliche Speicherverbraucher; AnalysisBudget und Browser-SessionLimits regeln ihre eigenen Grenzen. Eviction oder Abschalten eines Caches darf das fachliche Ergebnis nicht verändern.

Fachliche Konfiguration und reine Cachegrenzen erhalten getrennte Fingerprints. Ein Wechsel der Cachegrenze allein invalidiert keine semantische Aussage, kann aber Eviction auslösen. Ein Wechsel fachlicher Optionen oder des verfügbaren Resolverkatalogs erhöht die WorkspaceRevision. `defaults()` hat einen leeren Katalog, Standardauswahlregeln und keinerlei implizite Repository-I/O.

Die öffentliche SDK-Fabrik lautet `Workspaces.create(CompilerEngine engine, WorkspaceConfiguration configuration) -> Workspace`. Sie prüft alle Argumente, erzeugt einen leeren Workspace mit Revision 0 und verwendet den reinen Standard-`ModelResolutionService` aus [Repositoryvertrag](repositories.md) auf eingefrorenen Inventaren. Sie führt keine Dateisuche und keinen Netzwerkzugriff aus. Die Engine erhält der Aufrufer beispielsweise aus `CompilerEngines.create()` gemäss [Compilervertrag](compiler-and-model.md). Resolver-/Cacheinjektion für Implementierungstests kann intern bleiben; ein zweites öffentliches Factorysystem ist ohne konkreten Verbraucher nicht anzulegen.

`WorkspaceCapture` enthält `workspaceRevision`, `CompilationRequest`, `AnalysisReuse` und `PreparedClosure resolution`. Es besitzt kopierte beziehungsweise unveränderlich geteilte Werte und keine Rückreferenz auf den lebenden Workspace. Es wird durch `Workspace.capture` oder den strikten Compilerlauf erzeugt und trägt intern eine sitzungslokale Herkunftskennung, damit `acceptAnalysis` einen Capture aus einem anderen Workspace zurückweisen kann. Diese Kennung ist kein öffentlich konstruierbares Compilerzertifikat. `PreparedClosure` liegt unter `guru.interlis.workspace.resolution`, ist der gemeinsame Untertyp von `ResolutionOutcome` für `ResolvedClosure` und `IncompleteClosure` und bietet `sourceSet()`, `pendingFetches()`, `trace()`, `dependencies()` sowie `negativeDependencies()`. Der Compiler nimmt keine Workspace-Typen entgegen. Der Host kann die enthaltenen Compilerwerte an die in [Compilervertrag](compiler-and-model.md) spezifizierten Engine-Overloads übergeben und für Beschaffung ausschliesslich `capture.resolution().pendingFetches()` verwenden.

`capture.request().sources()` und `capture.resolution().sourceSet()` müssen denselben eingefrorenen Quellen-/Bindungsstand darstellen. Ein erfolgreich vollständig beschaffter Stand hat leere `pendingFetches()`. Eine IncompleteClosure bleibt als solche erkennbar, auch wenn ein fehlendes Modell mangels Locator derzeit gar keinen ausführbaren Downloadvorschlag besitzt. Die Bridge übernimmt diesen Bericht, statt Modellköpfe nochmals mit eigener Logik zu lesen.

`AnalysisReuse` stammt aus `interlis-compiler` und enthält einen optionalen früheren Analysesnapshot sowie frühere Syntaxsnapshots. Die Engine überprüft deren Eignung selbst. Der Workspace darf Wiederverwendung anbieten, aber keinen Cache-Treffer als semantisch richtig deklarieren.

<a id="exakte-trägerverträge"></a>
### Exakte Trägerverträge

| Typ | Felder/Varianten |
|---|---|
| `SourceUpdate` | `SourceId source`, `SourceExpectation expectation`, `SourceChange change`. |
| `SourceExpectation` | Sealed Varianten `Absent()` und `At(SourceRevision revision)`. |
| `SourceChange` | Sealed Varianten `Replace(String text)` und `ApplyEdits(List<TextEdit> edits)`. |
| `TextEdit` | `SourceRange range`, `String replacement`; liegt in der Foundation unter `guru.interlis.source`. |
| `UpdateReceipt` | `SourceId source`, `Optional<SourceRevision> previousSourceRevision`, `Optional<SourceRevision> sourceRevision`, `WorkspaceRevision previousWorkspaceRevision`, `WorkspaceRevision workspaceRevision`, `boolean changed`, `List<InvalidationReason> reasons`. |
| `BatchUpdateReceipt` | Alte/neue WorkspaceRevision, `List<UpdateReceipt> updates` in Eingabereihenfolge, `List<InvalidationReason> reasons`. |
| `WorkspaceState` | WorkspaceRevision, unveränderliche Map SourceId→SourceRevision, fachlicher Konfigurationsfingerprint, Offen/Geschlossen-Zustand. |
| `AnalysisRequest` | `WorkspaceRevision expectedWorkspaceRevision`, nichtleere `List<ModelSelector> roots`. Die Engine analysiert die erreichbare Wurzelhülle; ein noch nicht unterstützter Analyseumfang wird nicht als wirkungsloses Flag eingeführt. |
| `WorkspaceCompileRequest` | `WorkspaceRevision expectedWorkspaceRevision`, nichtleere `List<ModelSelector> roots`; striktes Gate statt EDITOR-Akzeptanz. |
| `WorkspaceCapture` | `WorkspaceRevision workspaceRevision`, `CompilationRequest request`, `AnalysisReuse reuse`, `PreparedClosure resolution`. |
| `AnalysisAcceptance` | Enum `ACCEPTED`, `STALE_NO_COMMIT`; kein neues Analyse- oder Kompilierungsoutcome. |
| `ConfigurationReceipt` | Alte/neue WorkspaceRevision, alter/neuer fachlicher Konfigurationsfingerprint, `boolean changed`, Invalidierungsgründe. |
| `WorkspaceMetrics` | Unveränderliche Zähler für Parses, Reuse, semantische Neuanalysen, Cacheeinträge/-Evictions und Abbrüche. Laufzeiten und verworfene Veröffentlichungen erfasst der zuständige Host. |

`parses` zählt tatsächliche Parseraufrufe des Workspace, `syntaxReuses` tatsächlich
übernommene passende Syntaxsnapshots. `semanticAnalyses` zählt vom Workspace
gestartete Engineaufrufe einschliesslich fehlgeschlagener/abgebrochener Aufrufe.
Extern ausgeführte Capture-Analysen misst der Host; ihre Annahme zählt unter
`acceptedAnalyses` beziehungsweise `staleAnalyses`. Eine Annahme darf nicht als
zusätzliche Neuanalyse gezählt werden. Cachezähler bezeichnen tatsächlich
gehaltene Einträge, keine Anzahl vorhandener Quelldateien.

Collections sind defensiv kopiert, null ist in Pflichtfeldern oder Optional-Containern unzulässig. `UpdateReceipt.sourceRevision` ist bei Entfernung leer; der interne Tombstone wird dadurch nicht offengelegt. Bei Batchreceipts beziehen sich alle Workspace-Revisionsfelder auf denselben atomaren Übergang. API-Träger dürfen keine offenen Ressourcen und keine mutierbaren Builder enthalten.

<a id="methodenverträge-für-änderungen"></a>
### Methodenverträge für Änderungen

| Methode | Vorbedingungen | Nachbedingungen | Fehler und Abbruch |
|---|---|---|---|
| `update(Absent, Replace)` | Quelle aktuell abwesend; gültige URI-/Textgrenzen. | Neue Quelle mit frischer Revision; WorkspaceRevision steigt einmal. | `SOURCE_ALREADY_PRESENT`; keine Teilmutation. |
| `update(At(r), Replace)` | Quelle vorhanden und Revision genau r. | Exakter Text übernommen oder No-op; abhängige Caches markiert. | `SOURCE_MISSING`, `VERSION_CONFLICT`, `SOURCE_LIMIT_EXCEEDED`. |
| `update(At(r), ApplyEdits)` | Alle Edits beziehen sich auf r; Bereiche innerhalb der Quelle, nicht überlappend. | Alle Edits atomar angewandt; höchstens eine neue Quellrevision. | Ungültiger einzelner Edit verwirft den gesamten Änderungsaufruf. |
| `remove(id,r)` | Quelle vorhanden mit Revision r. | Quelle aus aktivem Zustand entfernt; Tombstone fortgeführt; Dependents invalidiert. | Fehlende Quelle und falsche Revision werden unterschieden. |
| `configure(config,r)` | WorkspaceRevision genau r; Konfiguration konsistent. | Vollständig neue Konfiguration oder unveränderter Zustand bei No-op. | Konflikt oder ungültige Konfiguration ohne Teilübernahme. |
| `source(id)` | Workspace offen. | Optionaler unveränderlicher Text des aktuellen Stands; kein Laden. | Kein Fehler für unbekannte URI. |
| `close()` | Keine besondere Vorbedingung; laufender synchroner Aufruf vorher beendet. | Idempotent. Quelltexte, Tombstones und Caches des Workspace werden freigegeben. `state()`, `currentRevision()` und `metrics()` bleiben verfügbar. | Bestehende externe Snapshots bleiben gültig. Andere Workspace-Operationen melden `WORKSPACE_CLOSED`. |

`SourceUpdate` enthält keine vom Aufrufer frei gewählte neue SourceRevision. Konflikte werden als `UpdateRejectedException` mit stabilem `UpdateRejectionCode`, erwarteter und beobachteter Revision gemeldet. Sie sind API-/Synchronisationsprobleme, keine INTERLIS-Compilerdiagnosen. Ausnahmeobjekte enthalten keinen vollständigen Quelltext.

`applyBatch(updates, expectedRevision)` übernimmt mehrere Quellen atomar. Es prüft zuerst die WorkspaceRevision und sämtliche SourceExpectations gegen denselben Ausgangszustand. Jede SourceId darf höchstens einmal vorkommen. Erst nach erfolgreicher Prüfung werden alle wirksamen Änderungen übernommen; die WorkspaceRevision steigt insgesamt einmal, jede tatsächlich geänderte Quelle erhält ihre eigene nächste Revision. Ein einziger Konflikt verwirft den gesamten Batch. Eine leere Liste oder ausschliessliche No-ops ändert keine Revision. `BatchUpdateReceipt` enthält alte/neue WorkspaceRevision, geordnete einzelne UpdateReceipts und die zusammengeführte Invalidierung. Dieser Pfad wird unter anderem für gemeinsam nachgeladene Importquellen verwendet; er ist kein unversionierter Seiteneingang in den Workspace.

`TextEdit` besteht aus `SourceRange range` und `String replacement`. In einem Core-`ApplyEdits` beziehen sich sämtliche Bereiche auf denselben Ausgangstext. Überlappende Ersetzungen und mehrere Einfügungen am gleichen Offset werden als mehrdeutig abgelehnt. Nicht überlappende Edits können intern absteigend nach Offset angewandt werden. Leere Editlisten sind No-ops.

Die in einer LSP-`didChange`-Nachricht enthaltenen Änderungen beziehen sich dagegen auf aufeinanderfolgende Zwischenstände. Der Adapter muss sie in ihrer empfangenen Reihenfolge materialisieren und anschliessend einen einzigen Core-`Replace` erzeugen; er darf sie nicht unverändert als Core-`ApplyEdits` weiterreichen. Diese LSP-Semantik ist in der [offiziellen didChange-Spezifikation](https://github.com/microsoft/language-server-protocol/blob/gh-pages/_specifications/lsp/3.17/textDocument/didChange.md) beschrieben.

<a id="methodenverträge-für-analyse-und-veröffentlichung"></a>
### Methodenverträge für Analyse und Veröffentlichung

`capture(request, token)` prüft die erwartete WorkspaceRevision, bereitet über den reinen Resolver die Wurzeln auf und friert sämtliche benötigten Quellen, Importbindungen, Optionen und den PreparedClosure-Bericht ein. Der Token wird an Headeranalyse und Closureaufbereitung weitergereicht; Budget- und Abbruchprüfungen beginnen vor dieser Arbeit. Fehlende Modelle werden als explizite fehlende Bindungen erfasst, nicht stillschweigend aus dem Request entfernt. I/O innerhalb der Methode ist verboten. Die Beschaffung benötigter Quellen erfolgt durch den Host gemäss [Repositoryvertrag](repositories.md) vor beziehungsweise zwischen Analyseläufen.

Der Capture-Overload mit `ParseMode` nimmt lauflokale Syntaxhinweise
entgegen. Der Standardworkspace prüft Parserherkunft, Quell-ID, Revision,
Text und Profil und rechnet den ursprünglichen Syntaxaufwand auf dieselben
Budgets an. Die Hinweise sind unveränderliche Eingaben des Captures.
`acceptAnalysis` bleibt für die Übernahme in den Workspace zuständig.
Andere Workspace-Implementierungen können ihre bisherige Capture-Methode
verwenden.

`compileCaptured(request, context, token)` verwendet denselben strikten
Compilerlauf und dieselbe Workspace-Akzeptanz wie `compile(request, context, token)`.
Der unveränderliche `WorkspaceCompilation` enthält das fachliche Ergebnis und
den dafür tatsächlich verwendeten Capture mit originalen Quellen und
Auflösungsbindungen. Ein Abbruch vor Abschluss der Vorbereitung liefert
`Cancelled` mit leerem Capture. Alternative Workspace-Implementierungen
können den kompatiblen Default verwenden. Er liefert das Ergebnis ohne
Capture. Alle Argumente und Ergebniswerte sind nullfrei.
Das Ergebnis bleibt die Autorität für die Gateentscheidung.

`capture(request)` delegiert mit einem Token, der nie einen externen Abbruch anfordert. Die konfigurierten Ressourcenbudgets bleiben trotzdem wirksam. `ResolutionCancelled` wird in `OperationCancelledException` mit gleichem Grund übersetzt; eine interne `ResolutionFailed`-Fehlfunktion in den internen Fehlerpfad mit FailureId. Keine der beiden Varianten erzeugt eine scheinbar normale WorkspaceCapture. Regulär fehlende, mehrdeutige oder technisch blockierte Eingaben bleiben dagegen PreparedClosure-/SourceSet-Daten.

Die Modellauflösung arbeitet dabei auf einem unveränderlichen `SourceInventory` mit bereits vom Workspace vergebenen Revisionen. `ModelResolutionService.prepare(...)` erzeugt daraus eine aufgelöste oder explizit unvollständige Closure samt möglichen `PendingSourceRequest`-Einträgen. Ein Repository-Host lädt fehlende `LoadedSource` ohne eigene Quellrevision und installiert deren Text durch `update` beziehungsweise `applyBatch`. Anschliessend werden Inventory und Closure neu gebildet. Ein alter Auflösungsstand darf nach einer Workspace-Änderung nicht mit neuen Quelltexten vermischt werden.

`analyze(request, token)` erzeugt über den tokenfähigen Capturepfad eine solche Eingabe und analysiert sie mit `ParseMode.EDITOR`. Es liefert einen konsistenten, unveränderlichen `AnalysisSnapshot` oder wirft `OperationCancelledException`. Ein Source- oder Semantikfehler ist Teil der Diagnostik und keine Exception. Der direkte Aufruf übernimmt den regulär abgeschlossenen Analyselauf intern über denselben `acceptAnalysis`-Vertrag, der dem abgetrennten Hostablauf zur Verfügung steht.

Unerwartete Enginefehler folgen `CompilerInternalException` mit FailureId aus [Compilervertrag](compiler-and-model.md); der Workspace darf sie nicht als leeren Analysesnapshot verbergen. Die LSP-/Wasm-Adapter übersetzen diesen Pfad in ihre gesonderten internen Fehlerantworten.

`CancellationToken`, `OperationCancelledException` und `CancellationReason` stammen aus `guru.interlis.execution`. Die Gründe sind `USER_REQUESTED`, `SUPERSEDED`, `DEADLINE_EXCEEDED`, `RESOURCE_LIMIT` und `HOST_SHUTDOWN`. Ein ausgeschöpftes semantisches AnalysisBudget führt bei `analyze` zu `OperationCancelledException(RESOURCE_LIMIT)` und bei `compile` zu `Cancelled(RESOURCE_LIMIT)` mit höchstens einer ausdrücklich unvollständigen Teilsicht. Quellupdate-Vorbedingungen und unzulässige Argumente bleiben davon getrennte API-Fehler.

`compile(request, token)` arbeitet über die strikte Prüfung aus [Compilervertrag](compiler-and-model.md). Sein Ergebnis ist `Succeeded`, `Rejected`, `Cancelled` oder `Failed`. Ein früher erfolgreiches Schema wird bei aktuellem Fehler nicht als Erfolg zurückgegeben. Eine nur rekonstruierte Fehlerinsel darf niemals das Produktions-Gate erfüllen.

`Rejected` enthält neben der Analyse die unveränderte `RejectionSummary` des CompilationGate. Workspace, LSP und Browser leiten die Ablehnungsgründe nicht aus einer ungefilterten globalen Diagnosemenge neu ab; die Summary ist auf die angeforderte Wurzelhülle bezogen.

Die vollen Workspace-Overloads `analyze(request, context, token)` und `compile(request, context, token)` reichen den frischen `RunContext` aus `guru.interlis.execution` an `engine.analyze(capture.request(), capture.reuse(), context, token)` beziehungsweise den gleich aufgebauten Compile-Overload weiter. Die Engine besitzt allein Start und Abschluss dieses Laufs. Der Workspace darf dieselbe RunId nicht zusätzlich starten oder beenden. Die Overloads ohne expliziten Kontext benutzen die Engine-Convenience-Overloads, die ihren Kontext gemäss [Compilervertrag](compiler-and-model.md) und [Diagnosevertrag](diagnostics.md) erzeugen. Ein Host, der Auflösung, Engine und anschliessenden Export als eigenen übergeordneten Lauf erfassen will, übergibt der Engine einen frischen Kindkontext aus `RunContextFactory.createChild(parent)`; bereits gestartete Hostlaufkontexte dürfen nicht als Enginelauf wiederverwendet werden. Laufmetadaten sind keine semantischen Cacheeingaben.

<a id="bedingte-übernahme-einer-abgetrennten-analyse"></a>
### Bedingte Übernahme einer abgetrennten Analyse

`acceptAnalysis(capture, analysis)` ist eine kurze, serialisierte Workspace-Mutation auf derselben Ownerqueue wie `update` und `configure`. Capture und Enginearbeit können vorher ausserhalb dieser Queue laufen. Die Methode startet keine neue Auflösung, keine Parse-/Semantikrunde und keine I/O. Sie prüft vorhandene unveränderliche Fingerprints und Herkunftsdaten und übernimmt geeignete Wiederverwendungsdaten atomar.

Der verbindliche Ablauf lautet:

1. Workspace muss offen sein. Capture und Analyse müssen nicht null sein; der Capture muss von dieser Workspaceinstanz stammen. Fremde Captures werden auch bei zufällig gleicher Revision zurückgewiesen.
2. Die Analyse muss den im Capture enthaltenen Compilerrequest wiedergeben: dieselben Wurzelselektoren, Sprach-/Semantikoptionen, Overlays, eingefrorenen Quellrevisionen und Inhalte, Importbindungen sowie Grammatik-/Builtin-Fingerprints. Die Snapshotprovenienz und `CompilationFingerprint` werden gegen den nach [Compilervertrag](compiler-and-model.md) aus dem tatsächlichen `capture.request()` gebildeten Compilerfingerprint geprüft.
3. Der Lauf muss regulär abgeschlossen sein und die Snapshotinvarianten aus [Modellvertrag](compiler-and-model.md) und [Compilervertrag](compiler-and-model.md) erfüllen. Quellfehler, nicht auflösbare Namen und ausdrücklich nicht implementierte Sprachmerkmale verhindern für sich genommen keinen Reuse. Ein durch Abbruch oder internen Fehler abgetrenntes Teilergebnis ist kein regulär abgeschlossener Analyselauf.
4. Stimmen aktueller Workspace-Stand, sämtliche erfassten Quellrevisionen/Inhaltsfingerprints und die fachlichen Konfigurations-/Resolverfingerprints nicht mehr mit dem Capture überein, lautet das Ergebnis `STALE_NO_COMMIT`. Für die Übernahme genügt bereits eine andere WorkspaceRevision für diesen Ausgang. Dabei werden weder Syntaxcache noch letzter Analysezeiger verändert.
5. Bei aktuellem Stand werden die geeigneten Syntax-/Analyse-Reuse-Kandidaten gemeinsam installiert. Cachelimits dürfen Einträge dabei auslassen oder verdrängen. Das Ergebnis lautet `ACCEPTED`; SourceRevision und WorkspaceRevision bleiben unverändert.

Ein zum Capture inkonsistenter Snapshot, ein fremder Capture und ein nicht regulär abgeschlossenes Teilergebnis sind API-Vertragsverletzungen und führen zu `IllegalArgumentException` mit konkreter Fehlerbeschreibung. Sie dürfen nicht als normale Veraltung kaschiert werden. Der geschlossene Workspace verwendet den bestehenden `WORKSPACE_CLOSED`-Pfad. Diese Prüfungen und die Entscheidung finden vor jeder Cachemutation statt. Der Commit besitzt keinen eigenen Cancel-Parameter: Nach der Annahme eines abgeschlossenen Ergebnisses darf kein halber Cache-/Abhängigkeitsstand sichtbar werden.

Eine wiederholte Übernahme desselben Captures und desselben Snapshots ist bei weiterhin aktuellem Eingabestand idempotent: `ACCEPTED`, aber keine doppelten Einträge oder erneut gezählten semantischen Berechnungen. Metriken dürfen einen getrennten Annahmeversuch zählen, wenn dessen Bedeutung dokumentiert ist.

Der synchrone Komfortpfad `Workspace.analyze` verwendet intern diesen Commit. `Workspace.compile` verwendet ihn für die abgeschlossene Analyse in `Succeeded` und `Rejected`, während `Cancelled` und `Failed` keinen Analysecommit auslösen. Der Compiler darf den Erfolg eines alten eingefrorenen Requests weiterhin korrekt beschreiben; der Workspace entscheidet getrennt über aktuelle Wiederverwendung und Veröffentlichung.

Vor der Veröffentlichung übernimmt der Host die Analyse im Workspace. Nur nach `ACCEPTED` prüft er zusätzlich Dokumentgeneration, LSP-Version beziehungsweise Worker-Epoche und sendet die darauf bezogene Darstellung. Zwischen Annahme und Einreihen der Veröffentlichung darf kein ungeprüftes Workspace-Update auftreten: Beide Schritte laufen in derselben Ownerqueue-Aktion, oder der Publisher prüft unmittelbar vor dem Versand nochmals den erfassten Stand. `STALE_NO_COMMIT` veröffentlicht keine aktuellen Diagnosen und erzeugt keinen aktuellen Diagramm-/Renamezustand.

Später darf eine unabhängig geänderte Quelle bei der Annahme oder Veröffentlichung ignoriert werden, falls der vollständige Abhängigkeitsfingerprint nachweislich unverändert ist. Diese Optimierung benötigt eigene Tests und muss auch negative Lookups und den Resolverkatalog berücksichtigen.

Ein veraltetes Ergebnis darf zur Diagnose interner Laufzeiten aufbewahrt werden. Eine Oberfläche darf es ausdrücklich als alten Modellstand anzeigen. Es darf weder aktuelle Fehler ersetzen noch als Grundlage für Rename oder andere Textänderungen dienen.

<a id="abhängigkeiten-und-caches"></a>
## Abhängigkeiten und Caches

<a id="cachearten"></a>
### Cachearten

| Cache | Schlüssel | Wert | Unzulässige Abkürzung |
|---|---|---|---|
| Syntax | Exakter Inhaltshash, Sprachprofil, Grammatikbuild, ParseMode, parserwirksame Optionen. | Syntaxstruktur ohne unbeprüfte fremde Positionsbindung. | Dateipfad oder Änderungszeit allein. |
| Dateigebundener Syntaxsnapshot | Syntaxschlüssel plus SourceId und SourceRevision. | Vollständiger `SyntaxSnapshot` mit korrekten Bereichen. | Alten SourceRange in neuen Snapshot kopieren. |
| Analyse | Wurzelauswahl, alle Eingabefingerprints, Importe, Builtins, Overlays, semantische Optionen. | Vollständiger `AnalysisSnapshot`. | Nur Namen exportierter Klassen vergleichen. |
| IDE-Abfrage | SnapshotId, Querytyp, Position/Referenz, Optionen. | Unveränderliches Queryresultat. | Queryresultat allein per FQN sitzungsweit speichern. |

Der Cache darf gröbere Schlüssel verwenden, sofern sie konservativ korrekt sind. Beispielsweise darf jede semantische Änderung einer importierten Quelle ihre gesamten Dependents invalidieren. Das ist einer unvollständigen vermeintlich präzisen Analyse vorzuziehen.

Ein Inhaltshash kann unabhängig von der URI gleich sein. Trotzdem ist ein Syntaxsnapshot mit Bereichen einer anderen SourceId nicht wiederverwendbar. Entweder werden quellungebundene Strukturen separat geteilt und korrekt neu gebunden, oder der Cache verwendet die gröbere dateigebundene Variante.

<a id="abhängigkeitsdatentypen"></a>
### Abhängigkeitsdatentypen

Ein Capture löst die angeforderten Wurzeln und ihre Importe aus dem
aktuellen Quelleninventar auf. `PreparedClosure` führt die aufgelösten
Abhängigkeiten und bei unvollständiger Closure die negativen Lookups mit.
Der Repository-Host verwendet diese Daten für die Beschaffung. Beim
nächsten Capture bewertet der Workspace die Auflösung erneut, auch wenn
der importierende Text unverändert ist. Die wiederverwendbaren, exakt
versionsgebundenen Syntaxsichten beschränken den Aufwand.

<a id="negative-abhängigkeiten"></a>
### Negative Abhängigkeiten

Beispiel: `Survey` importiert `Base`, aber `Base` fehlt. Die Analyse erzeugt `ILI-RES-0001` und vermerkt einen negativen Modelllookup. Wenn eine neue Quelle `Base` enthält, müssen die betroffenen Importe erneut aufgelöst werden. Ein alleiniger Graph aus erfolgreichen Importkanten kann diesen Fall nicht erkennen.

Dasselbe gilt innerhalb eines Scopes: Ein Ausdruck bindet den Namen `height` zunächst nicht. Wird `height` später hinzugefügt, müssen die bisher fehlgeschlagenen Lookups erneut ausgewertet werden. Wird ein zweiter passender Kandidat hinzugefügt, muss auch ein bisher erfolgreicher Lookup mehrdeutig werden können.

Ein Resolverfehler durch temporär fehlenden Netz-/Dateizugriff ist kein unbegrenzt gültiger Beweis, dass das Modell nicht existiert. Die Repositoryschicht liefert explizite Zustände und Fingerprints; Wiederholungs- oder Ablaufregeln liegen im Host. Der Compiler erhält den zu diesem Lauf gültigen Zustand als Eingabe.

<a id="invalidierungsmatrix"></a>
### Invalidierungsmatrix

| Änderung | Konservative Invalidierung | Spätere zulässige Verfeinerung |
|---|---|---|
| Kommentar/Whitespace | Geänderte Datei neu parsen; abhängige Analyse konservativ erneuern. | Dokumentation/Positionen aktualisieren, unveränderte fachliche Ergebnisse teilen. |
| Attributtyp | Datei und semantische Dependents neu analysieren. | Nur Signatur-/Typ-/Constraint-Dependents erneuern. |
| Constraint | Betroffene Hülle erneuern. | Validierungs- und Übersetzungsabhängigkeiten getrennt erneuern. |
| Import hinzugefügt/entfernt | Closure und Namensauflösung neu berechnen. | Nur betroffene Importscopes erneuern. |
| Neue Datei | Deklarationsindex sowie positive und negative Lookups prüfen. | Indexdifferenz zur Eingrenzung nutzen. |
| Quelle gelöscht | Alle bisherigen Verbraucher plus relevante Lookups invalidieren. | Gleiches semantisches Mindestverhalten. |
| Quelle verschoben | Hostseitig remove/add oder explizite spätere Rename-Transaktion. | Identitätsmigration nur bei belegbarer Zuordnung. |
| Sprachversion geändert | Syntax und gesamte betroffene Semantik erneuern. | Kein versionsübergreifender ungeprüfter Reuse. |
| Resolver-/Overlaywechsel | Betroffene Bindungen und fachliche Projektionen erneuern. | Granularer Konfigurationsfingerprint. |

<a id="identität-referenzen-und-positionsgenauigkeit"></a>
## Identität, Referenzen und Positionsgenauigkeit

Ein `SymbolRef` enthält `SnapshotId` und `SymbolId`. Auch wenn die SymbolId einer unveränderten Klasse erhalten bleibt, ist der Ref eines alten Snapshots kein Ref des neuen Snapshots. Querydienste prüfen beides. Eine explizite `rebind(previousRef, newSnapshot)`-Funktion darf später angeboten werden; sie muss `Unresolved` liefern, wenn die Identitätskontinuität nicht belegbar ist.

Der `DeclarationIndexer` des Compilers gleicht die Deklarationen mit der vorherigen Analyse ab. Die Zuordnung benötigt einen eindeutigen Anker aus Quelle, Art und qualifiziertem Namen sowie eine eindeutige Besitzerkette. Bei mehrdeutigen Deklarationen vergibt er neue IDs.

Öffentliche Positionsbereiche sind halb offen und in UTF-16-Codeeinheiten angegeben. Die Quelltextschicht stellt eine `LineMap` und die Abbildung von ANTLR-Codepoint-Offsets bereit. CRLF zählt als ein Zeilenwechsel; Originaltext und absolute Offsets bleiben unverändert. Endpositionen nach einem abschliessenden Zeilenwechsel müssen auf die vorhandene leere letzte Zeile zeigen können.

Die LSP-Positionskodierung wird bei `initialize` ausgehandelt. Der Server bietet ausschliesslich UTF-16 an, das nach der [LSP-Positionsspezifikation](https://github.com/microsoft/language-server-protocol/blob/gh-pages/_specifications/lsp/3.17/types/position.md) der verpflichtende Standard ist. Andere Kodierungen dürfen erst nach vollständiger getesteter Umrechnung angeboten werden. Eine grössere LSP-Zeichenspalte wird im Adapter entsprechend dem Protokoll auf das Zeilenende begrenzt; der interne Bereichstyp bleibt streng und akzeptiert keine ungültigen Offsets.

Öffentliche Queries mit fremdem SymbolRef verwenden die `SnapshotMismatchException` aus [Modellvertrag](compiler-and-model.md). Ungültige SourceRanges werden vor dem fachlichen Lookup anhand Quelle, Revision und tatsächlicher Textlänge zurückgewiesen. Ein Snapshot mit belegtem fachlichem Fehler liefert dagegen `Invalid` beziehungsweise `Unresolved`; das ist kein API-Fehlgebrauch.

Referenzen auf `Model.Topic.Class` benötigen getrennte Quellbereiche für jedes Namenssegment. Deklarationsname, Endname bei `END`, Referenzverwendungen und synthetische Standardmodellbezüge müssen unterscheidbar sein. Für synthetische Elemente darf kein erfundener editierbarer SourceRange entstehen.

<a id="reine-sprachabfragen"></a>
## Reine Sprachabfragen

`LanguageQueries` ist zustandslos; Eingabe ist immer ein expliziter Snapshot. Sie darf weder Repositoryzugriffe starten noch den Workspace verändern. Für die fachliche Antwort verwendet sie die `SemanticQueries` aus [Modellvertrag](compiler-and-model.md) und den dort definierten `QueryResult<T>` mit `Known`, `Unresolved`, `Invalid` und `NotAnalyzed`.

`cursor` ist ein SourceRange mit gleicher Start- und Endposition. Die Auswahlregel ist deterministisch: Liegt der Cursor innerhalb eines Bezeichners, wird dieser gewählt; an seinem rechten Ende wird er gewählt, sofern dort kein unmittelbar beginnender anderer Bezeichner liegt. Whitespace ohne angrenzenden identifizierbaren Namen ergibt `Unresolved`, keinen willkürlich nächstgelegenen Namen.

| Ergebnis | Erforderliche Daten | Vertrag |
|---|---|---|
| `DefinitionTarget` | SymbolRef, Deklarationsbereich, Namensbereich, Herkunft. | Keine Zielposition aus einem anderen Revisionstand. |
| `HoverInfo` | Typisierte Signatur, Dokumentation, Auflösungszustand, Quellbereich. | Keine HTML-Ausführung; Host rendert escaped Markdown/Plaintext. |
| `CompletionResult` | Kandidaten, Ersetzungsbereich, `isIncomplete`, betrachteter Snapshot. | Sichtbarkeit und Sprachversion berücksichtigen; unvollständiges Ergebnis ausdrücklich markieren. |
| `ReferenceResult` | Geordnete Verwendungen, Suchumfang, Vollständigkeit. | Unvollständig durchsuchten Workspace nicht als vollständige Referenzmenge darstellen. |
| `RenamePreparation` | Erlaubt/abgelehnt, editierbarer Namensbereich, Grund. | Keine Freigabe für mehrdeutige, synthetische oder schreibgeschützte Symbole. |
| `RenamePlan` | Erwartete Quellrevisionen, nicht überlappende Edits je Quelle, betroffene SymbolRef, Prüfergebnis. | Plant Änderungen; schreibt keine Dateien und mutiert keinen Workspace. |

<a id="completion"></a>
### Completion

Completion muss Modelle, Topics, Klassen, Attribute und Domänen der implementierten fachlichen Strecke im passenden Scope anbieten können. Syntaxvorschläge und semantische Kandidaten erhalten getrennte Provenienz. Die Sortierung ist stabil: passende Kategorie, lokaler Kontext, Präfixpassung, qualifizierter Name als deterministischer Tie-Breaker. Laufzeitabhängige Map-Reihenfolge ist verboten.

Die Engine darf bei kaputter Syntax einen nächstgelegenen belegten Scope benutzen, muss diese Abschwächung in `isIncomplete` beziehungsweise in der Kandidatenprovenienz ausdrücken. Sie darf keine erfundene semantische Bindung erzeugen. Automatische zusätzliche Imports sind eine spätere Code-Action-Fähigkeit mit eigenem RenamePlan-artigem Änderungsvertrag.

<a id="rename"></a>
### Rename

Completion liefert den gesamten aktuellen Bezeichner als Ersetzungsbereich,
auch wenn der Cursor in dessen Mitte steht. Der Adapter erhält Inserttext,
stabile Rangfolge und Unvollständigkeit im `CompletionList`. Die ergänzten
`CompletionKind`-Werte `FUNCTION`, `UNIT`, `VIEW`, `VIEW_BASE`, `CONTEXT` und
`ENUM_ELEMENT` bleiben semantische Kategorien; Syntaxkandidaten bleiben
`KEYWORD` mit versionsbezogener Detailangabe. Qualifizierte Vervollständigung
verwendet gebundene Referenzsegmente und `membersOf`; eine Syntaxrecovery
benutzt dieselben veröffentlichten Sichtbarkeits-/Typfakten und markiert
unbestimmbare Qualifizierer ausdrücklich als unvollständig.

Für ein workspaceweites Rename müssen der neue Name unter der betreffenden Sprachversion lexikalisch gültig, relevante Scopes vollständig genug analysiert und Namenskollisionen geprüft sein. Änderungen betreffen gebundene Referenzen, Deklarationsnamen und zugehörige Endnamen. Gleich geschriebene Texte in Kommentaren, Zeichenketten oder fremden Scopes werden nicht textuell ersetzt.

Der Plan enthält `DocumentEdit(SourceId, SourceRevision expected, List<TextEdit>)`. Alle Edits einer Quelle beziehen sich auf denselben Snapshot. Vor Rückgabe wird geprüft, dass sich keine Edits überlappen und dass jedes Originalsegment tatsächlich dem gebundenen alten Namen entspricht. Bei zwischenzeitlicher Revisionänderung wird neu geplant oder mit `CONTENT_MODIFIED` abgelehnt.

Sind benötigte Referenzquellen nicht verfügbar oder schreibgeschützt, muss Rename den unvollständigen Umfang erklären und im anfänglichen sicheren Modus ablehnen. Der Agent darf keine scheinbar erfolgreiche Teilumbenennung anbieten. Modelle in verwalteten Repositories werden nicht ohne explizites editierbares Workspace-Mapping geändert.

Die [offizielle LSP-Rename-Spezifikation](https://github.com/microsoft/language-server-protocol/blob/gh-pages/_specifications/lsp/3.17/language/rename.md) beschreibt die Rückgabe als WorkspaceEdit, das der Client anwendet. Der Server schreibt deshalb bei einem Rename-Request nicht zusätzlich selbst dieselben Dateien.

<a id="durchgängige-edit--und-abnahmesequenzen"></a>
## Durchgängige Edit- und Abnahmesequenzen

<a id="unvollständiges-attribut"></a>
### Unvollständiges Attribut

Ausgangsfixture: zwei Klassen `Building` und `Parcel` in derselben Datei, eine importierte Domäne und ein gültiges Attribut. Der Test verwendet ein vollständig gültiges Fixture aus der Workspace-Suite; die folgenden Fragmente beschreiben nur die Änderung.

1. Gültigen Stand analysieren; Definitionen und Diagrammknoten erfassen.
2. Attribut zu `height :` verkürzen, wobei `END Building;` erhalten bleibt.
3. Genau lokalisierte Syntaxdiagnose oder kleiner begründeter Diagnoseverbund; `Parcel` und Modell-/Topicstruktur bleiben verfügbar.
4. `CompiledSchema` für diese Wurzel wird nicht freigegeben.
5. Typ ergänzen, erneut analysieren; alte Diagnose wird entfernt.
6. Neue Analyse mit einer frischen Engine vergleichen; fachliche Daten und Diagnostik stimmen nach ID-Normalisierung überein.

<a id="fehlender-import-erscheint-später"></a>
### Fehlender Import erscheint später

1. `Survey` mit Import auf nicht verfügbares `Base` analysieren.
2. Negativen Lookup und `ILI-RES-0001` nachweisen.
3. Quelle mit `Base` hinzufügen, ohne `Survey` zu ändern.
4. Import und abhängige Typen neu auflösen; unveränderte Survey-Syntax darf wiederverwendet werden.
5. Zweiten gleichrangigen Kandidaten hinzufügen; eine Mehrdeutigkeit muss erkannt werden.
6. Kandidaten entfernen; der erfolgreiche ursprüngliche Zustand muss wieder entstehen.

<a id="gleichzeitiger-neuer-stand-und-alte-antwort"></a>
### Gleichzeitiger neuer Stand und alte Antwort

1. Capture für WorkspaceRevision 21 erstellen.
2. Host nimmt anschliessend Revision 22 an.
3. Analyse von 21 endet nach der Analyse von 22.
4. `acceptAnalysis` für 22 liefert `ACCEPTED`; für 21 anschliessend `STALE_NO_COMMIT`. Der letzte Reuse-Stand bleibt auf 22; Client bleibt auf 22.
5. Ein RenamePlan aus 21 wird abgelehnt, auch wenn der betroffene Name im neuen Dokument zufällig gleich geschrieben ist.
6. Revision 23 ändert nur eine Nachbardeklaration. Der neue Capture bietet den akzeptierten Stand 22 zur Wiederverwendung an; unveränderte eindeutige SymbolIds bleiben erhalten. Ein frischer Lauf bestätigt das fachliche Ergebnis.
7. Ein Snapshot aus einem anderen Capture bei gleicher WorkspaceRevision wird wegen abweichender Wurzeln oder Optionen zurückgewiesen. Ein Capture aus einer anderen Workspaceinstanz wird auch bei identischem Text nicht angenommen.

<a id="unicode-und-mehrere-deltas"></a>
### Unicode und mehrere Deltas

Fixture enthält Umlaut, Emoji, CRLF und eine leere letzte Zeile. Zwei LSP-Änderungen derselben Notification verschieben zunächst Text und ändern danach einen Bereich im verschobenen Zwischenstand. Ergebnistext, Parserdiagnose, Hover und Diagrammanker müssen die exakten UTF-16-Offsets teilen. Der Test wird auf JVM und im Browser ausgeführt.

<a id="speicher-und-abbruch"></a>
### Speicher und Abbruch

Mit bewusst kleinen Cachelimits werden wiederholt Quellen geändert, Snapshots gehalten und wieder freigegeben. Die Anzahl intern gehaltener Einträge bleibt innerhalb des Limits; ein externer alter Snapshot bleibt lesbar. Abbruch wird vor Parse, nach Deklarationsindex, nach Binding und vor Gate ausgelöst. Anschliessende erfolgreiche Läufe dürfen keine Diagnosen oder Bindungen aus dem abgebrochenen Lauf übernehmen.

<a id="atomare-repositoryübernahme-und-auswahlidentität"></a>
### atomare Repositoryübernahme und Auswahlidentität

`Workspace.configuration()` liefert die aktuelle unveränderliche Konfiguration.
Die zusätzlichen `applyBatch(updates,expectedRevision,configuration)` und
`applyBatch(updates,expectedRevision,configuration,expectedConfigurationFingerprint)`
installieren Quellen und Konfiguration atomar. Im zweiten Fall muss auch die
vollständige bisherige Konfiguration übereinstimmen; so gehen Cacheänderungen
während eines Downloads nicht verloren. Alle Prüfungen erfolgen vor jeder
Mutation, neue Quellrevisionen vergibt ausschliesslich der Workspace. Die
bestehende Zweiparametervariante bleibt erhalten.

`acceptAnalysis` vergleicht den Fingerprint des eingefrorenen Compilerrequests
mit dem der Analyse. Er bindet Quellrevisionen, Optionen und die tatsächliche
Resolverauswahl. Cacheänderungen bleiben semantisch neutral. Eine andere
WorkspaceRevision verhindert die Übernahme.
