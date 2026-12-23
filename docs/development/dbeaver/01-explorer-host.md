# 01 – Gemeinsamen Explorer-Host extrahieren

Lies die [README](README.md) und setze nur 01 um. Ausgangspunkt ist der
vorhandene Swing-Explorer. Ziel ist eine ohne Desktop nutzbare Importsitzung,
die Swing selbst verwendet. DBeaver wird für diesen Auftrag nicht benötigt.

## Umsetzung

1. Prüfe `ExplorerModels`, `ExplorerDataset`, deren Aufrufer in `ExplorerFrame`
   und die bisherigen Tests in `ExplorerTest`. Trenne Beschaffung, Öffnen und
   Freigabe von Anzeige und Validierungsplanung.
2. Ergänze `interlis-explorer-host` in `settings.gradle`. Erstelle
   `build.gradle`, JPMS-Modul und Paket `guru.interlis.explorer.host` im
   üblichen Java-Quellbaum. Nutze die bestehenden Root-Konventionen.
   Deklariere die tatsächlich benötigten Abhängigkeiten zu model, compiler,
   workspace, repository, transfer, xtf und explorer. Kein java.desktop.
3. Verschiebe die UI-freie Modellauflösung und den Import in den Host.
   Eingaben sind XTF-Pfad, lokale Modellquellen, konfigurierte Repositories,
   Beschaffungsrichtlinie, bestehende Spatial-Option und Abbruchsignal.
   Eine schliessbare Sitzung besitzt den zugehörigen Plan, Store und das
   temporäre Verzeichnis. Stelle die für Swing-Prüfplanung und Navigator
   benötigten Modellinformationen bereit. Dokumentiere Besitz und Lebensdauer.
4. Erkenne XTF 2.3 und 2.4 und ermittle die Modellnamen. Prüfe bestehende
   APIs im XTF-Modul, insbesondere den bisherigen 2.4-Einstieg
   `Xtf24Reader.readModelNames`. Ergänze fehlende Header-Funktionalität
   im Codec mit gezielten Tests. Beachte den [Transfervertrag](../../contracts/transfer-and-validation.md).
   Verwende Compiler-Gate, Transferplan, versionsgerechten Reader und
   `ImportMode.INSPECT`. Bewahre das 2.4-Leseprofil `DMAV_1_1`.
5. Migriere Swing auf die neue Sitzung. Behalte Textdarstellung, Linkbereiche,
   Validator und JTS bei Swing. Erhalte die Einzelobjektprüfung mit originalem
   Basketkontext ausserhalb des Ereignisthreads. Entferne doppelte Importwege.
   Schliessung, Importfehler und Abbruch müssen Ressourcen freigeben.
6. Aktualisiere Architektur, Explorer-Vertrag und SDK mit einem kleinen
   Öffnen-und-Schliessen-Beispiel sowie dem konkreten Fixture-Paar C.

## Abnahme

- Teste A, B und C aus der README lokal. Prüfe Modell, Objekte und
  verschachtelte Werte sowie einen erhaltenen Darstellungsfehler. Prüfe
  fehlendes Modell, Abbruch und Aufräumen nach fehlgeschlagenem Import.
- Zwei parallele Sitzungen besitzen getrennte Stores. Nach Schliessen der
  ersten bleibt die zweite lesbar. Bestehende Swing-Tests bleiben grün.
- Führe `./gradlew :interlis-explorer-host:test :interlis-explorer-gui:test`
  aus. Bei Codec-Änderungen zusätzlich die betroffenen XTF-Tests ausführen.

Fertig, wenn Swing den gemeinsamen Host produktiv nutzt und ein Java-Test
dieselbe Sitzung ohne Swing öffnen kann. Keine Inspektions-API, kein Plugin.
