# 04 – XTF-Verbindung und Database Navigator

Lies die [README](README.md) und `docs/usage/dbeaver.md`. Voraussetzung sind
der gemeinsame Host und das installierbare Bundle aus 03. Ziel ist eine
dauerhaft konfigurierbare DBeaver-Verbindung mit einer temporären Lieferung.

## Umsetzung

1. Untersuche `DBPDataSourceProvider`, vorhandene CE-Provider und die
   Extension Points der Target-Version. Registriere **INTERLIS** als eigenen
   schreibgeschützten Verbindungstyp. Isoliere alle Integrationsklassen
   im Plugin-Paket `datasource`.
2. Implementiere einen Verbindungsdialog für eine lokale XTF-Datei,
   ILI-Dateien bzw. Modellverzeichnisse und konfigurierbare Repositories.
   Verwende die Host-Beschaffungsrichtlinie. Speichere die Konfiguration je
   Verbindung über DBeaver. Lokale Dateien müssen offline genügen.
3. Öffne mit der Host-API aus 01 im Hintergrund eine Sitzung je Verbindung.
   Übergib den Abbruch des DBeaver-Fortschrittsmonitors. Melde Modellfehler,
   fehlende Eingaben, Importfehler und Abbruch unterscheidbar. Veröffentliche
   die Sitzung erst nach vollständigem Erfolg. Entferne die Übergangsaktion
   aus 03. Der Inspector zeigt vorerst einen neutralen Leerzustand.
4. Liefere im Database Navigator Modelle, Topics, Klassen mit Objektzahlen,
   effektive Attribute und Rollen in Modellreihenfolge. Nutze Plan und Store.
   Vermeide blockierende Store-Zugriffe aus UI-Callbacks. Interne DuckDB-
   Tabellen bleiben verborgen.
5. Ermögliche späteren Plugin-Teilen die eindeutige Zuordnung von Verbindung
   und aktueller Sitzung. Koordiniere Store-Zugriffe je Sitzung. Beim Trennen
   laufende Arbeiten abbrechen, späte Ergebnisse verwerfen und die Sitzung
   nach Ende der Zugriffe schliessen. Bei Reconnect frisch importieren.
   Keine globale Singleton-Sitzung.
6. Dokumentiere Offline-Einrichtung, Modellquellen und Verbindungslebenszyklus.

## Abnahme

- Plugin-Build und Installation gemäss README. A zeigt unter
  `RelationsDemo.Data` zwei Items und einen Parent sowie die korrekten Slots.
  Prüfe C mit dem in 01 dokumentierten 2.3-Paar.
- Öffne B parallel zu A. Trenne A und prüfe, dass B weiterhin funktioniert.
  Nach Neustart bleibt die Konfiguration erhalten. Der Store entsteht neu.
- Teste Abbruch, fehlendes Modell und Trennen während des Öffnens. Keine
  verwaisten Stores oder nachträglich sichtbaren alten Navigatorinhalte.
  Automatisiere insbesondere Konfigurationszuordnung und Sitzungswechsel.

Fertig, wenn der Navigator die lokale Lieferung über eine echte Verbindung
zeigt. Editoraktionen, Ergebnisraster und Objektanzeige folgen separat.
