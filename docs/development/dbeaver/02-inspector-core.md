# 02 – Fachliche Objektinspektion im Explorer-Core

Lies die [README](README.md). Voraussetzung ist der in 01 eingeführte Host.
Öffne A über dessen API. Ziel ist dieselbe fachliche Hierarchie für beliebige
Clients. Swing bleibt der erste produktive Verbraucher.

## Umsetzung

1. Lies `InspectorTableModel`, `InspectorRelationships`, die Navigation in
   `ExplorerFrame`, `ObjectRelationships` und die Assertions in `ExplorerTest`.
   Identifiziere, welche Regeln bisher nur im Swing-Tabellenmodell leben.
2. Ergänze im bestehenden Paket `guru.interlis.explorer` eine kleine öffentliche
   Inspektions-API auf Basis von `StoredObject`, `TransferPlan`,
   `TransferValue` und den geladenen Beziehungen aus `DuckDbStore.relationships`.
   Verwende die vorhandenen Typen und Auflösungsregeln. Kein neues Teilprojekt.
3. Liefere unveränderliche geordnete Einträge mit stabilem fachlichem Pfad,
   Bezeichnung, typisiertem Wert bzw. Rolle, optionaler eindeutiger
   Zielposition und bei Bedarf berechenbaren Kindern. Unterscheide wiederholte
   Elemente und einzelne Linkvorkommen. Pfade müssen bei erneutem Laden
   desselben Objekts in derselben Sitzung stabil bleiben. Dokumentiere die
   Zuordnung zu `Occurrence.valuePath()` für die spätere Auswahl.
4. Erhalte effektive Attributreihenfolge, verschachtelte Strukturen, LIST,
   BAG, explizit undefinierte und fehlerhafte Werte. Zeige eingebettete und
   eigenständige Links einschliesslich Rollen, Linkattributen und vorhandener
   Begrenzungsinformation. Folge Referenzen ausschliesslich auf Benutzeraktion.
   Kinderbildung darf weder Store-Zugriff noch rekursive Zielauflösung auslösen.
5. Reduziere das Swing-Modell auf Darstellung, sichtbare Zeilen, Aufklappen
   und Auswahl. Verlauf, Einrückungen und übersetzte Texte bleiben bei Swing.
   Entferne ersetzte fachliche Traversierung. Dokumentiere die API im SDK und
   im Explorer-Vertrag.

## Abnahme

- Prüfe A ohne Swing. Bei i1 führt `details → owner` zu p1, bei i2 ist p404
  sichtbar und ohne Ziel. Bei p1 haben Link und Review je eigene Rollen und
  Attribute. Prüfe die exakten Werte aus der XTF-Datei und die Zielpositionen.
- Prüfe zusätzlich verschachtelte und wiederholte Werte, unterschiedliche
  Pfade gleicher Werte, mehrere Links zwischen denselben Teilnehmern,
  mehrdeutige Verweise und begrenzte Beziehungslisten. Nutze bestehende
  Fixtures oder ergänze kleine passende ILI-/XTF-Dateien.
- Führe `./gradlew :interlis-explorer:test :interlis-explorer-gui:test` aus.
  Swing muss weiterhin aufklappen und navigieren können.

Fertig, wenn der Core die Hierarchie ohne GUI liefert und Swing dieselben
Regeln nutzt. Kein Eclipse-Code, kein Umbau der IQL-Sprache oder Persistenz.
