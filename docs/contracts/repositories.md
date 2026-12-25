# Modellauflösung und Repositories

Der reine Resolver bereitet eine unveränderliche Closure vor. Hosts beschaffen Inhalte und reichen sie in bedingte Workspaceupdates ein. Index-, Byte- und Zeitidentitäten bleiben getrennt.

<a id="identitäten-und-versionsbegriffe"></a>
## Identitäten und Versionsbegriffe

Es sind mindestens fünf verschiedene Begriffe zu erhalten:

| Begriff | Beispiel/Bedeutung | Behandlung |
|---|---|---|
| Sprachversion | INTERLIS 2.3 oder 2.4 | `LanguageVersion`, beeinflusst Grammatik und Semantik |
| Modellversion | Versionsangabe im MODEL-Kopf | Originalstring, keine automatische Semver-Interpretation |
| Quellenrevision | Änderung eines konkreten Dokuments | `SourceRevision`, vom Workspace vergeben |
| Repositoryrevision | Stand eines Indexes/Resolverkatalogs | opaker Fingerprint, beeinflusst Auswahl und Caches |
| Tool-/Profilversion | Compiler, Grammatik, Legacyauflösung | Bestandteil reproduzierbarer Eingaben |

Ein Dateiname ist nicht der Modellname. Eine Datei kann mehrere Modelle enthalten. Ein Modell kann auf mehreren Servern angeboten werden. Die Quellidentität ist die vom Host kanonisierte logische URI; ihre Gleichheit führt keine Netzwerkoperation aus. Dateipfadnormalisierung, Gross-/Kleinschreibung, Symlinks und Arbeitsverzeichnis sind explizite Hostregeln. Ein `file:`-URI wird nicht nach Windowsregeln auf Linux umgeschrieben. Eine `https:`-URI wird nicht durch ungeprüfte Queryparameterentfernung verändert.

<a id="compiler-dtos-für-aufgelöste-inputs"></a>
## Compiler-DTOs für aufgelöste Inputs

Folgende Typen liegen unter `guru.interlis.compiler`, damit compiler unabhängig vom workspace bleiben kann. `SourceRange`, `SourceText` und Diagnosewerte stammen aus model. Verschachtelte Recordvarianten sind in ihrer jeweiligen sealed interface zu deklarieren.

`ResolutionReason` besitzt mindestens `NOT_FOUND`, `AMBIGUOUS`, `OFFLINE`, `ACCESS_DENIED`, `IO_FAILURE`, `INVALID_SOURCE`, `VERSION_MISMATCH`, `STALE_SOURCE`, `BUDGET_EXCEEDED`. `safeDetail` ist für Benutzer und Logs geeignet und enthält keine Zugangsdaten. `Ambiguous` enthält mindestens zwei unterschiedliche zulässige Kandidaten in deterministischer Reihenfolge. `Blocked` bezeichnet einen technischen/policybezogenen Auflösungsfehler, nicht einen erfundenen fehlenden Modellnamen.

`SourceSet.of(Map<SourceId,SourceText> sources, List<ImportBinding> imports, List<Diagnostic> resolutionDiagnostics, ResolutionFingerprint fingerprint)` erstellt eine defensive unveränderliche Eingabemenge. Der Map-Key muss zur SourceId im Wert passen. Für `Resolved` muss die Zielquelle vorhanden und in derselben Revision enthalten sein. Die Engine prüft Deklarationsoffset, Modellname und Modellversion nochmals gegen die tatsächliche Syntax. Der vom Aufrufer übergebene ResolutionFingerprint ist Resolverprovenienz, kein vertrauenswürdiger Beweis der tatsächlichen Quellenidentität. SourceSet-/Compilation-Fingerprinter berechnen die Identität zusätzlich selbst aus konkreten Texten, Bindungen und Optionen. Gleicher behaupteter Resolverhash bei verändertem Text oder Importziel darf keinen Cachetreffer erzeugen. Veraltete oder unpassende Bindungen ergeben einen expliziten ungültigen Eingabestand; sie werden nicht an ähnlich benannte Deklarationen angepasst.

`BySource` wählt alle Originalmodelle einer expliziten Datei. Ein fehlerhafter Dateikopf darf dadurch nicht unsichtbar werden. `ByName` wählt einen Modellnamen mit optionaler exakter Modellversion und Quellenhinweis. Das Builtin-Modell INTERLIS stammt aus der passenden compilerinternen Sprachfassung und wird nicht unbemerkt aus einem Repository überschrieben.

Für `ByName` übergibt der Workspace die ursprüngliche Anfrage und in
`SourceSet.rootResolutions()` die Entscheidung des Resolvers. `Resolved`
nennt die exakte Deklaration. `Missing` und `Ambiguous` bleiben bis zur
Gate-Entscheidung erhalten. Die Engine verifiziert genannte Deklarationen
an der eigenen Syntax. Direkte Compileraufrufe ohne Resolverentscheidung
lösen den Selektor aus den mitgelieferten Quellen auf.

<a id="reiner-resolver-im-workspace"></a>
## Reiner Resolver im Workspace

Paket: `guru.interlis.workspace.resolution`.

`SourceInventory` enthält eine feste `WorkspaceRevision`, unveränderliche
`SourceText`-Werte, einen Kopfindex und einen eingefrorenen Resolverkatalog.
Der Workspace vergibt die Quellrevisionen. Der Resolver erhält den Bestand
direkt und führt seine Berechnung ohne IO aus.

Der Konstruktor von `SourceInventory` erfasst neben Revision,
Quellen und Katalog eine `Map<SourceId, SyntaxSnapshot>` mit bereits geparsten
Quellen. Er führt keine Parserarbeit aus. Für jede Quelle müssen ID, Revision
und Originaltext mit dem Snapshot übereinstimmen; fehlende beziehungsweise
widersprüchliche Eingaben werden abgewiesen. `syntax()` stellt die defensiv
kopierte, unveränderliche Zuordnung bereit. Die Header werden daraus in
kanonischer Quellen- und anschliessender Deklarationsreihenfolge abgeleitet.
Parsing und Closurevorbereitung finden ausserhalb des Workspace-Monitors statt;
die Übernahme von Wiederverwendungsdaten bleibt an `acceptAnalysis` gebunden.

Der jeweilige Host (Compiler-CLI oder Compiler-GUI) erfasst bei offener Standardsuche die lexikalischen
Modellidentitäten der unmittelbaren Nachbardateien einmal pro Lauf. Die
Köpfe ergänzen die Kandidaten des reinen Resolvers. Sie haben die gleiche
Priorität wie lokale Workspace-Quellen. Eine ausgewählte lexikalische
Deklaration erscheint als offener Bezug mit genau einer Kandidatenidentität.
Der Repositorylauf prüft beim Laden den beim Scan bestimmten Digest und
anschliessend die Identität an der vollständigen Syntax. Erst danach liefert
der Resolver verifizierbare Wurzel-, Import- oder Übersetzungsbindungen.
Mehrdeutige Kandidaten bleiben erkennbar, auch wenn eine ihrer Quellen bereits
geladen ist. Der Workspace enthält ausschliesslich geladene Quellen.

<a id="trägerklassen"></a>
### Trägerklassen

| Klasse | Felder bzw. Methoden | Vertrag |
|---|---|---|
| `SourceInventory` | `workspaceRevision()`, `sources()`, `headers()`, `catalog()`, `fingerprint()` | defensive unveränderliche Sicht; Kopfindex nennt exakte Quellrevisionen |
| `ResolutionRequest` | `roots()`, `policy()`, `budget()`, `overlays()` | explizite Rootauswahl und Auswahlregeln |
| `ModelHeader` | Modellname, rohe Modellversion, Sprachversion, Deklarationsbereich, erkannte Imports, Kopfzustand | fehlertolerantes Indexergebnis; kein Semantikzertifikat |
| `ModelCandidate` | Name/Version, logische Quelle, Herkunft, optionaler Inhaltsdigest, Prioritätsgruppe | vollständiger Provenienzbezug; lokale Verfügbarkeit gesondert |
| `PendingSourceRequest` | gesuchtes Modell, mögliche Locator, Ursache, abhängig machende Importstellen | Vorschlag an Host, löst selbst nichts aus |
| `ResolutionTrace` | geordnete Auswahlentscheidungen mit Gründen | erklärt Auswahl/Mehrdeutigkeit; keine geheimen Headers |
| `ResolvedClosure` | `sourceSet()`, `dependencies()`, `negativeDependencies()`, `trace()` | alle zur fachlichen Prüfung benötigten Quellen vorhanden |
| `IncompleteClosure` | `partialSourceSet()`, `pendingFetches()`, `dependencies()`, `negativeDependencies()`, `trace()` | für Teilanalyse nutzbar; betroffene Roots nicht vollständig |

`ResolutionOutcome` ist sealed mit `PreparedClosure`, `ResolutionCancelled` und `ResolutionFailed`. `PreparedClosure` ist wiederum sealed mit `ResolvedClosure` und `IncompleteClosure`. Beide vorbereiteten Varianten besitzen `SourceSet sourceSet()`, `List<PendingSourceRequest> pendingFetches()`, `ResolutionTrace trace()`, `List<ResolutionDependency> dependencies()` und `List<ResolutionDependency> negativeDependencies()`. Bei vollständiger Auflösung ist pendingFetches leer; bei unvollständiger Auflösung bezeichnet sourceSet denselben partiellen Stand wie partialSourceSet(). `WorkspaceCapture.resolution()` stellt diese vorbereitete Closure dem Host und der Bridge öffentlich bereit. `ResolutionDependency` enthält die gesuchte ModelSelector-Auswahl, betroffene Importstellen, geprüfte Kandidaten/Zielauswahl, den Katalogfingerprint und die Art POSITIVE, NEGATIVE oder AMBIGUOUS. `rootLocations()` liefert die tatsächlich ausgewählten konkreten Wurzeldeklarationen in Anforderungsreihenfolge. Bei unvollständiger Auflösung enthält die Liste die ausgewählte Teilmenge. Alle Listen sind geordnet und unveränderlich. dependencies enthält alle Einträge; negativeDependencies ist daraus die Sicht auf negative und mehrdeutige Lookupabhängigkeiten.

`ResolvedClosure` sagt nur „Beschaffung vollständig“; Syntax-/Typfehler werden erst im Compiler beurteilt. Ein technisch fehlgeschlagener Resolverlauf erhält `FailureId` und strukturierte Diagnose statt einer leeren erfolgreichen Quellmenge.

<a id="prepare-vertrag"></a>
### prepare-Vertrag

**Vorbedingungen:** nullfreie unveränderliche Eingaben, mindestens eine Rootauswahl, positive sinnvolle Limits. **Nachbedingungen:** Auswahl und Trace sind deterministisch. Der Workspace bleibt unverändert. Ein vollständiges Ergebnis enthält jede benötigte Quelle genau einmal, aber alle benötigten Modelle einer Datei. **Fehler:** ungültige API-Eingaben führen zu gezielter Argumentausnahme; fehlende Modelle und Mehrdeutigkeit sind fachliche Resultate. **Abbruch:** zwischen Kandidatenlisten, Headeranalysen und Graphschritten prüfen; Teilresultate werden nur als abgebrochene/unvollständige Variante ausgegeben. **Besitz:** Resultate besitzen unveränderliche Daten; keine offenen Streams oder HTTP-Responses.

<a id="interne-klassen"></a>
### Interne Klassen

| Klasse | Kernmethoden | Algorithmischer Vertrag |
|---|---|---|
| `ModelHeaderIndexer` | `index(SourceText, ParseOptions, CancellationToken)` | nutzt geprüfte Syntax-/Tokeninfrastruktur; unabhängige zweite Regexgrammatik ist unzulässig |
| `CandidateSelector` | `select(ModelQuery, List<ModelCandidate>, ResolutionPolicy)` | Filter nach exakt verlangter Version/Quelle, dann profilierte Priorität; gleichwertige Mehrdeutigkeit explizit |
| `ClosureBuilder` | `build(roots, inventory, policy, token)` | Iteration bis Fixpunkt; visited-Menge auf konkreten Quellen/Modellen, begrenzte Queue |
| `ImportBindingAssembler` | `bind(ImportSite, SelectionResult, SourceInventory)` | erzeugt nur überprüfbare ModelLocation-Werte aus vorhandenen Texten |
| `ResolutionFingerprinter` | `fingerprint(inventory, roots, policy, traceInputs)` | kanonische, längenpräfixierte Darstellung aller fachlich relevanten Auswahlinputs |

Importzyklen beenden die Beschaffung durch die visited-Menge; ihre sprachliche Zulässigkeit ist Aufgabe der Semantik. Ein rein technischer Zyklus im Repositoryindex erzeugt weder Endlosschleife noch pauschalen Sprachfehler.

<a id="auswahlregeln"></a>
## Auswahlregeln

Für das neue Standardprofil gilt:

1. Ein geöffneter Workspace-Text überschreibt den gespeicherten Inhalt derselben logischen SourceId. Ein Download darf diese Bearbeitung nicht zurücksetzen.
2. Ein expliziter Quellenhinweis bindet an diese Quelle. Ein anderes gleichnamiges Modell wird nicht still als Ersatz genommen.
3. Eine explizite Modellversion wird exakt abgeglichen. Datums- oder Semver-Sortierung wird nicht aus dem String geraten.
4. Explizit übergebene Quellen und konfigurierte Repositoryprioritäten werden in der dokumentierten Reihenfolge ausgewertet.
5. Im reinen Workspace-Resolver bleiben innerhalb einer gleichrangigen Auswahlgruppe mehrere unterschiedliche passende Definitionen mehrdeutig. Gleichheit wird durch geprüften Inhalt und Modellidentität entschieden, nicht nur Dateiname.
6. Der JVM-Beschaffungshost verwendet standardmässig das unten beschriebene ili2c-5.6.9-Profil. Explizite Auswahlen behalten ihre eigenen Einschränkungen.

Die endgültige Rootliste und Importauswahl werden in der Laufprovenienz festgehalten. Es gibt keinen aus Versionsstrings geratenen „neuestes Modell“-Fallback; der Host folgt der expliziten Vorgängerkette. Eine Suchfunktion darf mehrere Versionen anzeigen; die Kompilierung muss ihre konkrete Auswahl offenlegen.

<a id="jvm-host-für-dateien-und-http"></a>
## JVM-Host für Dateien und HTTP

Paket `guru.interlis.repository`, Modul `interlis-repository`. Diese APIs dürfen IO ausführen und werden durch CLI/LSP-Hosts bewusst aufgerufen.

| Klasse/Interface | Methode | Resultat/Fehlervertrag |
|---|---|---|
| `RepositoryClient` | `discover(ModelQuery, RepositoryConfig, CancellationToken)` | Kandidaten plus Provenienz; Netzwerkfehler getrennt von fachlich leerer Trefferliste |
| `SourceLoader` | `load(SourceLocator, FetchPolicy, CancellationToken)` | `LoadedSource` oder typisierter Ladefehler; keine Quellenrevision vergeben |
| `LoadedSource` | `sourceId()`, `text()`, `byteSha256()`, `origin()` | text exakt dekodiert; schreibgeschützte Daten; kein Live-Stream |
| `FileSourceLoader` | implementiert `load` | feste Pfad-/Symlink-/Zeichensatzpolitik, begrenzte Dateigrösse |
| `HttpSourceLoader` | implementiert `load` | expliziter HTTP-Client, Timeout, Redirect-/Grössenlimits, Abbruch |
| `RepositoryIndexReader` | `read(IndexPayload, RepositoryBase)` | standardkonforme Indexauswertung und sichere relative URI-Auflösung |
| `ContentStore` | `lookup(ContentDigest)`, `put(VerifiedContent)` | Cache kann fehlen; Treffer nur bei passendem Digest, atomare Speicherung |

`FetchPolicy` benennt `offline`, `maxBytes`, `connectTimeout`, `readTimeout` und optionalen `requestTimeout`. Die [HTTP-Netzwerkpolicy](#http-netzwerkpolicy-res-009-arch-005) legt die Defaults fest. Redirects sind auf fünf begrenzt; Cache und Proxy werden separat im Host konfiguriert. Der Kern kennt keine HTTP-Authentisierung. Tokens, Cookies oder signierte Querywerte dürfen weder zu DiagnosticArgument noch in öffentliche ResolutionTrace-Werte gelangen.

`LoadedSource.byteSha256()` liefert den SHA-256-Digest der geladenen Originalbytes. `SourceText.contentFingerprint()` gilt gemäss [Quellen und Syntax](sources-and-syntax.md) für UTF-16-BE-Codeeinheiten ohne BOM. Dekodierungsfehler werden gemeldet, nicht durch stilles Ersetzen unbekannter Bytes im Modell behoben. BOM-/Zeichensatzregeln für Legacyprofile werden als Inputvertrag getestet.

<a id="ablauf-mit-fehlendem-remote-modell"></a>
## Ablauf mit fehlendem Remote-Modell

1. Workspace enthält das bearbeitete Rootmodell. Der Host verwendet Workspace.capture(request,token); die vorbereitete Closure und ihre PendingSourceRequests sind über capture.resolution() öffentlich zugänglich.
2. `prepare` findet den Import, kann dessen Quelle noch nicht liefern und gibt `IncompleteClosure` plus `PendingSourceRequest` zurück.
3. Teilanalyse und LSP können den fehlenden Import sofort anzeigen.
4. Der Host verwendet `RepositoryClient`/`SourceLoader` ausserhalb einer Workspace-Mutationssperre.
5. Die geladenen Materialien werden mit erwarteter Revision atomar oder in überprüften Updates übernommen. Der Workspace vergibt die Quellenrevisionen. Bereits geänderte Editorquellen werden erhalten.
6. Der Host ergänzt den lauflokalen Bestand mit dem Syntaxergebnis der neuen
   Quelle. `prepare` prüft die Closure auf dem erweiterten Inventar. Bereits
   geparste Quellen behalten ihre Syntax. Mehrere Modellidentitäten derselben
   Datei können weitere offene Bezüge in einem Schritt erfüllen.
7. Erst dessen eingefrorenes SourceSet wird kompiliert. Ein währenddessen veralteter Lauf darf weiter fertig werden, aber nicht als aktuell veröffentlicht werden.

`Workspace.applyBatch(List<SourceUpdate>, WorkspaceRevision expected)` ist die atomare Ergänzung zu einzelnen Updates: alle Erwartungen und Textänderungen zuerst prüfen, dann Revisionen vergeben und alle Änderungen gemeinsam übernehmen. Bei einem Konflikt bleibt der ganze Batch unverändert und der Host bereitet ihn anhand des aktuellen Stands neu vor. Ein Download braucht keine neue Revision, wenn der identische Text derselben Quelle bereits vorhanden ist. Eine Wiederanlage nach Löschen verwendet den Revisionszähler der Tombstone-Historie weiter.

<a id="cache-und-negative-abhängigkeiten"></a>
## Cache und negative Abhängigkeiten

Ein fehlgeschlagener Lookup speichert eine Abhängigkeit auf Modellname, explizite Version, Prioritäts-/Katalogstand und Suchscope. Wenn später ein passendes Modell hinzukommt, müssen betroffene Analysen invalidiert werden. Negative Caches benötigen entweder einen kataloggebundenen Fingerprint oder eine festgelegte Gültigkeit im Host; ein dauerhaftes `not found` ohne Revision ist unzulässig.

Ein Headercache wird durch exakten Textfingerprint, Quellrevision, Grammatik-/Parseprofil invalidiert. Resolvercaches berücksichtigen zusätzlich Wurzeln, Auswahlpolicy, Repositoryrevision und Workspace-Overrides. Compiler-Semantikcaches berücksichtigen die resultierenden Bindungen. Gleichbleibende öffentliche Namen allein reichen nicht aus: eine geänderte Domänengrenze oder ein Constraint kann nachgelagerte Ergebnisse verändern.

<a id="konkrete-vertragstests"></a>
## Konkrete Vertragstests

`ResolutionContractTest` enthält mindestens: explizite Quelle schlägt gleichnamigen Serverkandidaten; Workspace-Override schlägt gespeicherten Text; zwei gleichrangige vorhandene Workspaceversionen ohne Auswahl sind mehrdeutig; exakte Version wählt genau eine Definition; ein gefundener Importname mit falschem Header wird beanstandet; zwei Modelle in einer Datei teilen Textbesitz, behalten eigene Positionen; missingImport wird nach SourceUpdate aufgelöst; eine entfernte Abhängigkeit wird über die Closure invalidiert; verspäteter Download überschreibt keine Editoränderung; gleiche Texte behalten Revisionen; sourceRange mit alter Revision wird nicht verwendet.

HTTP-Integrationstests verwenden einen lokalen kontrollierten Server. Der Test des Auswahlalgorithmus verwendet nur SourceInventory. Dadurch ist klar, ob ein Fehler aus IO, Modellbeschaffung oder Sprachbindung stammt.

`TRANSLATION OF` begründet eine Prüfabhängigkeit auf das Originalmodell und
dessen Import-Closure, ohne dessen Namensraum implizit zu importieren.
Die Vorbereitung verwendet die vorhandenen `SourceInventory.syntax()`-Snapshots;
es erfolgt kein zusätzliches Parsing. Positive, fehlende und mehrdeutige
Originale erhalten `ResolutionDependency`-Einträge ohne künstliche ImportSites.
Fehlende Originale bleiben als `PendingSourceRequest` sichtbar. Ein später
hinzugefügtes Original oder Änderungen seiner Imports werden neu vorbereitet
(RES-003/006). `WorkspaceTest` prüft Quellen in getrennten Dateien, Fehler und
anschliessende Korrektur sowie das spätere Hinzufügen des Originals.

`ResolutionRequest.overlays` führt die nichtnullfähigen `SemanticOverlays`.
Der Workspace übergibt die Overlays des Compilerrequests an den Resolver. Extern konfigurierte
Translationen erzeugen wie Quelltranslationen Originalabhängigkeiten samt
transitiven Imports, ohne Originalnamensräume zu importieren. Auswahl und
negative Abhängigkeiten berücksichtigen exakte Version/SourceHint; der
Compiler überprüft die tatsächliche fachliche Zielbindung selbst.

`SourceInventory.fingerprint` ist eine längenpräfixierte UTF-16-Inhaltsidentität
(inventory-v2) aus SourceIds, Quellrevisionen/-inhalten und ResolverCatalog; der
allgemeine WorkspaceRevision-Zähler gehört nicht hinein. Der Inventardigest
fliesst in den Resolverfingerprint und darüber in den Fingerprint des
Compilerrequests ein. ResolverCatalog.fingerprint verwendet ebenfalls sortierte
längenpräfixierte Inhalte statt kollisionsanfälliger key=value-Verkettung.
Overlay-Rückkehr A→B→A bei unveränderten Quellen stellt dieselbe fachliche
Identität wieder her, ohne ein verspätetes Capture akzeptieren zu dürfen.

<a id="durchgehende-bedingte-hostbeschaffung"></a>
## durchgehende, bedingte Hostbeschaffung

`ResolutionPolicy(boolean preferWorkspaceSource, Map<String,ModelSelector.ByName>
modelSelections, Map<SourceId,Integer> sourcePriorities)` ist unveränderlich und
nullfrei. Der bisherige Einparameterkonstruktor bleibt erhalten. `qualify` ergänzt
fehlende Einschränkungen; `select` schneidet angeforderte und konfigurierte exakte
Version/Quelle und wählt erst danach die niedrigste Prioritätszahl. Nicht gerankte
Workspacequellen haben bei `preferWorkspaceSource=true` Rang -1, sonst 0.
Unterschiedliche Definitionen derselben Gewinnergruppe bleiben mehrdeutig.
`BySource` bezeichnet weiterhin sämtliche Modelle der Datei. Für eindeutige
benannte Roots übergibt der Workspace die tatsächlich gewählte Version/SourceId
an den Compiler. Weder Modellversionsstrings noch Sprachausgaben werden als
„Latest“ interpretiert; beide unterstützten Sprachfassungen bleiben indexierbar.

Der reine Resolver erzeugt auch für fehlende/mehrdeutige benannte Roots negative
Abhängigkeiten und PendingSourceRequests. Seine Header-/Kandidatenscans und
Closureiteration prüfen Abbruch und `maxSemanticWorkUnits`; Überschreitung ergibt
`ResolutionCancelled(RESOURCE_LIMIT)`. Negative Abhängigkeiten gehören auch zur
vollständigen `dependencies`-Sicht der unvollständigen Closure. Der resultierende
`resolved-input-v2`-Fingerprint enthält längenpräfixiert Inventar, Policy, Roots
und Overlays. Die reine Inhaltserkennung des Inventars bleibt davon getrennt.

**Originalbindungen:** `guru.interlis.compiler.TranslationBinding(translated,
original)` enthält zwei `ModelLocation`-Werte. `SourceSet.translations()` und die
fünfparametrige `SourceSet.of`-Fabrik transportieren diese unveränderlichen Werte;
bisherige Fabriken verwenden eine leere Liste. Der Resolver erzeugt sie sowohl
für `TRANSLATION OF` als auch für externe Translation-Overlays. Der Compiler
prüft Quelle, Revision, Name, Version und tatsächlichen Deklarationsoffset sowie
den erklärten/konfigurierten Zusammenhang erneut. Veraltete, widersprüchliche
oder erfundene Bindungen ergeben `ILI-RES-0007` und `MISSING_INPUT`, ohne stillen
Namensfallback. Eine geprüfte Originalbindung importiert keinen Namensraum;
dieselbe Identität erreicht `ModelTranslation.sourceTarget` und die gemeinsame
Korrespondenzprüfung. Unaufgelöste/mehrdeutige Originale behalten ihre bisherigen
Diagnosen. `CompilationRequest.fingerprint()` nutzt dieselbe kanonische
Compileridentität wie die Engine (`compilation-v4`, einschliesslich tatsächlicher
Originalbindungen, unabhängig von Parsemodus/Wiederverwendung).

`RepositoryClosureService(SourceLoader,ContentStore).resolve(Workspace,
AnalysisRequest,RepositoryResolveOptions,CancellationToken)` liegt ausschliesslich
im JVM-Hostmodul. Es nimmt einen Capture, verarbeitet Quellen in einem privaten
Workspace mit dem gemeinsamen Parser/Resolver und lädt Indizes erst nach, wenn
Quellen fehlen. Bereits vollständige eingefrorene Closures benötigen auch offline
keinen Providerzugriff. Neue Texte werden erst mit dem zurückgegebenen Batch im
Zielworkspace wirksam. Erfolgreiche Updates veröffentlichen keine provisorischen Revisionen. Ablehnungen können unveränderliche heruntergeladene Texte mit ihren privaten Quellrevisionen zur Diagnoseanzeige liefern; ursprüngliche Quellen behalten dabei ihre Originalrevision.

Alle folgenden Typen liegen unter `guru.interlis.repository`; Maps/Listen sind
defensiv kopiert, nullfrei und unveränderlich:

| Typ | Inhalt / Ergebnis |
|---|---|
| `ModelPin` | Modellname, exakte rohe Version, kanonische SourceId, SHA-256 der Originalbytes; `selector()` liefert den passenden ByName-Selektor |
| `ResolutionLock` | Map Modellname→unveränderliche Liste sämtlicher ausgewählter Versions-/Quellenpins und Map Index-SourceId→ContentDigest, geordnete Suchschritte und nicht verfügbare Quellen mit Ladeursache; zusätzliche benötigte Remoteabhängigkeiten sind beim Replay verboten |
| `RepositoryResolveOptions` | explizite RepositoryConfig, Modellpins, Quellen-/Indexpins und optionaler Lock |
| `RepositoryResolutionOutcome.Prepared` | `PreparedRepositoryUpdate`; Beschaffung vollständig, kein Schema-/Sprachgültigkeitsnachweis |
| `.Rejected` | nichtleere Liste typisierter `RepositoryProblem`-Werte; NOT_FOUND, AMBIGUOUS, VERSION_MISMATCH, INVALID_SOURCE, INDEX_FAILURE, LOAD_FAILURE, PIN_MISMATCH, LOCK_MISMATCH oder CHANGED_SOURCE; Ladeursache separat |
| `.Cancelled` | tatsächlicher CancellationReason, kein Teilbatch |
| `.Stale` | erwartete/aktuelle WorkspaceRevision, kein Teilbatch |
| `PreparedRepositoryUpdate` | erwartete Revision, SourceUpdates, vollständige Konfiguration, Lock und sichere Trace; an den ursprünglichen Workspace gebunden |

`PreparedRepositoryUpdate.apply(workspace)` führt keine IO aus. Quellen und
Konfiguration werden gemeinsam durch `Workspace.applyBatch` übernommen. Ein
fremder Workspace, ein veralteter Revisionsstand oder eine zwischenzeitlich
geänderte vollständige Konfiguration (auch Cachelimits) wird ohne Teilmutation
abgewiesen. Vorhandene Editorquellen werden nicht durch Downloads überschrieben.
Explizite Pins werden auch für ausgewählte vorhandene Texte geprüft.

Versionswerte im Index bleiben als rohe Strings einschliesslich signifikanter
Leerzeichen erhalten. Nachgeladene Auswahl wird nicht als neuer globaler Pin
materialisiert; konkrete Originalbindungen bleiben pro Übersetzung getrennt.
Locks können mehrere Versionen/Quellen eines Namens festhalten. Eine vollständig
beschaffte kombinierte Closure unterliegt weiterhin der Sprachregel
MODEL_NAME_UNIQUE; die Beschaffung erklärt deren Verletzung nicht zum Resolverfehler.

Der Host verifiziert tatsächliche UTF-8-Bytes, SHA-256, optional veröffentlichtes
MD5 sowie Name/Version/Sprachfassung im geparsten Header. Indexfehler und
Ladefehler sind getrennte Ursachen. Das Standardprofil setzt die Suche bei
unverfügbaren Repositorymetadaten mit einer sichtbaren Warnung fort. Eine bereits
ausgewählte Modelldatei wird bei einem Fehler nicht durch einen anderen Kandidaten ersetzt. `RepositoryClient.discover` behält seinen separaten partiellen Suchvertrag.
Online richtet sich die Wiederverwendung nach Cachealter und optionaler
Index-MD5 gemäss [Cachevertrag](#cache-nach-ili2c); eine zweite Online-Abschlussprüfung entfällt. Liefert die
normale Beschaffung widersprüchliche Bytes derselben Quelle, bleiben
CHANGED_SOURCE bzw. verletzte Pins/Locks Fehler. Bei ungesicherten lokalen
Dateien belegt ein neu ermittelter Digest die tatsächlich gelesenen Bytes.
Ein vom Erzeuger atomar veröffentlichter Dateistand oder ein vorher bekannter
und geprüfter Digest ist Voraussetzung für eine zugesicherte konsistente
Dateisicht bei gleichzeitiger Änderung. Spätere Workspaceänderungen
werden beim Apply erkannt. IO und Parserarbeit liegen ausserhalb des Monitors
des Zielworkspaces.

Offline lädt der Host ausschliesslich digestverifizierte Cacheinhalte. Bekannte
Pins/Locks haben Vorrang vor Herkunftsmetadaten; für diesen Pfad wird der Loader
nicht aufgerufen. Ohne Pin/Lock darf der explizite Cachehost den letzten lokal
gespeicherten URL-Stand verwenden; ein uncached Loader lehnt dies ab. Ohne
erforderlichen Treffer ist die Ladeursache OFFLINE. Kein Offlinepfad führt HTTP
aus. Workspaceinputs und
Cachehits erhalten weiterhin getrennte Text-/Byteidentitäten. Lokale Roots sind
separate Eingaben, ausser sie wurden ausdrücklich gepinnt. Ein Lock friert keine
ungepinnten Editoränderungen ein.

`RoutingSourceLoader` verarbeitet lokale Pfade, `file:` und HTTP(S). Datei-URIs
werden im Host lexikalisch auf absolute normalisierte Pfade kanonisiert; keine
Symlinkauflösung, Querybereinigung oder plattformfremde Pfadumschreibung.
`SourceLoadException.source()` liefert bei Ladefehlern für einen aufgelösten
lokalen Pfad dessen kanonische Datei-URI. Der Ladegrund steht in `reason()`.
`FileSourceLoader` begrenzt auch den tatsächlichen Streaming-Read, nicht nur eine
vorherige Dateigrösse. Indexauflösung vergleicht URI-Komponenten und dekodierte
Pfade und weist auch kodierte `..`-Ausbrüche ab. `RepositoryCatalog.revision`
(`repository-catalog-v3`, einschliesslich `browseOnly`) enthält längenpräfixiert alle Modellmetadaten,
Prioritäten, Indexherkünfte, Fehler und die FetchPolicy.

`DirectoryContentStore(Path[,maxEntryBytes])` ist ein optionaler atomarer,
digestadressierter Cache. Fehler, übergrosse oder korrupte Einträge sind Misses;
Treffer werden erneut gegen den Digest geprüft. Die Defaultgrenze ist 16 MiB pro
Eintrag. `InMemoryContentStore` bleibt verfügbar. `ResolutionLockCodec.encode` /
`decode` verwendet deterministisches UTF-8-XML `interlis-resolution-lock` in
Version 2. Der Codec sortiert Indizes und Modelle und weist DTDs, externe
Entities, unbekannte Felder, doppelte Modellidentitäten und andere
Lockversionen zurück.
Verschiedene Versionen/Quellen desselben Namens bleiben getrennte Listeneinträge,
kanonisch nach rohem Versionsstring und SourceId sortiert; dies ist keine Latest-Auswahl. Decode begrenzt die Eingabelänge
auf 8 Mi UTF-16-Einheiten; Dateiadapter begrenzen zusätzlich gelesene Bytes.

Ausführbare Verträge: `ResolutionBoundaryContractTest`,
`TranslationSelectionContractTest`, `RepositoryClosureContractTest`,
`ResolutionLockContractTest`, `RepositoryCliContractTest` und
`ResolutionPolicyProtocolTest`; portable Szenarien verwenden dieselbe Policy.
`PinnedRealClosureTest` prüft die exakten offiziellen 2.3-Roads- und
2.4-CHBase-Closures mit tatsächlichen öffentlichen Import-/Basistyp-/Member-/Enum-
und Herkunftsassertions sowie Fresh/Reuse. Originalmodelle und Originalindizes
liegen mit SHA-256 in `interlis-repository/src/test/resources/closures/`;
der grosse unveränderte geo.admin.ch-Index ist verlustfrei gzip-komprimiert.

<a id="cli-verbraucher-der-repository-closure"></a>
## CLI-Verbraucher der Repository-Closure

RES-001/004/007–009/011: `check`, `compile`, `analyze` und `diagram` beschaffen
benannte Roots und transitive Imports über dieselbe Hostvorbereitung
mit RepositoryClosureService. Der CLI-Options-/Konfigurations- und Lockvertrag
steht in [CLI-Vertrag](../usage/cli.md). `format` benötigt nur Syntax und führt keine Beschaffung
aus. Die Compiler-CLI und die [Desktop-App](../usage/desktop.md) suchen
ohne explizite Repositoryliste zuerst in den
Verzeichnissen der übergebenen Modelldateien und verwenden anschliessend
das zentrale HTTPS-Repository für noch offene Modellanfragen. Die lokale
Suche arbeitet ohne Index und ohne Rekursion. In der offenen Suche werden
optionale Nachbarn mit `INVALID_ENCODING` übersprungen. Explizite Eingaben,
Quellen aus Modell- oder Quellenpins und Lock-Quellen behalten den strikten
Ladevertrag. Die GUI verwendet alle Modelle der expliziten Dateien als
Wurzeln. Eine konfigurierte Repositoryliste ersetzt die Standardsuche.
Die CLI erfasst lokal entdeckte, aufgelöste Modelle im Lock mit
Quellenidentität und Digest.
Der Compilerkern erhält die aufgelösten Quellen vom Host.
`SemanticRepositoryCommandsTest` prüft lokale und HTTP-Closures, explizite
Quellen, mehrere Repositories, Pins, Locks, Offlinebetrieb, Fehler und Abbruch.

<a id="repositorybesuche-und-versionsketten-im-standardhost"></a>
## Repositorybesuche und Versionsketten im Standardhost

RES-001–009/011/012: Die Beschaffung MUSS ohne Lock standardmässig dem
Profil `ili2c-5.6.9` folgen. Referenzstand und Originalquellen mit Prüfsummen:
Referenzmanifest.
Direkte Indexangaben mit derselben Basis werden in ihrer konfigurierten
Reihenfolge anhand der Index-URI unterschieden. Repositoryverknüpfungen
werden weiterhin anhand der Basis-URI besucht.

Je Modellabfrage werden zuerst sämtliche konfigurierten Repositories in ihrer
Reihenfolge besucht. Danach folgen die Elternketten in einer FIFO-Warteschlange,
anschliessend die Unterrepositories in einer FIFO-Warteschlange; nach einem
Unterrepository werden zunächst dessen Elternketten abgearbeitet. Elternbesuche
fügen keine zusätzlichen Unterrepositoryzweige hinzu. Ein besuchtes Repository
wird pro Abfrage nur einmal verarbeitet. Der erste passende Treffer beendet die
Suche; dessen `ilisite.xml` und spätere Repositories werden nicht mehr geladen.
Dokumente werden innerhalb eines Beschaffungslaufs wiederverwendet. Ein leerer
Index mit gültigem RepositoryIndex-Profil darf als Mutterrepository dienen.

`RepositorySiteReader.read(IndexPayload,RepositoryBase)` liefert `Site` mit
geordneten unveränderlichen `parents()` und `subsidiaries()`. XML-Entities und
DTDs sind verboten. Relative Links werden an der Basis aufgelöst; HTTP(S) und
lokale Datei-Repositories sind zulässig. Ein Remoteindex darf keine lokalen
Dateizugriffe über Siteverknüpfungen einführen. Dateiidentitäten werden wie bei
Modelldateien kanonisiert; HTTP und HTTPS bleiben verschiedene Identitäten.

`RepositoryModelMetadata` ergänzt `boolean browseOnly`; der bisherige
Konstruktor setzt `false`. Die Auswahl erhält die originale Indexreihenfolge.
Für indexiert beschaffte Imports gilt die Sprachfassung sämtlicher
Importeure derselben Auswahl. Benötigen sie unterschiedliche Sprachfassungen,
wird die Beschaffung mit `VERSION_MISMATCH` abgelehnt. Mit einschlägigem
Modellpin oder Lock lautet der Grund `PIN_MISMATCH` bzw. `LOCK_MISMATCH`.
Dies gilt auch für einen neuen Import aus bereits beschafftem Inhalt. Der
Workspace-Katalog hält die Indexherkunft für die jeweilige Quelle und
ihren Text fest. Eine lose Datei behält damit auch bei Wiederverwendung
neben einer indexiert beschafften Datei die Sprachregel der losen Suche.
Die Wahl zwischen 2.4 und 2.3 für eine unqualifizierte benannte Root ohne
Importkontext erfolgt weiterhin in dieser Reihenfolge innerhalb des
jeweils besuchten Indexes.

Jede benannte Auswahl für heruntergeladene Modelle folgt ihrem eigenen
Indexlookup. Eine andere Deklaration derselben Datei nimmt erst nach ihrer
Auswahl an der laufenden Namensauflösung teil. Der Host verwendet Text und
Syntax für weitere ausgewählte Einträge derselben Datei erneut. Explizite
Indexe behalten ihre konfigurierte Reihenfolge. Aus Siteverknüpfungen
erreichte Indexe folgen der bestehenden Suchreihenfolge je Abfrage.
Kann der installierte Workspace wegen konkurrierender Deklarationen
eine Bindung dieser Auswahl nicht erhalten, wird der ganze Batch mit
`AMBIGUOUS` abgelehnt. Exakte Pins bleiben zur Auflösung solcher
Kollisionen verfügbar.
Nach Filtern nach Modellname und Sprachfassung werden `browseOnly`-Einträge
ignoriert. Exakte Version-/Quellenanforderungen werden vor der Kettenreduktion
angewendet und dürfen historische Versionen auswählen.
Ohne solche Einschränkung wird die erste Version ohne Vorgänger gewählt und
die Kette über `precursorVersion` verfolgt. Weitere Starts beziehungsweise
Nachfolger desselben Vorgängers werden mit Warnung ignoriert. Eine unterbrochene
Kette liefert die letzte erreichbare Version mit Warnung; ohne Startversion
wird das Modell mit Warnung ignoriert. Versionsstrings werden nicht sortiert.

`RepositorySearchStep(modelName,repository,kind,detail)` ist eine geordnete,
unveränderliche, geheimnisbereinigte Entscheidung. `LOOKUP` und `SELECTED`
bezeichnen Besuche und Auswahl; die übrigen Varianten begründen Warnungen.
`RepositoryDiagnostics` projiziert diese Fakten gemeinsam für alle Verbraucher.
`RepositoryProblem` ergänzt die konkrete optionale Quelle und vollständige
Kandidatenmetadaten. `RepositoryResolutionOutcome.Rejected` ergänzt
`diagnostics`, `sources` und `steps`; sein alter Konstruktor bleibt erhalten.
Die Diagnosen verwenden die tatsächliche Importstelle einschliesslich UTF-16-
Bereich und Quellrevision. Benannte Roots ohne Quellstelle bleiben global.

`WorkspaceConfiguration` ergänzt eine defensiv kopierte Liste globaler
`resolutionDiagnostics`; der bisherige Konstruktor setzt eine leere Liste.
Sie beeinflusst den Konfigurationsfingerprint und wird beim Capture in das
`SourceSet` übernommen. Repositorywarnungen erreichen so das einzige
Compiler-Gate und dessen bestehende Warnungspolitik. Keine zweite
Schemafreigabe im Host. Erfolgsbatches bleiben atomar und workspacegebunden.

Der Codec liest und schreibt Resolution-Locks als XML-Version 2 mit dem Profil
`ili2c-5.6.9`. Locks halten geordnete `steps`, konkrete Ladeursachen in
`unavailable` und die SHA-256-Digests der verwendeten Modell- und Siteindizes
in `indexes` fest. Der Codec weist ältere Locks als nicht unterstützt zurück.
Version 2 friert die Suchentscheidungen und ausgewählten Quellen ein. Replay
prüft die vollständigen eingefrorenen Metadaten gegen ihre Digests und bindet
die ausgewählten Identitäten direkt aus diesen Indizes, ohne eine neue Suche
oder neue Kettenentscheidung. Es akzeptiert keine zusätzlichen unbekannten
Metadaten. Dadurch bleiben auch Locks erweiterter, bereits geladener
Workspace-Closures in einem frischen Workspace reproduzierbar. Offline
werden nur digestgeprüfte Cachetexte und eingefrorene Nichtverfügbarkeiten
verwendet. Der Onlinepfad prüft die tatsächlich gelesenen Bytes beim Laden
gegen die Lock-Digests. Fehlende Cachebytes führen zu `OFFLINE`.

`maxSemanticWorkUnits`, `maxDiagnostics`, die kumulative Grenze
`maxTotalSourceUtf16Length` und die bestehenden Fetchlimits begrenzen die
Beschaffung. Abbruch oder Budgetüberschreitung veröffentlicht keinen Teilbatch.
`RepositoryClient.catalog/discover` bleiben separate explizite Katalogabfragen;
ihre rohen Kandidatenlisten sind keine automatische Kompilierauswahl.

Abnahmen: `RepositorySearchContractTest`, `RepositoryParityIntegrationTest`,
`RepositoryClosureContractTest`, `RepositoryDiagnosticsContractTest` und
`repositoryReferenceCheck`. Ketten- und Indexreihenfolge im Host und Mehrdeutigkeit im reinen Workspace werden separat geprüft.

`HostRepositories.createObserved(workingDirectory, RepositoryCacheConfiguration, observer)`
ist die explizite JVM-Komposition. `Access.loader()`, `contentStore()` und
`closureService()` teilen Inhaltscache und den lauflokalen Beobachtungskanal.

`HostRepositories.Access` besitzt seine HTTP-Clients. Der Host schliesst
den Zugriff, sobald alle Aufrufe des Loaders und der zugehörigen Dienste
abgeschlossen sind. Die Compiler-CLI begrenzt die Lebensdauer mit
`try-with-resources` auf die Modellauflösung. Auch bei Fehlern und Abbruch
leitet `close()` das Herunterfahren aller eigenen Clients ein, ohne auf deren
Beendigung zu warten. Mehrfaches Schliessen ist erlaubt. Übergebene
Dekoratoren und andere Zugriffe bleiben unberührt.

`RepositoryCacheConfiguration.defaults(home)` wählt `home/.interlis-cache`,
`at(path)` eine alternative Ablage und `disabled()` ausschliesslich Speicher.
Die Konfigurationswerte sind nullfrei und unveränderlich. Pfade sind absolut normalisiert.
Die Konstruktion erzeugt keine Dateien. Es gibt keinen globalen Cache oder Lauf.
`SourceLoader.loadCached(locator,offlinePolicy,token)` ist der explizite sichere
Offlineport: die Defaultmethode lehnt ohne Aufruf von `load` ab. Dadurch bleiben
bestehende funktionale eigene Loader offline frei von impliziten Hostzugriffen.
Die Überladung mit `RepositoryCacheRequest` delegiert standardmässig an
diesen Port. Cachefähige HTTP-Hosts übernehmen den Anfragekontext für
die Beobachtung, der Routing-Loader reicht ihn für HTTP(S) weiter.
Eine Online-Policy ist an diesem Port ein API-Fehler.
`new HttpSourceLoader()` verwendet keinen persistenten Cache.

Offline führt der Host denselben konfigurierten Suchpfad anhand der lokal
verfügbaren verifizierten Indexe aus. Beim Standardhost kommt der freie
Offline-Lookup aus dem HTTP-URL-Cache. Für lokale Dateiindizes stellt der
Dateiloader keinen Offlinecache bereit. Ein verifizierter Lock kann ihre
gespeicherten Index- und Modellbytes direkt laden. Explizit bereitgestellte
Quellen und die lokale Nachbarsuche von CLI und GUI bleiben verfügbar. Optionale
Site-Ausfälle bleiben Warnungen. Fehlt das
Modell in den verfügbaren Indizes, bleibt `NOT_FOUND` oder
`VERSION_MISMATCH` erhalten. Fehlende erforderliche Indizes oder Quellen
führen zu `OFFLINE` mit Quellidentität. Die unavailable-Provenienz hält auch
optionale Ausfälle für Locks fest. Pins und Locks lesen ihren exakten Digest
unabhängig von der zuletzt gespeicherten URL-Zuordnung.

Cachebeobachtung umfasst `DOWNLOAD`, `FRESH_HIT`, `OFFLINE_HIT`,
`OFFLINE_MISS`, `CACHE_MISS` und `WRITE_UNAVAILABLE`. Ein Fehler beim
persistenten Schreiben wird einmal je Zugriff gemeldet. Verifizierte
heruntergeladene Bytes bleiben für den laufenden Zugriff verwendbar.
Die CLI stellt eine operative Warnung dar und erhält die fachliche
Gateentscheidung.

Die menschliche CLI-Ausgabe zeigt standardmässig tatsächlich ausgeführte
lokale Suchen, Repositorysuchen, Modellauswahlen und Downloads in
Ereignisreihenfolge. Eine Modellauswahl nennt Modellname, Version und
bereinigte Quelladresse auf einer Zeile. `scan` erscheint einmal pro
untersuchtem Verzeichnis. Für übersprungene Nachbardateien nennt `skipping`
den Dateinamen und den Ladegrund in Klammern. Bei mehreren untersuchten
Verzeichnissen zeigt die CLI den vollständigen Pfad der Nachbardatei.
`cache hit` nennt den vollständigen Pfad der tatsächlich gelesenen
persistenten Modellcachedatei. Beim Lock-Replay
steht die ursprüngliche Quelle auf der Fortsetzungszeile. Treffer auf
Metadaten und gewöhnliche Cachefehlschläge stehen in der strukturierten
Laufbeobachtung. Die CLI zeigt explizite Pins ohne
Prüfsumme und meldet Lockoperationen. Historische Suchschritte eines Locks
bleiben als strukturierte Provenienz verfügbar. `--quiet` unterdrückt die
Laufmeldungen und erhält die Repositorydiagnosen und die Laufbeobachtung.

<a id="quellenbezogene-cachebeobachtung"></a>
## Quellenbezogene Cachebeobachtung

RES-013 / LOG-005/008: `RepositoryCacheObservation(RepositoryCacheEvent event,
Optional<String> safeSource, Optional<Path> modelCacheFile)` gehört zum
JVM-Repositorymodul. Die Komponenten sind nullfrei und immutable. Der
zweistellige Konstruktor bleibt für Ereignisse ohne Modellcachedatei
verfügbar. Die Anzeigeadresse entfernt Benutzerinformationen, Query und
Fragment vor Veröffentlichung. Sie dient der Darstellung. Globale
Schreibprobleme dürfen ohne Quelle beobachtet werden.
`HostRepositories.createObserved` und der Konstruktor von
`RepositoryClosureService` können einen `Consumer<RepositoryCacheObservation>`
erhalten. Jeder tatsächliche Zugriff veröffentlicht sein Ereignis einmal.
Ein Observerfehler beeinflusst die Beschaffung nicht.
HTTP- und beide Offlinepfade liefern bei jedem tatsächlichen Zugriff die
angefragte Quelle. Optionale Sites, Pins und Locks behalten ihre Herkunft.
Ein erfolgreicher persistenter Modellread kann den absoluten Pfad des
gelesenen und per Digest geprüften Inhalts tragen. Die Quelleigenschaft
stammt aus `RepositoryCacheRequest.model`. Sie bleibt bei Offline-Reads
und dem direkten Digestzugriff für Pins und Locks verfügbar. Eine
Cachedatei steht für den tatsächlich ausgeführten Lesevorgang und seine
UTF-8-Dekodierung. Beim direkten Offline-Archivzugriff bezeichnet
`OFFLINE_HIT` bereits das Auffinden digestgeprüfter Bytes. Bei einer
anschliessenden Ladeablehnung bleibt die optionale Dateiangabe leer.
Die Kompilierentscheidung folgt im Compiler-Gate.
`RunEvent.CacheLookup` bleibt bei den Statusdaten der bestehenden
Laufbeobachtung.

<a id="http-netzwerkpolicy-res-009-arch-005"></a>
## HTTP-Netzwerkpolicy (RES-009, ARCH-005)

`FetchPolicy(boolean offline,int maxBytes,Duration connectTimeout,Duration readTimeout,
Optional<Duration> requestTimeout)` ist unveränderlich und nullfrei. Bytezahl und
alle gesetzten Dauern sind positiv; Dauern müssen in long-Nanosekunden darstellbar
sein. Ungültige Werte ergeben IllegalArgumentException, Nullwerte
NullPointerException. Defaults: online, 16 MiB, Connect 15 s, Read 40 s, kein
Requestgesamtlimit.
Dateihosts verwenden weiterhin nur die für sie relevanten Limits.

Der Connecttimeout gilt für neue Verbindungen einschliesslich TLS-Aufbau über
HttpClient.Builder.connectTimeout. Ein Loader hält Clients nach Connecttimeout
getrennt. Der Readtimeout beginnt beim Absenden und wird beim Empfang der
Antwortheader sowie nicht leerer Bodydaten zurückgesetzt. Er begrenzt somit
Headerwartezeit und Leseinaktivität, nicht die Gesamtdownloadzeit. Der optionale
Requesttimeout gilt für einen vollständigen HTTP-Austausch einschliesslich Body.
Jeder Redirect erhält neue Zeitbudgets. Ein Closuregesamtlimit wird dadurch nicht definiert. Monotone Zeitmessung, begrenzte Abbruchlatenz und
Abbruch des Requests/Bodyempfangs sind verpflichtend. Timeout bleibt TIMEOUT,
Nutzerabbruch bleibt OperationCancelledException, andere IO-Fehler bleiben getrennt.
Unvollständige Antworten werden nicht in den Cache veröffentlicht.

`RepositoryProxyConfiguration` ist ein geschlossener unveränderlicher Hosttyp:
`SystemDefault()`, `Direct()`, `HttpProxy(String host,int port)`. Host und
Konfiguration sind nullfrei; ein manueller Host ist ein blosser Hostname oder
IP-Wert (IPv6 geklammert), ohne Schema, Zugangsdaten, Pfad, Query oder Fragment;
Port 1–65535. Validierung führt kein DNS/IO aus. Ungültige Werte werden abgewiesen.
SystemDefault übernimmt beim Erzeugen des Loaders den aktuellen JVM-ProxySelector
(bei null direkt); Direct verwendet NO_PROXY, HttpProxy einen eigenen HTTP-Selector
für HTTP und HTTPS-CONNECT. Der übernommene Selector ist eine Referenz auf die
Hostabhängigkeit, keine tiefe Kopie eines fremden mutierbaren Selectors.
Produktionscode verändert weder Systemproperties noch globale Selector-/
Authenticatorwerte. Eigene Authentisierung, PAC und Environmentinterpretation
sind nicht Teil dieses Abschnitts; SystemDefault delegiert an die JVM.

`HttpSourceLoader(RepositoryProxyConfiguration)` und
`HostRepositories.createObserved(Path, RepositoryCacheConfiguration,
Consumer<RepositoryCacheObservation>, RepositoryProxyConfiguration)` übernehmen
die explizite Proxywahl. Die Kurzformen verwenden SystemDefault. Hostinstanzen besitzen
ihre Clients und Proxywahl; Konstruktion löst keine Netzwerkzugriffe aus.
Offline lädt ausschliesslich verifizierte lokale Inhalte und kontaktiert keinen
Proxy. FetchPolicy-Felder gehen in die deterministische Katalogrevision v4 ein;
Proxywerte gehören weder zu Locks noch zum Compilerzustand.

`HttpNetworkPolicyTest`, `HttpSourceLoaderTest` und `RepositoryClientTest` prüfen Connect-, Read- und Requestlimits, die Proxywahl, die typisierten Fehler und Offlinezugriffe. Cache-, CLI- und Distributionsfälle prüfen die Hostgrenzen gemeinsam.

HTTP-Adressfehler (RES-009): Syntaktisch ungültige Redirect-Location und von der
HTTP-Requestkonstruktion abgewiesene Zieladressen ergeben IO_FAILURE mit festem,
wertfreiem Fehlertext. Dasselbe gilt für die initiale HTTP-Adresskonstruktion.
Die Abbildung fängt IllegalArgumentException ausschliesslich beim URI-Parsen,
beim Auflösen der Location und bei der Requestkonstruktion ab; ein allgemeiner
RuntimeException-Fang über den gesamten Loader ist nicht zulässig. Der ursprüngliche
Grund bleibt als interne Ursache erhalten, rohe Locationwerte gelangen nicht in
öffentliche Diagnosetexte. Relative HTTP(S)-Redirects und bisherige Scheme-/
Redirectlimit-, Timeout-, Abbruch- und Cacheverträge bleiben erhalten.
Abnahmen: HttpRedirectFailureTest, MalformedRepositoryRedirectTest sowie
gezielte Distributionsprozesse.

<a id="http-darstellung-und-reihenfolge"></a>
## HTTP-Darstellung und Beobachtungsreihenfolge

HTTP-GET sendet bei jedem Schritt `Accept-Encoding: identity`. Erfolgreiche
Antworten akzeptieren fehlendes `Content-Encoding` oder `identity`.
Andere Codierungen führen vor Dekodierung und Speicherung zu `IO_FAILURE`.
`Cache-Control: no-store` schliesst Persistenz aus. Teilantworten sind keine
vollständigen Quellen. `Vary` wählt keine Variante im Anwendungscache.
Die Anzeige redigiert Benutzerinformationen, Query und Fragment, während
die tatsächliche URL ihre Cacheidentität behält.

Der Aufrufer kann `RepositoryClosureService.resolve` einen
`Consumer<RepositorySearchStep>` mitgeben. Er erhält neue Suchschritte
synchron. Lookup erscheint vor dem Indexzugriff, Auswahl nach der konkreten
Wahl. Beim Lock-Replay bleiben historische Suchschritte Provenienzdaten.
Die Hostmeldungen teilen Darstellung und Redigierung mit der Diagnostik.
Keine Beobachtung verändert Gate, Auswahl oder Abbruch.

<a id="cache-nach-ili2c"></a>
## Cache nach ili2c

Metadaten haben 24 Stunden und Modelldateien sieben Tage Cachefrist ab dem
letzten vollständigen erfolgreichen Download je URL; Treffer verlängern sie
nicht. Genau an der Grenze bleibt ein Eintrag gültig, zukünftige Zeitpunkte
sind online unzuverlässig. Innerhalb der Frist wird vor Modellbeschaffung
die vorhandene Datei digestgeprüft und gegen die optionale Index-MD5 verglichen.
Fehlende/defekte/abgelaufene oder MD5-abweichende Inhalte werden vollständig
geladen. Ohne MD5 entscheidet die Frist. Nach Download bleibt die veröffentlichte
MD5 verbindlich. Bei einer Abweichung meldet die Auflösung einen Fehler und
behält den bisherigen URL-Stand. SHA-256, Pins und Locks werden zusätzlich
geprüft. HTTP lädt ohne Validator-Header. Ein 304 wird nicht als Cachetreffer verwendet. Die Auflösung führt auch mit Lock keine zweite Online-Abschlussprüfung aus.
Onlinefehler bleiben Fehler, nur --offline verwendet alte verifizierte Inhalte.

`RepositoryCacheRequest(Duration maxAge, Optional<String> expectedMd5,
boolean modelSource)` ist unveränderlich und nullfrei. Die Dauer ist
nichtnegativ, null Sekunden bedeuten unbedingt laden. Die Fabriken
`metadata()` (24 Stunden), `model(md5)` (sieben Tage) und `unconditional()`
wählen die Cachepolicy. Die Modellfabrik kennzeichnet den fachlichen
Beschaffungskontext. Der bisherige zweistellige Konstruktor verwendet
den allgemeinen Kontext. Die `SourceLoader.load`-Überladung mit Request
delegiert standardmässig an den bisherigen abstrakten Einstieg.
Routing-, HTTP- und verifizierende Loader reichen den Request weiter.
HTTP ohne Request lädt online unbedingt. Uhr ist explizit injizierbar.
Der HTTP-Loader mit persistentem Cache veröffentlicht die Bytes eines HTTP-Downloads
und danach den aktuellen URL-Verweis. Treffer lesen Cache und Archiv, ohne sie
neu zu schreiben. Die Closure archiviert verifizierte Online-Ergebnisse nicht
persistent verwalteter Loader und lokaler Quellen weiterhin für Locks.
Liefert ein eigener Loader Offline-Bytes aus seinem getrennten Cache,
ergänzt die Closure fehlende Digestobjekte im Lockarchiv.
`HostRepositories.Access.closureService(SourceLoader)` behält diese
Schreibzuständigkeit bei einem HTTP-delegierenden Loader bei.
Der URL-Baum liegt unter `by-url`. Beispielsweise enthält
`by-url/https/models.example.ch/transport/roads.ili/.current.xml`
den URL-Schlüssel, den Inhaltsdigest und den Zeitpunkt des vollständigen
Downloads. Jede URL-Komponente ist ein Verzeichnis. `~p` kennzeichnet einen
expliziten Port, `~` vor einem Kleinbuchstaben einen ursprünglichen
Grossbuchstaben. Adressen ausserhalb der portablen Abbildung, etwa solche
mit Query, verwenden `by-url/_opaque/<URL-SHA-256>/.current.xml`. Ein fehlender,
defekter oder unter einer fremden URL abgelegter Verweis ergibt einen Miss.
Die exakten Originalbytes liegen weiterhin einmal pro Inhaltsdigest als Datei
direkt im Cacheverzeichnis. Das gilt auch für `ilimodels.xml` und `ilisite.xml`.

Das frühere URL-Metadatenformat in `metadata-v1` und `metadata-v2` ist
abgelöst. Ein Online-Lauf baut die URL-Zuordnungen für die freie Offline-Suche
neu auf und ist nach dem Formatwechsel Voraussetzung für freie Offline-URL-Abfragen.
Bestehende Locks können ihre exakten Inhaltsbytes weiterhin direkt
über den Digest laden, wenn diese vorhanden sind. Das interne Cacheformat 3
ist unabhängig von Resolution-Lock V2. V2 ist das einzige unterstützte Lockformat.
Bei passender MD5 entfernt eine gültige `no-store`-Antwort den bisherigen
URL-Verweis. Bei abweichender MD5 bleibt der Verweis auch mit `no-store`
erhalten. Für den Anwendungscache gelten weiterhin die Identity-Kodierung,
die Content-Coding-Prüfung und die Aufbewahrung von Inhaltsobjekten.
`Vary` beeinflusst die Wiederverwendung nicht.
`FRESH_HIT` bezeichnet lokale Onlineverwendung. Die Diagnosekennung `ILI-RES-0013` bleibt reserviert.
Atomare Workspace-Revisionsprüfung und Gate bleiben erhalten; bereits während
der normalen Beschaffung erkannte widersprüchliche Inhalte bleiben Fehler.
Referenz: ili2c5.6.9, bf16026e83f2377153b2e818a4f3838f0a423722,
RepositoryAccess#getLocalFileLocation und IliManager#createConfig.

<a id="eingefrorene-vorbereitung-für-den-lsp-host"></a>
## Eingefrorene Vorbereitung für den LSP-Host

`RepositoryClosureService.resolveCaptured(Workspace owner, WorkspaceCapture initial,
WorkspaceConfiguration configuration, RepositoryResolveOptions options,
CancellationToken token)` ist der additive Hintergrundpfad. Alle Argumente sind
nullfrei. Capture und Konfiguration werden gemeinsam auf der Ownerqueue erfasst;
der Aufrufer muss sie derselben Workspaceinstanz zuordnen. Die Methode liest oder
mutiert `owner` nicht, sondern bindet nur das resultierende bedingte Update daran.
Sie verwendet exakt die bisherige Such-/Cache-/Digest-/Locklogik. Zwischenzeitliche
Änderungen können daher erst beim Apply erkannt werden: `Prepared` bedeutet
vollständig vorbereitet, nicht weiterhin aktuell. `PreparedRepositoryUpdate.apply`
bleibt der einzige atomare Commit mit Revision und vollem Konfigurationsfingerprint.
Der bisherige synchrone `resolve`-Einstieg bleibt erhalten und prüft zusätzlich
nach der Vorbereitung die aktuelle WorkspaceRevision.

Die begrenzte LSP-IO-Queue verarbeitet diese Werte ausserhalb der Ownerqueue.
Supersedierung und Shutdown brechen den Token ab; veraltete Ergebnisse werden
vor Apply/Veröffentlichung verworfen. `CapturedRepositoryResolutionTest` prüft
auch, dass der Hintergrundpfad keine einzige Live-Owner-Methode aufruft und ein
Dirtyupdate während blockierter Beschaffung den gesamten Apply zurückweist.

## Auswahl in einem einzelnen Index

`RepositoryIndex.select(name, schema, version)` verwendet dieselbe Auswahl wie
die JVM-Suche innerhalb eines Indexes. Der Aufrufer gibt die Sprachkennung
des Indexes (etwa `ili2_4`) ausdrücklich vor. Ohne Modellversion folgt die
Auswahl der ersten Vorgängerkette in Dokumentreihenfolge. Eine exakte Version
liefert alle unterschiedlichen Treffer in Dokumentreihenfolge. Mehrere
Treffer bedeuten Mehrdeutigkeit. Browse-only-Einträge bleiben ausgeschlossen.
Die Auswahl führt keine IO aus. Suchreihenfolge, Diagnostik und Abbruchbudgets
der Hostsuche bleiben beim Host. Die neue Methode erweitert die Java-SDK-API
kompatibel und benötigt keine Erhöhung der Vertragsversion.

Beispiel für die additive Java-SDK-Erweiterung zur Vertragsversion 0.23:

```java
var candidates = index.select("StandardSymbology", "ili2_4", Optional.of("2016-01-21"));
```
