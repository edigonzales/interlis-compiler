# Unabhängiger Review zu Auftrag 06 – Abfrage und Raster

## Geprüfter Stand

- **HEAD:** `7c873b2cd19cf4772c6d7a090025c64ba6e8b601` (`main`, `origin/main` gleichauf)
- **Index:** leer (`git diff --cached --quiet` Exit 0; keine gestagten Änderungen)
- **Arbeitsbaum:** 22 geänderte/entfernte tracked Dateien sowie die ungetrackten
  DBeaver-Artefakte aus 03–08 einschliesslich `interlis-dbeaver/`,
  `interlis-explorer-host/`, `docs/usage/dbeaver.md`, `ObjectInspection.*`,
  `XtfHeaderProbe.*` und `tools/verification/dbeaver-desktop-smoke.py`.
  Die späteren Arbeiten aus 07/08 wurden nur hinsichtlich der Übergabe von
  `QuerySelection` an den Inspector einbezogen.
- **Geprüftes Bundle:** `guru.interlis.dbeaver_0.1.0.jar` mit SHA-256
  `90db368927b82ee6e98a7698a90cf1ef9ad5f49931570e52e45d66bb5b18feee`.
  Identisch in `interlis-dbeaver/build/libs/`, im p2-Repository und in der
  isolierten Testinstallation `build/dbeaver-desktop-smoke.5jj8y4_t`.
- **Eigene Änderungen:** Keine Projektdateien geändert, kein Commit. Die
  temporäre Gegenprobe und ihre Laufzeitdaten liegen ausschliesslich unter dem
  ignorierten `build/review06-probe/`.

## Befunde nach Schwere

**Keine hohen Befunde. Ein mittlerer Befund und zwei niedrige Befunde.**

### Mittel – Nach lokaler Sortierung wird keine neue Auswahl an den Inspector gemeldet

- **Dateien:** `interlis-dbeaver/src/main/java/guru/interlis/dbeaver/result/IqlResultGrid.java:71-77`
  und `:78-99`
- **Beobachtung:** Für den eigenen Filter ruft `IqlResultGrid` nach
  `redrawData` explizit `publishSelection()` auf (`:76`). Für die Sortierung
  über Spaltentitel gibt es keinen entsprechenden Aufruf; der Listener reagiert
  nur auf `handleResultSetLoad`, `handleResultSetChange` und
  `handleResultSetSelectionChange` (`:96-98`).
- **DBeaver-26.2.4-Verhalten:** `ResultSetViewer.toggleSortOrder` ruft bei
  lokaler Sortierung `reorderLocally` → `SpreadsheetPresentation.refreshData(false,false,true)`
  → `Spreadsheet.refreshData(false,true,false)` → `LightGrid.refreshData` auf.
  `LightGrid.refreshData` speichert die Auswahl als `GridPos` (Zeilennummer),
  ruft `deselectAll()`, lädt die neu sortierten Zeilen und stellt anschliessend
  die Auswahl über `selectCell` auf derselben Zeilennummer wieder her, ohne
  einen Selection-Listener zu benachrichtigen.
- **Auswirkung:** Bei der gemeinsamen Abfrage mit zwei Zeilen kann die
  markierte Rasterzeile nach umgekehrter Sortierung auf ein anderes Objekt
  zeigen, während der Editor/Inspector weiterhin die alte `QuerySelection`
  hält. Die Identität der Zeile selbst bleibt im Adapter korrekt; es fehlt die
  Benachrichtigung bzw. Neubestimmung nach der Sortierung. Damit ist die
  Zusage „Auswahl folgt der Zeilenauswahl auch nach Sortierung“ im Übergang
  zu 07 nicht erfüllt.

### Niedrig – „Filter preview“ sucht in Rohwerten statt in der angezeigten Vorschau

- **Dateien:** `interlis-dbeaver/src/main/java/guru/interlis/dbeaver/result/IqlResultGrid.java:71-75`
  und `interlis-dbeaver/src/main/java/guru/interlis/dbeaver/result/IqlResultData.java:103-123`
- **Beobachtung:** DBeavers `ResultSetModel.rowMatchesQuickFilter` vergleicht
  `ResultSetRow.getValues()[i].toString()` der Rohwerte. Für Geometrien liegt
  dort `byte[]` (ToString ist `[B@…`), für Strukturen/komplexe Werte ein
  `TransferValue`; die sichtbare Kurzvorschau steht nur im separaten
  `previews`-`IdentityHashMap` und im Display-Handler. Auch
  `LocalDateTime.toString()` verwendet `T`, während DBeaver die Anzeige mit
  Leerzeichen formatieren kann.
- **Auswirkung:** Zeilen mit sichtbar angezeigter Geometrie- oder
  Strukturvorschau sind über diesen Text nicht auffindbar; Datums-/Zeitfilter
  können je nach Anzeigeformat nicht zur sichtbaren Schreibweise passen.
  Zahlen, NULL und normale Texte funktionieren.

### Niedrig – Zustandsdiagnosen wie Projektionsfehler erscheinen im Raster wie SQL-NULL

- **Datei:** `interlis-dbeaver/src/main/java/guru/interlis/dbeaver/result/IqlResult.java:57-64`
- **Beobachtung:** Der Adapter übernimmt `value`, `state` und `occurrence`,
  aber keine Fehler-/Geometrievorschau aus `cursor.geometry(column)`. Bei einer
  nativen Geometrieprojektion mit `PROJECTION_ERROR` ist der Wert `null`; die
  Vorschau bleibt ebenfalls `null`, obwohl der Zustand `PROJECTION_ERROR` ist.
  Entsprechend erscheinen auch andere Nicht-Null-Zustände mit `null`-Wert im
  Raster nicht unterscheidbar von SQL-NULL.
- **Auswirkung:** Der Zustand bleibt zwar in `IqlResult.Cell` und damit für den
  Inspector erhalten, ist im DBeaver-Raster selbst aber nicht sichtbar; eine
  fehlgeschlagene Geometrieprojektion sieht wie ein normaler NULL-Wert aus.

## Bestätigte Kernanforderungen

Die Kernanforderungen aus 06 wurden ohne Befund bestätigt:

- **Zeilenidentität nach Umsortieren/Filtern:** Zwei gleich dargestellte Zeilen
  verschiedener Objekte besitzen getrennte opake `RowIdentity`-Objekte in der
  versteckten Zusatzspalte. Nach Umkehrung der Zeilenreihenfolge und Filterung
  auf eine Zeile lieferte `IqlResultData.selection(row.getValues())` weiterhin
  die richtige `QuerySelection` mit identischer Sitzung, `sourcePosition`,
  leerem `valuePath` und der richtigen `store.objectAt(...)`-Identität. Alte
  Identitätstokens wurden vom neuen Adapter abgelehnt; doppelte native Zeilen
  mit derselben `Row`-Instanz erhielten getrennte Identitäten.
- **Typisierte Zahlen und NULL:** `INTERLIS.len(...)` und grössere Rechnungen
  kamen als `BigDecimal` im Adapter an; Metadaten waren
  `NUMERIC`/`Types.DECIMAL`/`NUMBER`. `n / 0` war `null` mit Zustand `NULL`
  und leerer Zellherkunft; Zeilenherkunft und Zellherkunft (`i->title` →
  `/RelationsDemo.Data.Item.title`) blieben getrennt.
- **Aggregat und leere Auswahl:** `COUNT(*)` lieferte eine typisierte Zahl mit
  leerer Zeilen- und Zellherkunft; ein leeres Ergebnis lieferte korrekte
  Spaltenmetadaten, und mit dem neuen Adapter wurden alte
  Aggregat-Identitätstokens verworfen.
- **Teilabfrage, Offset, Abbruch und Freigabe:** Dokumentoffsets mit Emoji vor
  und innerhalb der Auswahl, Auswahl mit Rand-Leerzeichen, vollständiges
  Dokument bei leerer Auswahl sowie das Kappen ausserhalb liegender
  Diagnoseoffsets funktionierten. Ein Abbruch während „Read IQL preview“ warf
  `OperationCancelledException`, eine erneute Ausführung im selben Store
  gelang. Ein Verbindungsabbruch während einer blockierten Vorschau wartete
  auf den Store-Borrower, brach die Abfrage ab, verwarf das verspätete
  Ergebnis und entfernte das Store-Verzeichnis.

## Tatsächlich ausgeführte Befehle und Ergebnisse

### 1. Stand geprüft

```sh
git rev-parse HEAD
git diff --cached --quiet
git status --porcelain=v2 --branch
git diff --stat
```

Ergebnis: HEAD `7c873b2cd19cf4772c6d7a090025c64ba6e8b601`, Index leer,
22 trackete Änderungen, ungetrackte DBeaver-Dateien vorhanden.

### 2. Gezielte Plugin-Tests gegen die aktuelle Abfrage-/Rasterkette

```sh
TARGET="$PWD/build/dbeaver-navigation.wPthGu/target/DBeaver.app/Contents/Eclipse"
./gradlew -PdbeaverHome="$TARGET" :interlis-dbeaver:pluginTest \
  --tests 'guru.interlis.dbeaver.datasource.PluginConnectionTest.iqlPreviewFeedsTypedRowsAndSeparateOccurrencesToDBeaver' \
  --tests 'guru.interlis.dbeaver.datasource.PluginConnectionTest.selectedIqlReportsDocumentOffsetsAndCancelledPreviewCanRunAgain' \
  --tests 'guru.interlis.dbeaver.datasource.PluginConnectionTest.disconnectWaitsForTheStoreBorrowerAndDiscardsItsResult' \
  --console=plain
```

Ergebnis: `BUILD SUCCESSFUL`; `tests="3" skipped="0" failures="0" errors="0"`.

### 3. Eigene OSGi-Gegenprobe gegen das installierte Bundle

Geprüft wurde das in der isolierten Testinstallation installierte Bundle
derselben SHA-256 im Equinox-Framework der DBeaver-CE-26.2.4-Zielplattform:

```sh
javac --release 25 -cp "$OSGI" -d build/review06-probe/classes \
  build/review06-probe/Review06Probe.java
java --enable-native-access=ALL-UNNAMED \
  -cp "build/review06-probe/classes:$OSGI" \
  -Djava.io.tmpdir="$PWD/build/review06-probe/tmp" \
  -Dfixtures.dir="$PWD/testdata/reference/iox" Review06Probe \
  "$PWD/build/dbeaver-navigation.wPthGu/target/DBeaver.app/Contents/Eclipse" \
  "$PWD/build/dbeaver-desktop-smoke.5jj8y4_t/DBeaver.app/Contents/Eclipse/configuration/org.eclipse.osgi/109/data/-1695611204/plugins/guru.interlis.dbeaver_0.1.0.jar"
```

Ergebnis: alle fünf Gruppen bestanden
(`typedNumbersNullAndMetadata`, `identityAcrossReorderFilterAndStaleAdapter`,
`aggregateAndEmptyResultDiscardOrigin`, `partialQueryOffsetsAndSelection`,
`cancelRerunAndShutdownReleaseCursorAndStore`).

### 4. DBeaver-Target-Bytecode geprüft

Mit `javap -p -c` wurden die Klassen
`org.jkiss.dbeaver.ui.controls.resultset.ResultSetViewer`,
`ResultSetModel`, `ResultSetDataReceiver`, `SpreadsheetPresentation` und
`LightGrid` aus den 26.2.4-Bundles geprüft. Daraus stammen die Belege für die
erhaltenen `ResultSetRow.values` inklusive Identitätsspalte, die Filterung über
Roh-`toString()` und die fehlende Selection-Benachrichtigung in
`reorderLocally`/`LightGrid.refreshData`.

## Offene Grenzen

- **Keine visuelle Desktop-Interaktion:** Ein Klick auf Spaltentitel,
  Filterfeld oder Rasterzeile im echten DBeaver-Fenster wurde in dieser Session
  nicht automatisiert durchgeführt. Die Sortier-Benachrichtigungslücke ist aus
  dem 26.2.4-Target-Bytecode und dem Plugin-Code abgeleitet, nicht per
  Screen-Capture bestätigt.
- **Native SWT-Darstellung der Werttypen:** Typen, Metadaten und Werte wurden
  im Adapter und im Equinox-Kontext geprüft; die endgültige
  DBeaver-Formatierung (z. B. `LocalDateTime`, native Zahlenformatierung) wurde
  nicht im laufenden Raster visuell abgenommen.
- **Editor-Wechselpfade:** Dokument-, Verbindungs- und Abfragewechsel wurden im
  Code (`IqlEditor.finishQuery`/`invalidateQuery`/`doSetInput`/`dispose`) und
  über die Store-/Abbruchprobe geprüft; eine echte SWT-Editor-Interaktion mit
  gleichzeitig laufendem Job wurde mangels Workbench-Steuerung nicht
  durchgespielt.
- **Ungetrackte Folgearbeiten:** Der Arbeitsbaum enthält 03–08 nebeneinander;
  die Bewertung gilt für diesen Stand, nicht für einen abgenommenen Commit.
