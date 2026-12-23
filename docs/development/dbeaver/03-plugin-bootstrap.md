# 03 – Installierbares Plugin mit DuckDB-Zugriff

Lies die [README](README.md). Prüfe die vorhandenen Projekte aus 01 und 02.
Diese Session soll das Build- und Laufzeitrisiko klären. Nach der Installation
muss das Plugin innerhalb von DBeaver einen echten Explorer-Store lesen können.

## Umsetzung

1. Prüfe lokal die CE-26.2.4-Bundles, ihre Versionen, exportierten Pakete
   und die tatsächlich verwendete Java-25-Laufzeit. Nutze `jar` und `javap`.
   Verwende eine separate Testinstallation mit isolierter Konfiguration und
   eigenem Workspace. Ändere weder die persönliche Installation noch deren ini.
2. Ergänze `interlis-dbeaver` in `settings.gradle`. Lege im Teilprojekt
   `build.gradle`, `META-INF/MANIFEST.MF`, `plugin.xml`, `feature/feature.xml`
   und die üblichen Java-Quell- und Testverzeichnisse an. Bundle-ID und
   Basispaket sind `guru.interlis.dbeaver`. Ein OSGi-Bundle genügt.
3. Beachte die automatische Kopplung von Java-Teilprojekten an Root-`check`.
   Verwende für das Plugin Gradle `base` mit expliziten, bedarfsgesteuerten
   Compile-, Test- und Paketierungsaufgaben. Löse `-PdbeaverHome` erst für
   Plugin-Aufgaben auf. Prüfe den Pfad zum Verzeichnis mit `plugins/` und
   melde fehlende oder inkompatible Bundles konkret.
4. Kompiliere gegen die Target-Plattform. Verpacke eigene Module und benötigte
   private Laufzeit-JARs aus den Gradle-Abhängigkeiten über `Bundle-ClassPath`.
   Keine Eclipse-/DBeaver-Kopien im Bundle. Prüfe Klassenlader, JDBC-Zugriff,
   native DuckDB-Bibliothek und mögliche Konflikte mit vorhandenen Treibern.
5. Stelle `:interlis-dbeaver:pluginTest` mit echten JUnit-Tests und
   `:interlis-dbeaver:p2Repository` bereit. Nutze den Eclipse-p2-Publisher für
   ein installierbares Feature in `interlis-dbeaver/build/repository/`.
   Dokumentiere ggf. eine separate Publisher-Laufzeit mit Version und Bezugsweg.
   Keine lokalen Binärdateien einchecken.
6. Registriere die spätere View **INTERLIS Object Inspector** im Paket
   `inspector`. Für diesen Zwischenstand genügt eine einfache Aktion zum
   Auswählen von XTF und ILI. Öffne über den Host in einem Eclipse-Job,
   zeige die tatsächlich gelesenen Objekttypen und schliesse die Sitzung.
   Keine fest eingebauten Pfade. Kennzeichne diese Übergangsaktion im
   Quellcode für die Entfernung in 04. Der bisherige Host bleibt der einzige
   Importweg.
7. Ergänze Architektur und `docs/usage/dbeaver.md` mit Build, Testinstallation
   über **Help → Install New Software → Add → Local**, Start, Versionsprüfung
   und Wiederholung nach Änderungen. Verlinke die Anleitung in `docs/README.md`.

## Abnahme und Review

- Führe den Plugin-Build aus der README aus. Installiere das Feature lokal.
  Lade A, prüfe Item und Parent, starte DBeaver neu und wiederhole den Versuch.
  Der Lauf muss im installierten Bundle funktionieren.
- Prüfe mit `./gradlew check --dry-run` ohne DBeaver-Property die Entkopplung
  vom regulären Check. Der Dry Run belegt nur den Taskgraph. Prüfe separat
  die Diagnose eines ungültigen Target-Pfads.
- Berichte genaue Target-Version, Artefaktpfad, getestete Startoptionen und
  beobachtete Resultate. Kein Navigator, Editor oder Ergebnisraster in 03.

**Unabhängiger Review vor 04** — Prüfe den abgenommenen Commit besonders auf
versteckte lokale Abhängigkeiten, OSGi-Klassenauflösung, native Bibliotheken,
erneute Installation und unbeabsichtigte Abhängigkeiten von Root-`check`.
Gib Befehle, Gegenproben und verbleibende Grenzen an.
