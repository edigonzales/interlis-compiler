---
name: check-editor-contracts
description: Prüfe Änderungen an Workspace, Sprachabfragen oder Diagrammprojektion des INTERLIS-Compilers mit dem eigenständigen Language Server und den ausgelieferten Wire-Dateien.
---

Lies [Workspace](../../../docs/contracts/workspace-and-lsp.md), [Projektion](../../../docs/contracts/projection.md) und die [Freigabeprüfung](../../../docs/development/release.md).

1. Wähle zum betroffenen Vertrag passende JUnit-Tests in `:interlis-workspace:test` oder `:interlis-projection:test`. Vergleiche bei Änderungen der Wiederverwendung frische und inkrementelle Ergebnisse.
2. Prüfe bei Wire-Änderungen mit `./gradlew :interlis-projection:jar` und `jar tf` die TypeScript-Datei und beide versionierten Diagrammschemas unter `guru/interlis/projection/`.
3. Prüfe bei einem lokalen Checkout des Servers die Integration aus dessen Wurzel mit `./gradlew --include-build ../interlis-compiler check packageTest`. Passe den Pfad zum Compiler bei abweichendem Checkout an. Verwende im Compiler keine Projektabhängigkeit auf den Server.
4. Dokumentiere betroffene Vertragsversion und Testgrenzen. Die Veröffentlichung der Compiler-Snapshots bleibt der main-CI vorbehalten.
