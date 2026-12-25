# INTERLIS Compiler für den Desktop

Die Desktop-App prüft lokale INTERLIS-2.3- und -2.4-Modelle. Die
Plattform-ZIPs enthalten Java 25 und die Schrift für die Quellansicht.

## Herunterladen und starten

Wähle im [Snapshot-Repository](https://jars.sogeo.services/snapshots/guru/interlis/interlis-compiler-gui/0.2.0-SNAPSHOT/)
das ZIP für deinen Rechner. Die Zusammenfassung des erfolgreichen
[Publish-Jobs](https://github.com/edigonzales/interlis-compiler/actions/workflows/jvm-snapshots.yml)
enthält direkte Downloadlinks und die SHA-256-Prüfsummen.

Entpacke das gesamte ZIP. Öffne die Anwendung per Doppelklick. Du brauchst
weder einen Installer noch eine separate Java-Installation. Verschiebe
die Anwendung immer mit dem gesamten entpackten Ordner.

| Plattform | Dateiende | Doppelklick nach dem Entpacken |
|---|---|---|
| Windows x64 | `-win32-x64.zip` | `INTERLIS Compiler\INTERLIS Compiler.exe` |
| macOS mit Apple Silicon | `-darwin-arm64.zip` (zurzeit nur lokal gebaut) | `INTERLIS Compiler.app` |
| Linux x64 | `-linux-x64.zip` | `INTERLIS Compiler/bin/INTERLIS Compiler` |

Auf dem Mac kannst du `INTERLIS Compiler.app` in den Ordner **Programme**
verschieben und von dort in den App-Bereich des Docks ziehen. Die App
bleibt im Ordner **Programme**. Das Dock legt eine Verknüpfung an.

Die Windows-Anwendung ist unsigniert. Die Mac-App ist ad hoc signiert und
nicht notarisiert. Das Betriebssystem kann beim ersten Start warnen oder
die Ausführung blockieren. Prüfe Herkunft und Prüfsumme des Downloads.
Unter Linux hängen die Startmöglichkeiten vom Dateimanager und den
Ausführungsrechten ab. Falls der Dateimanager keine Programme startet,
öffne im entpackten Ordner `INTERLIS Compiler` ein Terminal und verwende
`./bin/"INTERLIS Compiler"`.

### Bindist mit eigenem Java 25

Die [plattformunabhängige Bindist](https://jars.sogeo.services/snapshots/guru/interlis/interlis-compiler-gui-bindist/0.2.0-SNAPSHOT/)
enthält einzelne JARs und zwei Startskripte. Setze `JAVA_HOME` auf dein
JDK 25 oder stelle Java 25 im `PATH` bereit. Starte nach dem Entpacken
`./gui/bin/interlis-compiler-gui` auf macOS oder Linux und
`.\gui\bin\interlis-compiler-gui.bat` auf Windows.

## Version prüfen

**Help → About INTERLIS Compiler** zeigt die Compilerversion und, sofern
beim Build verfügbar, die vollständige Git-SHA wie `interlis-compiler version`.
Die Angaben lassen sich markieren und kopieren. Die SHA bezeichnet den
letzten Commit zum Buildzeitpunkt. Lokale Änderungen sind darin nicht erfasst.

## Dateien prüfen

1. Wähle eine oder mehrere `.ili`-Dateien mit **Add files…** oder ziehe sie
   ins Fenster. Ein Klick auf einen Eintrag in **Files** öffnet den Quelltext.
   Mit **Remove** im Kontextmenü oder der Löschtaste entfernst du ausgewählte
   Einträge aus der Liste. Die Dateien auf der Festplatte bleiben erhalten.
2. Starte die Prüfung mit **Compile** oder Cmd+Enter (Ctrl+Enter auf anderen
   Systemen). Die App liest die Dateien neu, prüft alle darin enthaltenen
   Modelle und löst ihre Importe auf. Mit **Cancel** oder Escape brichst du
   den Lauf ab. Die Statuszeile zeigt Fortschritt und Ergebnis.
3. Nach Änderungen im externen Editor starte **Compile** erneut. Die App
   führt keine automatische Hintergrundprüfung durch.

## Meldungen und Quelltext lesen

**Messages** zeigt Schweregrad, Code, Meldung, Datei, Zeile und Spalte.
Klicke zum Sortieren auf eine Spaltenüberschrift. Bei Fehlern ist der erste
Fehler ausgewählt. Mit Mausklick oder Pfeiltasten wechselst du die Meldung.
Darunter findest du den vollständigen Text und gegebenenfalls einen Hinweis.
**Copy message** im Kontextmenü oder Cmd+C bzw. Ctrl+C kopiert die Details.

Die Quellansicht markiert die genaue Fundstelle im **geprüften Stand**,
auch wenn die Datei auf der Festplatte inzwischen geändert wurde.
**Related location** führt zu einer zugehörigen Stelle, **Related locations…**
bietet bei mehreren Stellen eine Auswahl. Mit **Back to message** kehrst du
zur ursprünglichen Markierung zurück. Ein Klick in **Files** liest wieder
die lokale Datei.

Die schreibgeschützte Ansicht zeigt Zeilennummern und hebt Schlüsselwörter,
Zeichenketten, Zahlen und Kommentare farblich hervor. Lange Zeilen lassen
sich horizontal verschieben. Bei grossen Dateien blätterst du mit
**Previous** und **Next** durch überlappende Ausschnitte von etwa 18 000
UTF-16-Codeeinheiten. Die Zeilennummern beziehen sich auf die ganze Datei.

## Importe und Einstellungen

Unter **File → Settings…** (Cmd+, oder Ctrl+,) wählst du die Diagnosesprache
Deutsch oder Englisch und das helle oder dunkle Erscheinungsbild. Mit
**Reject warnings** können auch Warnungen zur Ablehnung der Prüfung führen.

- Bei leerer Repositoryliste sucht die App fehlende Modelle zuerst in den
  direkten Nachbardateien der Eingaben, danach unter
  `https://models.interlis.ch/`.
- Eine eigene Liste ersetzt die Standardsuche. Trage pro Zeile einen absoluten
  Pfad zu einem Repository mit `ilimodels.xml` oder eine HTTP(S)-Basis ohne
  Zugangsdaten, Query oder Fragment ein. Die Reihenfolge zählt. Ein
  vorangestelltes `#` deaktiviert einen Eintrag. Um die Standardsuche
  wiederherzustellen, leere die Liste.
- **Offline** unterbindet Netzwerkzugriffe. Explizite Dateien, die lokale
  Nachbarsuche und verifizierte HTTP(S)-Inhalte im Cache bleiben verfügbar.
  Lokale Repositoryindexe haben keinen Offlinecache. Es gelten dieselben
  [Netzwerk- und Cachegrenzen](../contracts/repositories.md) wie in der CLI.

Die App speichert die Einstellungen unter `~/.interlis/gui/settings.properties`.
Vorhandene Cache-, Proxy- und Timeoutwerte bleiben erhalten. Bei einer neuen
Installation verwendet die App den CLI-Cache `~/.interlis-cache`.

## Lokal bauen und prüfen

Verwende den Gradle-Wrapper mit einem JDK 25 auf der Zielplattform.

```sh
./gradlew :interlis-compiler-gui:run
./gradlew compilerGuiZipChecksum compilerGuiAppZipChecksum
./gradlew guiImageTest guiBindistTest guiAppTest
```

Die ZIPs und ihre `SHA256SUMS` liegen unter `build/distributions/compiler-gui/`
in `bindist/` und im Verzeichnis der jeweiligen Plattform. Die App enthält
die Lizenzen unter `Licenses` und die JDK-Lizenzen im Laufzeitverzeichnis
unter `legal`. Die sichtbare macOS-Bundleversion ist `1`, da jpackage keine
führende Null zulässt. Für Fensterprüfungen siehe die
[Testanleitung](../development/testing.md#direkte-prüfungen).
