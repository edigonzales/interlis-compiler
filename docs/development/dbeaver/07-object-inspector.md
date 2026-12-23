# 07 – Hierarchische Objektinspektion

Lies die [README](README.md) und `docs/usage/dbeaver.md`. Prüfe die
Inspektions-API aus 02, die bestehende View aus 03 und die reale
Zeilenauswahl aus 06. Ziel ist eine dockbare, aufklappbare Objektansicht.

## Umsetzung

1. Erweitere im Paket `inspector` die vorhandene View **INTERLIS Object
   Inspector**. Nutze einen JFace-`TreeViewer` mit den Spalten **Attribute**
   und **Value**. Zeige Klasse und Identität im Kopf. Einfache, grosszügige
   Gestaltung ohne verschachtelte Rahmen oder dekorative Trenner.
2. Folge der Auswahl des aktiven IQL-Rasters. Biete **Open in Object
   Inspector** zum Einblenden der View an. Lade das Objekt mit der
   Quellposition aus der zugehörigen Sitzung und seine Beziehungen in einem
   Hintergrundjob. Schütze die Ansicht gegen veraltete Ladeergebnisse.
3. Verwende die gemeinsame Hierarchie aus 02. Strukturen, LIST und BAG
   bleiben an ihrer Attributposition und lassen sich rekursiv per Maus
   und Tastatur öffnen und schliessen. Erhalte Reihenfolge, Typen und
   Wertzustände. Komplexe Werte wie in Swing darstellen. Keine JSON-Dumps.
   Expandieren bereits geladener Werte darf keinen Store-Zugriff auslösen.
4. Bei vorhandenem Wertpfad die Vorfahren aufklappen und den passenden
   Eintrag selektieren. Falls der Pfad keinem Eintrag entspricht, das
   richtige Objekt ohne irreführende Detailauswahl anzeigen. Rollen und
   Linkattribute bereits zeigen. Navigationsaktionen folgen in 08.
5. Bei fehlender Herkunft, Verbindungsverlust oder leerer Auswahl bisherigen
   Inhalt entfernen und einen passenden neutralen Hinweis anzeigen. Listener
   und Jobs beim Schliessen der View freigeben. Dokumentiere die Bedienung.

## Abnahme

- Plugin-Build aus der README ausführen und installieren. Bei A nach
  umgekehrter Sortierung i1 wählen. `details → owner` zeigt p1. Bei i2
  erscheint p404. Wiederholtes Auf- und Zuklappen lässt Nachbarwerte intakt.
- Prüfe mit B und dem Sammlungsfall aus 02 verschachtelte und wiederholte
  Werte. Vergleiche mit der Swing-Reihenfolge. Prüfe ein Resultat mit
  Wertpfad und eines ohne eindeutige Herkunft.
- Teste rasche Zeilenwechsel, Wechsel zwischen Verbindungen sowie Schliessen
  und erneutes Öffnen der View. Automatisiere Pfadzuordnung und das Verwerfen
  verspäteter Antworten. Die zuletzt gewählte Zeile bestimmt die Anzeige.

Fertig, wenn das installierte Plugin die Daten des richtigen Objekts
hierarchisch darstellt. Keine Verlaufsteuerung oder neue Fachlogik in 07.
