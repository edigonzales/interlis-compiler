# 06 – IQL ausführen und typisierte Ergebnisse in DBeaver anzeigen

Lies die [README](README.md), `docs/usage/dbeaver.md` und das
[Explorer-SDK](../../usage/explorer-sdk.md). Prüfe die Verbindung aus 04
und den Editor aus 05. Kernziel ist eine echte, sortierbare DBeaver-
Ergebnisanzeige mit verlässlicher Zuordnung zum ursprünglichen Objekt.

## Umsetzung

1. Prüfe in der installierten CE-Version `ResultSetViewer`,
   `IResultSetContainer`, `DBSDataContainer`, `DBCResultSet` und die
   tatsächlichen Auswahl- und Sortierschnittstellen. Implementiere im
   Plugin-Paket `result` den kleinsten passenden Adapter. Bette das native
   schreibgeschützte DBeaver-Raster unter dem IQL-Editor ein. Keine eigene
   SWT-Ersatztabelle. Prüfe die Anbindung zuerst mit einer echten Abfrage.
2. Binde die Ausführung an den Editorbefehl Ctrl+Enter bzw. das Plattform-
   äquivalent. Führe die Auswahl oder, wenn leer, den gesamten Text aus.
   Unterbinde SQL-Umschreibung. Rechne Fehlerbereiche einer Auswahl auf
   Dokumentpositionen zurück und zeige die Originaldiagnose am richtigen Ort.
3. Nutze `DuckDbStore.query` mit `QueryCursor` in einem abbrechbaren Job.
   Beachte die Vorschaugrenzen des Explorers. Übernimm Spaltentypen, Werte,
   NULL-Zustände, Zeilenherkunft und verfügbare Zellherkunft vor dem Schliessen.
   `ExplorerQueries.Result.rows()` enthält bereits formatierte Strings.
   Nutze es nicht als typisierte Datenquelle. Kennzeichne abgeschnittene
   Resultate. Schliesse Cursor auch bei Abbruch und Fehler.
4. Verknüpfe die ausgewählte Ergebniszeile mit der erzeugenden Sitzung und
   ihrer optionalen `QueryCursor.occurrence()`. Bewahre `sourcePosition` und
   `valuePath`. Halte Zellherkunft getrennt. Bindung an die echte Zeilenidentität
   muss Sortierung, Filterung und gleich aussehende Datensätze überstehen.
   Keine Ableitung über sichtbare Indizes, angezeigte Werte oder TID-Text.
5. Stelle für 07 eine plugininterne Auswahlbenachrichtigung bereit, auch
   für leere Auswahl und fehlende Herkunft. Verwerfe Ergebnisse nach
   Verbindungs-, Dokument- oder Abfragewechsel. Aktualisiere keine geschlossenen
   Widgets. Dokumentiere Ausführung, Grenzen und Abbruch in der Anleitung.

## Abnahme und Review

- Führe den Plugin-Build aus der README aus. Installiere und teste A mit
  der gemeinsamen Abfrage. Beide Items erscheinen. Prüfe über den Adapter
  nach umgekehrter Sortierung und Filterung, dass die Position per
  `store.objectAt(...)` zum richtigen Item führt. Ein automatisierter
  Integrationstest oder eine gezielte Debugger-Prüfung genügt dafür.
- Teste zwei gleich dargestellte Zeilen verschiedener Objekte, ein Aggregat
  ohne eindeutige Herkunft, NULL, Zahlen, fehlerhafte Teilabfrage mit
  Dokumentoffset, Abbruch und erneute Ausführung. Prüfe Typen im Adapter.
- Falls die native Integration scheitert, dokumentiere die konkrete
  Schnittstelle, Fehlermeldung und Reproduktion. Markiere 06 als offen.

**Unabhängiger Review vor 07** — Prüfe am abgenommenen Commit besonders die
Identität nach Sortierung und Filterung, verlorene Typen, leere Herkunft und
Ressourcenfreigabe. Nutze eigene Gegenproben und dokumentiere offene Grenzen.
Die eigentliche Objektansicht gehört zu 07.
