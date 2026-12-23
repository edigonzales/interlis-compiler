# 05 – IQL-Editor mit modellbasierter Autovervollständigung

Lies die [README](README.md), `docs/usage/dbeaver.md` und die
[IQL-Sprachreferenz](../../usage/iql.md). Voraussetzung ist die funktionierende
Datenquelle aus 04. Ziel ist ein speicherbarer Editor, der die Sprache und das
Modell der aktiven Verbindung kennt.

## Umsetzung

1. Registriere einen eigenen JFace-basierten Eclipse-Texteditor für `.iql`
   im Plugin-Paket `editor`. Unterstütze Erstellen, Ändern, Speichern und
   Wiederöffnen über die Eclipse-Dokumentverwaltung. Zeige die aktive
   INTERLIS-Verbindung an und ermögliche eine eindeutige Auswahl beim Öffnen.
2. Biete **New IQL Script** am Navigator an. Bei Aufruf auf einer Klasse
   erzeuge eine gültige Abfrage mit vollständig qualifiziertem Klassennamen.
   Verwende die Sprache aus dem Core ohne SQL-Wrapper oder SQL-Umschreibung.
3. Färbe Schlüsselwörter, Zahlen und Zeichenketten passend zum aktiven
   Theme ein. Nutze vorhandene IQL-Informationen. Keine eigene Grammatik
   oder parallele Modellauflösung.
4. Verwende `Iql.complete(plan, text, caret)` oder
   `ExplorerQueries.completeIql`. Übernimm Beschreibung und Ersetzungsbereich
   direkt in die JFace-Vorschläge. Unterstütze Ctrl+Space und automatisches
   Öffnen nach `->`. Beachte die bestehenden Tests in `QueryCompletionTest`.
5. Binde Ergebnisse an Dokumentrevision, Cursorposition und Sitzung.
   Verwirf alte Vorschläge nach Änderungen. Beim Trennen bleibt der Text
   editierbar. Veraltete Modellvorschläge verschwinden. Keine erneute
   Kompilierung des Modells bei jedem Tastendruck.
6. Ergänze die Anleitung um Skripterstellung, Zuordnung und Tastenkürzel.

## Abnahme

- Führe den Plugin-Build aus der README aus und teste die installierte Version.
  Öffne A und die Beispielabfrage. Entferne nur `title` hinter `i->`.
  Vorschläge enthalten `title` und `details`. Übernahme von `title` erhält
  FROM und ORDER BY. Teste auch das Ersetzen eines Teilworts.
- Prüfe manuelle und automatische Completion, Speichern und Wiederöffnen.
  Wechsle zu B. Vorschläge müssen jetzt dessen Transferplan entsprechen.
- Automatisiere die Abbildung der Ersetzungsbereiche und veraltete Antworten.
  Prüfe mindestens einen Pfad in einer verschachtelten Struktur.

Fertig, wenn ein Anwender ohne SQL-Editor IQL schreiben und ergänzen kann.
Keine Ausführung, kein Raster und keine vorgetäuschten Resultate in 05.
