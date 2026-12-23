# INTERLIS Object Explorer für DBeaver CE – ursprüngliches Gesamtkonzept

> Für OpenCode gelten die [acht Einzelaufträge](dbeaver/README.md).
> Dieses Dokument erläutert den ursprünglichen Entwurf. Die neue Aufteilung
> ersetzt die frühere Etappenfolge. Pro Session nur einen Einzelauftrag ausführen.

Implementiere in diesem Repository einen installierbaren, schreibgeschützten
Prototyp für DBeaver Community Edition. Liefere funktionierenden Code, Tests,
ein lokal erzeugbares p2-Repository und eine kurze Benutzeranleitung. Arbeite
die Etappen selbständig ab. Ein Entwurf oder ein isolierter Editor reicht als
Ergebnis nicht aus.

**Abnahmeziel** — Ich installiere das Plugin in DBeaver, öffne eine lokale
XTF-Datei, schreibe direkt IQL mit modellabhängiger Autovervollständigung,
wähle eine Ergebniszeile, klappe Strukturen auf und navigiere über Rollen zu
anderen Objekten und zurück. Die Abfrage und ihr Resultat bleiben stehen.

## 1. Vor dem ersten Edit

- Lies [AGENTS.md](../../AGENTS.md), [Architektur](../architecture.md),
  [Explorer-Vertrag](../contracts/explorer.md), [Explorer-SDK](../usage/explorer-sdk.md),
  [IQL](../usage/iql.md), [Build](build.md) und [Tests](testing.md).
  Prüfe Branch, Index und Arbeitsbaum. Erhalte fremde Änderungen.
- Lies zuerst die bestehenden Swing-Tests in `ExplorerTest` und
  `QueryCompletionTest`. Nutze sie als fachliche Referenz. Produktionscode,
  API-Namen und Javadoc auf Englisch.
- Entwickle gegen DBeaver CE **26.2.4** und Java **25**. Auf dem Ausgangsrechner
  liegen die Bundles unter `/Applications/DBeaver.app/Contents/Eclipse/plugins`.
  Prüfe die realen Manifeste, Extension Points und Methodensignaturen dieser
  Version mit `jar`, `javap` und bei Bedarf dem passenden DBeaver-Quellstand.
  Die unten genannten DBeaver-Typen sind Einstiegspunkte. Die vollständige
  Integration wurde noch nicht erprobt.
- Arbeite mit einer separaten DBeaver-Testinstallation und einem isolierten
  Workspace unter `build/`. Die persönliche Installation, Verbindungen,
  Einstellungen und Daten bleiben unangetastet. Keine Veröffentlichung.

## 2. Verbindliche Repo-Aufteilung

Behalte das bestehende Gradle-Multiprojekt. Ergänze in `settings.gradle`
genau zwei Teilprojekte. Kein separates Repository und kein zweiter Buildbaum.

| Teilprojekt | Aufgabe und Grenze |
| --- | --- |
| `interlis-explorer` (bestehend) | Gemeinsamer Explorer-Kern. DuckDB-Store, Projektionen, Transferplan-basierte Abfragen, IQL-Syntax, Bindung, Completion, Ergebnistypen, Herkunft und Beziehungsauflösung. Keine Kenntnis von DBeaver, Swing, Modellbeschaffung oder Editorzustand. |
| `interlis-explorer-host` (neu) | Gemeinsamer Java-Host für Modellquellen, Kompilierung, Reader-Wahl, Import, temporären Store und Datensatzlebenszyklus. Keine UI- oder Eclipse-Abhängigkeit. |
| `interlis-explorer-gui` (bestehend) | Swing-Anwendung als weiterhin lauffähiger Verbraucher von Host und Kern. Swing-Widgets, Darstellung, Aktionen, Verlauf und Einzelobjektprüfung bleiben hier. |
| `interlis-dbeaver` (neu) | Ein Eclipse/OSGi-Plugin für Datenquelle, Navigator, IQL-Editor, DBeaver-Raster, Inspector, Jobs, Auswahl und Verlauf. Hängt von Host und Kern ab, niemals vom Swing-Projekt. |

Abhängigkeitsrichtung, jeweils vom Verbraucher zur benutzten Komponente:

```text
interlis-explorer-gui ──┬──> interlis-explorer-host ──> interlis-explorer
interlis-dbeaver ───────┘              │
                                       └──> compiler, workspace, repository, xtf
```

Beide Oberflächen deklarieren zusätzlich ihre direkt verwendeten Module.
Der Host und der Kern verwenden die vorhandenen Modell- und Transfertypen.

### Gemeinsame fachliche Inspektion im Kern

- Extrahiere aus `InspectorTableModel` die Regeln für Attribute, verschachtelte
  Werte, Sammlungen, Referenzen und Assoziationen. Ergänze im bestehenden
  Paket `guru.interlis.explorer` eine kleine UI-unabhängige Inspektions-API.
  Verwende `StoredObject`, `TransferPlan`, `TransferValue` und
  `ObjectRelationships`. Keine zweite Repräsentation des Transfermodells.
- Stelle geordnete, unveränderliche Einträge mit stabilem fachlichem Pfad,
  Bezeichnung, typisiertem Wert bzw. Rolleninformation, optionaler eindeutiger
  Zielposition und bei Bedarf ermittelbaren Kindern bereit. Unterscheide
  gleichartige Linkvorkommen. Kinder nur aus bereits geladenen Daten ableiten.
  Keine Widgets, HTML-Links, Einrückungen, übersetzten Labels oder Expand-Zustände
  im Kern. Nutze die bestehende Beziehungsauflösung und zeige deren Begrenzung an.
- Lass Swing und DBeaver dieselbe fachliche Traversierung verwenden.
  `InspectorTableModel` bleibt der flache Swing-Adapter. Entferne ersetzte
  Logik. Bestehende öffentliche Explorer-APIs und Speicherformat beibehalten.

### Gemeinsamer Host

- Neues JPMS-Modul und Paket `guru.interlis.explorer.host` unter
  `interlis-explorer-host/src/main/java`, eigener `build.gradle` und Tests
  unter `src/test/java`. Deklariere direkte Gradle- und JPMS-Abhängigkeiten.
- Ziehe die UI-freien Teile von `ExplorerModels` und `ExplorerDataset` aus
  der Swing-GUI hierhin. Eine `AutoCloseable`-Sitzung besitzt genau einen
  Transferplan, Store und temporäres Verzeichnis. Der Aufrufer übergibt
  XTF-Pfad, Modellquellen, Beschaffungsrichtlinie und Abbruchsignal.
  Behalte die für Swing benötigte Modellinformation für dessen Prüfplanung.
  Validator und JTS für die Einzelobjektprüfung bleiben beim Swing-Verbraucher.
- Teile Modellauflösung und Import zwischen beiden Clients. Erhalte
  bestehende Swing-Vorgaben, Diagnosen, ursprünglichen Basketkontext und
  asynchrone Validierung. Trenne UI-spezifische Textaufbereitung und
  Linkpositionen von der fachlichen Zielauflösung.

### DBeaver-Plugin

Lege alle DBeaver-spezifischen Dateien in diesem Projekt ab:

```text
interlis-dbeaver/
  build.gradle
  META-INF/MANIFEST.MF
  plugin.xml
  feature/feature.xml
  src/main/java/guru/interlis/dbeaver/
    datasource/     Verbindung, Konfiguration, Sitzung und Navigator
    editor/         .iql, Content Assist und Ausführung
    result/         Cursor-Adapter, Ergebnisraster und Objektherkunft
    inspector/      TreeViewer, Auswahl und Navigationsverlauf
  src/test/java/    gezielte Adaptertests
```

Bundle-ID `guru.interlis.dbeaver`. Verwende OSGi-Metadaten für das Plugin,
keinen künstlichen JPMS-Deskriptor für die Eclipse-Plattform. Die regulären
Java-Module behalten ihre JPMS-Grenzen. Kapsle versionsabhängige DBeaver-APIs
im Plugin. Keine Eclipse-Abhängigkeiten im restlichen Repository.

## 3. Umsetzung in dieser Reihenfolge

### Etappe A – Technisches Risiko zuerst prüfen

Baue zuerst einen kleinen durchgängigen Versuch mit dem vorhandenen
Explorer-SDK und der lokalen Fixture aus Abschnitt 5. Registriere das Bundle,
öffne im DBeaver-Prozess einen echten DuckDB-Store und zeige eine echte
IQL-Abfrage im DBeaver-`ResultSetViewer`. Prüfe OSGi-Klassenauflösung,
DuckDB-Nativbibliothek, JDBC-Treiberzugriff und Zugriff auf die gewählte
Ergebniszeile. Starte die Installation erneut und öffne den Store nochmals.

Erst danach die gemeinsame Host- und Inspektionslogik herauslösen. Falls die
Integration scheitert, grenze die Ursache mit einem realen Startversuch ein.
Behebe sie innerhalb der Plugin-Grenze. Dokumentiere verbleibende Blocker mit
Fehlermeldung und Reproduktionsschritten. Ersetze das DBeaver-Raster nicht
stillschweigend durch eine eigene Tabelle. Entferne temporäre Testbefehle,
fest verdrahtete Fixtures und doppelte Importpfade vor Abschluss.

### Etappe B – XTF als DBeaver-Verbindung

- Registriere **INTERLIS** als eigenen Datenquellentyp. Prüfe dazu
  `DBPDataSourceProvider` und die vorhandenen DBeaver-Erweiterungspunkte.
  Der Verbindungsdialog bietet XTF-Dateiauswahl, lokale ILI-Dateien bzw.
  Modellverzeichnisse und konfigurierbare Repositories. Die lokale Demo
  funktioniert vollständig offline. Speichere die Konfiguration pro Verbindung.
- Beim Verbinden XTF-Version und Modellnamen mit den vorhandenen Codecs
  ermitteln. Der heutige Swing-Einstieg verwendet `Xtf24Reader.readModelNames`.
  Prüfe den 2.3-Pfad gesondert und ergänze fehlende Header-Unterstützung
  beim XTF-Codec. Kein XML-Parser im Plugin.
- Unterstütze FULL-Lieferungen in XTF 2.3 und 2.4 mit den passenden Readern.
  Für 2.4 das heutige Profil `DMAV_1_1` erhalten. Über das Compiler-Gate zum
  Transferplan und mit `ImportMode.INSPECT` importieren. Darstellungsfehler
  sichtbar erhalten. Keine automatische fachliche Validierung.
- Im Database Navigator Modelle, Topics, Klassen mit Objektzahlen sowie
  effektive Attribute und Rollen zeigen. Keine internen DuckDB-Tabellen.
  Eine Aktion auf der Klasse öffnet einen IQL-Editor mit passender Abfrage
  und eindeutig qualifiziertem Klassennamen.
- Pro Verbindung eine eigene Sitzung. Bei erneutem Verbinden frisch
  importieren. Bei Fehler, Abbruch und Trennen Ressourcen vollständig
  schliessen und temporäre Daten entfernen.

### Etappe C – IQL schreiben und ausführen

- Eigener speicherbarer JFace-Texteditor für `.iql` mit sichtbarer
  Verbindungszuordnung. Aktion **New IQL Script** am Navigator. Direktes
  IQL ohne SQL-Wrapper oder Umschreiben durch den SQL-Editor.
- Syntaxfarben für Schlüsselwörter, Zeichenketten und Zahlen. Content Assist
  über `Iql.complete(plan, text, caret)` bzw. `ExplorerQueries.completeIql`.
  Ctrl+Space und automatische Vorschläge nach `->`. Beschreibung und
  Ersetzungsbereich aus dem Kern übernehmen. Keine zweite Grammatik,
  Schlüsselwort-Completion als Ersatz oder eigene Modellauflösung.
- Ctrl+Enter bzw. das Plattformäquivalent führt die Auswahl oder sonst den
  gesamten Text aus. Fehlerbereiche auf das gesamte Dokument zurückrechnen.
  Vorschläge und Diagnosen nur für die aktuelle Dokumentrevision übernehmen.
- Verwende `DuckDbStore.query` und `QueryCursor` für typisierte Resultate.
  `ExplorerQueries.Result.rows()` enthält bereits formatierte Texte.
  Übernimm Spalten, Typen, NULL-Zustände und Herkunft vor dem Schliessen des
  Cursors. Nutze die bestehenden Vorschaugrenzen und kennzeichne Kürzungen.
- Integriere das schreibgeschützte DBeaver-Raster unter dem Editor.
  Binde `occurrence()` aus dem Cursor an die jeweilige Ergebniszeile und
  Sitzung. Sortieren und Filtern dürfen diese Zuordnung nicht verändern.
  Keine Rekonstruktion über sichtbare Zeilennummer, TID-Text oder Zellwerte.
  Fehlt eindeutige Herkunft, zeige einen neutralen Hinweis und deaktiviere
  die Navigation. Keine alte Objektzuordnung stehen lassen.

### Etappe D – Hierarchischer Inspector und Navigation

- Dockbare Eclipse-View **INTERLIS Object Inspector** mit JFace
  `TreeViewer` und zwei Spalten **Attribute** und **Value**. Ruhige
  Darstellung mit wenigen Bedienelementen. Zeige Klasse und Identität im Kopf.
  Die Auswahl im aktiven Ergebnisraster öffnet das zugehörige Objekt.
- Strukturen, LIST und BAG an der jeweiligen Attributposition rekursiv
  auf- und zuklappen. Effektive Modellreihenfolge und Reihenfolge der
  gespeicherten Vorkommen erhalten. Bei vorliegendem Wertpfad den zugehörigen
  Eintrag aufklappen und auswählen. Komplexe Werte wie im Swing-Inspector
  behandeln. Keine JSON-Dumps als Ersatz für die Hierarchie.
- Eingebettete und eigenständige Assoziationen mit allen effektiven Rollen
  und eigenen Linkattributen anzeigen. Eindeutige Referenzen und Rollen per
  Klick oder Enter öffnen. Fehlende und mehrdeutige Ziele erkennbar, aber
  ohne Sprung anbieten. Referenzen nicht rekursiv als Kinder expandieren.
- **Back** und **Forward** speichern je Besuch Sitzung, Objektposition,
  expandierte Pfade und Auswahl. Bei einem neuen Sprung den Vorwärtszweig
  verwerfen. Navigation ändert weder Skript noch Ergebnis. Ein blosses
  Fokusereignis darf den Inspector nicht zum Ausgangsobjekt zurücksetzen.
  Verlauf bei Verbindungswechsel oder Trennen zurücksetzen.
- Import, Kompilierung, Abfragen und Store-Zugriffe über abbrechbare Eclipse
  Jobs ausserhalb des SWT-Threads ausführen. Pro Sitzung Store-Zugriffe
  koordinieren. Beim Wechsel Ergebnisse alter Jobs anhand Sitzung und
  Anforderung verwerfen. Keine Zugriffe auf geschlossene Widgets oder Stores.

## 4. Build und lokale Installation

- Nutze Gradle-Wrapper und Java 25. Das Root-Build bindet Java-Teilprojekte
  automatisch an `check`. Verwende für das Plugin das Gradle-`base`-Plugin
  und explizite, nur bei Bedarf ausgeführte Aufgaben für die Target-Plattform.
  Der normale JVM-Check und die Konfiguration anderer Tasks müssen ohne
  DBeaver, SWT, Desktop und lokale Projektartefakte funktionieren.
- Stelle `-PdbeaverHome` für das Verzeichnis mit `plugins/` bereit.
  Prüfe Version und benötigte Bundles erst bei Plugin-Aufgaben. Verwende die
  Plattform als Compile-Abhängigkeit. Verpacke die benötigten eigenen JARs
  und privaten Laufzeitabhängigkeiten aus Gradle im Bundle über
  `Bundle-ClassPath`. Keine Kopien der DBeaver-/Eclipse-Plattform ausliefern.
  Prüfe native DuckDB-Ladung im installierten Bundle.
- Erzeuge mit dem Eclipse-p2-Publisher ein lokales, installierbares Feature
  unter `interlis-dbeaver/build/repository/`. Dokumentiere die benötigte
  Publisher-Laufzeit und deren reproduzierbare Beschaffung, falls sie in
  DBeaver fehlt. Keine eingecheckten Binärdateien oder absoluten Rechnerpfade.
- Stelle diese Aufrufe bereit und führe sie aus. Das Beispiel verwendet den
  lokalen macOS-Pfad. Dokumentiere nötige zusätzliche Tool-Parameter.

```sh
./gradlew :interlis-explorer:test :interlis-explorer-host:test :interlis-explorer-gui:test

./gradlew -PdbeaverHome=/Applications/DBeaver.app/Contents/Eclipse \
  :interlis-dbeaver:pluginTest :interlis-dbeaver:p2Repository
```

## 5. Abnahme mit echten Daten

Verwende [RelationsDemo.ili](../../testdata/reference/iox/ili24/RelationsDemo.ili)
und [relations-demo.xtf](../../testdata/reference/iox/ili24/relations-demo.xtf).
Installiere das gebaute Feature in einer frischen CE-Testinstallation über
**Help → Install New Software → Add → Local** oder den p2-Director. Starte
DBeaver und prüfe den folgenden Ablauf im installierten Plugin.

1. Lokale XTF und ILI auswählen. Der Navigator zeigt unter
   `RelationsDemo.Data` zwei `Item`-Objekte und ein `Parent`-Objekt.
2. Im folgenden Skript `title` hinter `i->` vorübergehend löschen.
   Die Completion am Pfeil muss mindestens `title` und `details` aus
   `Item` anbieten. Durch Übernahme von `title` bleibt die FROM-Klausel intakt.

   ```sql
   SELECT TID(i) AS id, i->title
   FROM Item i
   ORDER BY i->title
   ```

3. Beide Zeilen anzeigen, Sortierung umkehren und `i1` auswählen.
   `details → owner` aufklappen. Ziel `p1` öffnen. Titel **Parent** prüfen.
4. Bei `p1` die eingebettete Assoziation `Link` mit `parent=p1`,
   `items=i1`, `note=linked` sowie die eigenständige Assoziation `Review`
   mit `subject=i1`, `reviewer=p1`, `remark=reviewed` prüfen. Über beide
   Assoziationen zu `i1` springen. Zurück/Vorwärts und Aufklappzustand prüfen.
5. Bei `i2` bleibt `details → owner` mit `p404` sichtbar und ohne Sprung.
   Ein Aggregat ohne Objektherkunft darf kein vorheriges Objekt öffnen.
6. Mit [Reference24.ili](../../testdata/reference/iox/ili24/Reference24.ili)
   und [structures-and-link.xtf](../../testdata/reference/iox/ili24/structures-and-link.xtf)
   eine zweite Verbindung öffnen. Sitzungswechsel und verschachtelte Werte
   prüfen. Ergänze einen echten lokalen 2.3-FULL-Fall und einen LIST-/BAG-Fall,
   sofern die verwendeten Fixtures diese Fälle nicht abdecken.

Automatisiere fachliche Fälle mit JUnit im jeweils zuständigen Modul.
Prüfe zusätzlich fehlende Modelle, Abbruch, Aufräumen bei Fehlimport,
veraltete Ergebnisse, mehrdeutige Ziele und wiederholte Linkvorkommen.
Teste im Plugin insbesondere Ersetzungsbereiche, sortierte Zeilenzuordnung
und Verlauf. Bestehende Swing-Regressionen erhalten. Keine Testregistries.

## 6. Abschluss und Grenzen

- Aktualisiere [Architektur](../architecture.md), [Explorer-Vertrag](../contracts/explorer.md)
  und [Doku-Index](../README.md). Schreibe `docs/usage/dbeaver.md` mit
  Voraussetzungen, Build, Installation, Demo, Bedienung und bekannten Grenzen.
  Dokumentiere neue öffentliche APIs und begründe die Vertragsversionsentscheidung
  gemäss [Freigabeprüfung](release.md#vertragsversionen).
- Berichte die geänderten Module, den Pfad zum p2-Repository, die tatsächlich
  ausgeführten Befehle, deren Ergebnisse und den beobachteten Desktop-Ablauf.
  Trenne automatisierte Tests, manuelle Prüfung und offene Punkte. Ein gebautes
  Bundle allein belegt noch keine erfolgreiche Installation oder Navigation.
- Ausserhalb dieses Auftrags bleiben die Entfernung der Swing-GUI, ein eigener
  JDBC-Treiber, eine native DuckDB-Extension, ein DBeaver-Fork, SQL-Modus,
  Datenbearbeitung, Kartenansicht, Validierung im Plugin, mehrere angeheftete
  Inspectors und öffentliche Distribution.
