# INTERLIS Compiler für den Desktop

Die Desktop-App prüft lokale INTERLIS-2.3- und -2.4-Modelle. Öffne auf
einem Mac mit Apple Silicon `INTERLIS Compiler.app` im Finder. Die App
enthält die Java-Laufzeit und die Schrift für die Quellansicht.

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

Verwende den Gradle-Wrapper mit einem JDK 25. Für die Fensterprüfung auf
macOS ARM64 brauchst du einen angemeldeten Desktop und Swift.

```sh
./gradlew :interlis-compiler-gui:run
./gradlew :interlis-compiler-gui:guiRuntime
./gradlew :interlis-compiler-gui:guiApp
./gradlew guiAppTest
```

Die App liegt unter `interlis-compiler-gui/build/gui/macos-arm64/`. Das
jlink-Image enthält die für die GUI benötigten Module. Gradlex ergänzt den
expliziten ANTLR-Deskriptor. Unter `Contents/Licenses` liegen die INTERLIS-,
ANTLR- und FlatLaf-Lizenztexte sowie die SIL Open Font License 1.1 für
JetBrains Mono Regular 2.304 (14 pt). Die JDK-Lizenzen liegen in
`Contents/runtime/Contents/Home/legal`. Die sichtbare macOS-Bundleversion ist
`1`, da jpackage keine führende Null zulässt.

Das Paket verwendet eine lokale Ad-hoc-Signatur. Der Pakettest prüft den
Start, die Laufzeit, die native FlatLaf-Bibliothek, die mitgelieferte
Schrift, die Navigation zur Fehlerstelle, eine Prüfung mit Import und das
reguläre Beenden. Siehe auch die [Testanleitung](../development/testing.md).
