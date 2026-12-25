# INTERLIS Object Explorer für DBeaver CE

**Zielbild** — Eine lokale XTF-Lieferung als Verbindung öffnen, direkt IQL mit
modellabhängigen Vorschlägen schreiben, ein Ergebnis im DBeaver-Raster wählen,
verschachtelte Werte erkunden und über Assoziationen zum Zielobjekt und zurück
navigieren. Swing bleibt bis zu einer separaten Ablöseentscheidung funktionsfähig.

Der [ursprüngliche Gesamtauftrag](../dbeaver-prototype.md) dokumentiert die
Konzeption. Für Reihenfolge, Umfang und Abnahme gelten diese README und das
jeweilige Arbeitsblatt. Die acht Aufträge ergeben zusammen den Prototyp.

## Start in einer frischen OpenCode-Session

Kopiere diesen Prompt und ersetze den Dateinamen für die jeweilige Session.

```text
Lies AGENTS.md, docs/development/dbeaver/README.md und
docs/development/dbeaver/01-explorer-host.md.
Implementiere ausschliesslich den genannten Einzelauftrag im aktuellen Repo.
Prüfe seine Voraussetzungen am Code, führe die vorgesehenen Tests aus und
berichte den Stand gemäss README. Beende danach die Session ohne Commit.
```

| Session | Auftrag | Prüfbarer Zwischenstand |
| --- | --- | --- |
| 01 | [Explorer-Host](01-explorer-host.md) | Swing öffnet Lieferungen über den gemeinsamen Host. |
| 02 | [Inspektion im Core](02-inspector-core.md) | Swing nutzt die gemeinsam getestete Hierarchie. |
| 03 | [Plugin und Build](03-plugin-bootstrap.md) | Installiertes Bundle lädt DuckDB auch nach Neustart. |
| 04 | [Datenquelle](04-datasource.md) | Eine echte Lieferung erscheint im Navigator. |
| 05 | [IQL-Editor](05-iql-editor.md) | Der Editor ergänzt Attribute der gewählten Verbindung. |
| 06 | [Abfrage und Raster](06-query-results.md) | Typisierte Zeilen behalten beim Sortieren ihre Herkunft. |
| 07 | [Objektinspektor](07-object-inspector.md) | Zeilenauswahl öffnet eine aufklappbare Baumtabelle. |
| 08 | [Navigation und Abnahme](08-association-navigation.md) | Rollen, Referenzen und Verlauf funktionieren im installierten Plugin. |

In Reihenfolge abarbeiten. Nach jeder Abnahme Änderungen prüfen und separat
committen. Vor 04 und 07 jeweils einen unabhängigen Review in einer frischen
Session durchführen. Die Arbeitsblätter 03 und 06 enthalten den Review-Fokus.
Jede Session bezieht den tatsächlichen Stand aus Git, Quellcode, Tests und
der fortgeschriebenen Dokumentation. Kein früherer Chat ist erforderlich.

## Architektur und Zuständigkeiten

Genau zwei neue Gradle-Teilprojekte in `settings.gradle`, in 01 und 03.
Abhängigkeiten laufen von beiden Clients zum Host und zum Core, vom Host
zum Core und zu den vorhandenen Modell- und Beschaffungsdiensten.

| Projekt | Besitzt | Bleibt ausserhalb |
| --- | --- | --- |
| `interlis-explorer` | DuckDB-Store und Projektionen, IQL samt Completion, Ergebnistypen, Herkunft, Beziehungen und fachliche Inspektionshierarchie | Editorzustand, Widgets, Modellbeschaffung |
| `interlis-explorer-host` (neu) | Modellquellen, Repository-Richtlinie, Kompilierung, Transferplanung, XTF-Import und Lebensdauer einer Sitzung | Swing, Eclipse, Validierungsoberfläche |
| `interlis-explorer-gui` | Swing-Adapter, Aktionen, Anzeige, Verlauf und bisherige Einzelobjektprüfung | eigene Kopie der Import- und Traversierungsregeln |
| `interlis-dbeaver` (neu) | Ein OSGi-Bundle für Datenquelle, Navigator, Editor, Raster, Inspector, Jobs und UI-Zustand | Swing-Abhängigkeit, eigene IQL- oder INTERLIS-Semantik |

Direkt verwendete Abhängigkeiten in jedem Gradle-Projekt und seinen
JPMS-Deskriptoren deklarieren. Das Eclipse-Plugin verwendet OSGi-Metadaten.
Java-Pakete beginnen mit `guru.interlis`. Keine Änderungen am Speicherformat,
kein eigener JDBC-Treiber, keine native DuckDB-Extension, kein Fork.
Der Prototyp ist schreibgeschützt. SQL-Modus, Karte, Mehrfachinspektoren,
Datenbearbeitung und Validierung im Plugin bleiben späteren Aufträgen vorbehalten.

## Arbeitsregeln für jede Session

1. Lies [AGENTS.md](../../../AGENTS.md), [Architektur](../../architecture.md),
   [Explorer-Vertrag](../../contracts/explorer.md), [SDK](../../usage/explorer-sdk.md),
   [Build](../build.md) und [Tests](../testing.md). Prüfe `git status -sb`,
   `git diff --cached --stat` und die betroffenen Dateien. Fremde Änderungen
   erhalten. Bei fehlender Vorleistung den konkreten Befund melden und nur
   unabhängige Arbeiten im eigenen Auftrag fortsetzen.
2. Verwende Java 25 und den Gradle-Wrapper. Ergänze direkte JUnit-Tests und
   echte Fixtures. Verändere keine Assertions zur Umgehung von Regressionen.
   Pflege bei Vertragsänderungen Javadoc, Verbraucher, Tests und Dokumentation
   im selben Schritt. Begründe die [Versionsentscheidung](../release.md#vertragsversionen).
3. Ab 03 gegen DBeaver CE 26.2.4 arbeiten. Prüfe die tatsächlichen Bundles,
   Manifeste und Signaturen der Zielversion. Die genannten DBeaver-Typen sind
   Einstiegspunkte. Für Plugin-Aufgaben bezieht Gradle CE 26.2.4 automatisch
   und prüfsummengesichert nach `build/dbeaver-target/26.2.4/`; ein lokales
   Target kann über `-PdbeaverHome` oder `DBEAVER_HOME` vorgegeben werden.
   Verwende ausschliesslich eine isolierte Testinstallation mit eigenem
   Workspace unter `build/`. Die persönliche Installation dient nur als
   lesbares Target. Keine Veröffentlichung.
4. Ab 03 gelten folgende Aufrufe aus dem Repo-Root. Die in 03 erstellte
   [Benutzeranleitung](../../usage/) unter `docs/usage/dbeaver.md` beschreibt
   zusätzlich benötigte Werkzeuge, Installation und Neustart. Halte sie pro
   Session aktuell.

   ```sh
   ./gradlew :interlis-dbeaver:pluginTest :interlis-dbeaver:p2Repository
   ./gradlew :interlis-dbeaver:runTestInstance
   ```

   `:interlis-dbeaver:installTestInstance` installiert den aktuellen Build
   ohne Start in `build/dbeaver-test/`; `runTestInstance` installiert und
   startet die isolierte Testinstanz. Beide Aufgaben bauen das p2-Repository
   und ersetzen die App-Kopie frisch, während Workspace und Home erhalten
   bleiben.
5. Installiere für Desktop-Prüfungen den aktuellen Build mit
   `installTestInstance` oder `runTestInstance`. Stelle sicher, dass keine
   ältere Bundle-Version getestet wird. Falls Desktop-Zugriff fehlt, führe
   alle verfügbaren automatisierten Prüfungen aus und benenne die ausstehende
   manuelle Abnahme. Keine simulierten Erfolgsnachweise.
6. Schliesse mit geänderten Modulen, tatsächlich ausgeführten Befehlen und
   Ergebnissen, beobachtetem Verhalten, offenen Grenzen und verbleibenden
   Risiken für den Folgeauftrag. Keine automatischen Commits, keine
   Folgeaufträge und keine separaten Status- oder Testregistries.

## Gemeinsame Beispieldaten

Alle folgenden Dateien liegen unter [testdata/reference/iox/ili24](../../../testdata/reference/iox/ili24/).
Verwende die Originale unverändert und ohne Netzwerkzugriff.

- **A** — [RelationsDemo.ili](../../../testdata/reference/iox/ili24/RelationsDemo.ili)
  mit [relations-demo.xtf](../../../testdata/reference/iox/ili24/relations-demo.xtf).
  Zwei Items, ein Parent, verschachtelte Referenzen und zwei Assoziationsarten.
- **B** — [Reference24.ili](../../../testdata/reference/iox/ili24/Reference24.ili)
  mit [structures-and-link.xtf](../../../testdata/reference/iox/ili24/structures-and-link.xtf).
  Zweites Modell für Struktur- und Isolationstests.
- **C** — Lokale XTF-2.3-FULL-Lieferung mit passendem Modell. In 01 ein
  geeignetes Paar im Repo auswählen oder ergänzen und die genauen Pfade im
  [Explorer-SDK](../../usage/explorer-sdk.md) festhalten.

Gemeinsame [IQL](../../usage/iql.md)-Abfrage für A ab 05:

```sql
SELECT TID(i) AS id, i->title
FROM Item i
ORDER BY i->title
```
