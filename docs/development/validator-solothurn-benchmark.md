# Validatorvergleich mit Solothurner XTF vom 19. Dezember 2026

Auf 436 nicht leeren, von beiden Werkzeugen akzeptierten Lieferungen
betrug der Median der Zeitverhältnisse 0,95. Bei 248 Dateien war
interlis-java schneller. Die Dateigrösse macht einen deutlichen Unterschied.
Unter 1 MB brauchte interlis-java im Median 81 % mehr Zeit, zwischen
10 und 100 MB 21 % weniger. Die Messung umfasst JVM-Start, Modellauflösung,
Kompilation, Prüfung und Ausgabe.

## Daten und Prüfabschluss

Der [Solothurner Katalog](https://data.geo.so.ch/ilidata.xml) enthielt
634 verschiedene XTF-Pfade und 208 ausgeschlossene ITF-Pfade.
Die folgenden Zeilen zählen jede XTF genau einmal.

| Ergebnis | Dateien |
|---|---:|
| Beide akzeptieren, gleiche positive Objektzahl | 436 |
| Beide akzeptieren, keine Objekte | 27 |
| Beide lehnen Daten ab | 14 |
| Nur interlis-java lehnt nach abgeschlossener Datenprüfung ab | 110 |
| Nur ilivalidator lehnt nach abgeschlossener Datenprüfung ab | 0 |
| interlis-java lässt Prüfungen offen, ilivalidator akzeptiert | 31 |
| interlis-java bricht beim Transferlesen ab, ilivalidator akzeptiert | 12 |
| Unser Compiler lehnt ab, ilivalidator akzeptiert | 2 |
| Beiden geht der Java-Heap aus | 1 |
| Download scheitert | 1 |

Bei `ch.so.avt.strassenlaerm.flaechen.xtf` (915 561 940 Bytes) melden
beide JVMs `Java heap space`. Unser Prozess liefert dabei keinen JSON-Bericht.
[2541.ch.so.agi.dmav.relational.fixpunkteavkategorie3.xtf](https://data.geo.so.ch/files/2541.ch.so.agi.dmav.relational.fixpunkteavkategorie3.xtf)
blieb auch bei zeitversetzten Wiederholungen mit HTTP 500 unerreichbar.
Es gab keinen Timeout. Details stehen in den [Datenbefunden](validator-data-findings.md)
und [Compilerbefunden](compiler-model-findings.md#solothurner-xtf-vergleich-vom-19-dezember-2026).

## Einzelmessung

Ein Messpaar pro verfügbarer Datei, zuerst interlis-java. Für die
Leistungsauswertung zählen nur die 436 abgeschlossenen Paare ohne Fehler
und offene Prüfungen mit übereinstimmender positiver Objektzahl.
Die 48 verschiedenen Modellangaben sind ungleich häufig vertreten.
Jede Datei zählt gleich viel. Alle Tabellen zeigen Faktoren als
interlis-java geteilt durch ilivalidator. Ein Faktor unter 1 bedeutet
weniger Zeit oder Speicher bei interlis-java. Die Klammern nennen Minimum
und Maximum neben dem Median. Die Faktoren werden vor der Aggregation
pro Datei gebildet.

| Messgrösse | interlis-java | ilivalidator | Verhältnis je Datei |
|---|---:|---:|---:|
| Laufzeit in s | 1,27 (0,45–16,23) | 1,33 (0,23–51,36) | 0,95 (0,32–2,24) |
| CPU in s | 4,87 (1,46–24,17) | 5,03 (0,73–60,36) | 0,98 (0,40–2,23) |
| Peak-RSS in MiB | 303,81 (160,95–2225,11) | 335,12 (102,56–1926,28) | 1,01 (0,51–1,76) |

| XTF-Grösse (dezimal) | Dateien | Median Zeitfaktor | Median RSS-Faktor |
|---|---:|---:|---:|
| unter 1 MB | 34 | 1,81 | 1,46 |
| 1 bis unter 10 MB | 216 | 1,15 | 1,03 |
| 10 bis unter 100 MB | 180 | 0,79 | 0,90 |
| ab 100 MB | 6 | 0,43 | 1,19 |

Die Tabelle zeigt die drei kleinsten und drei grössten Zeitfaktoren.
Die höchsten Faktoren entfallen auf kleine Toleranzstufen-Dateien. Beim RSS reicht die Spanne von 0,51 für
`ch.so.afu.gewaesserschutz.xtf` bis 1,76 für
`2554.ch.so.agi.dmav.relational.toleranzstufen.xtf`.


| XTF | Zeit bei uns / Referenz (s) | Zeitfaktor | RSS-Faktor |
|---|---:|---:|---:|
| `ch.so.afu.klimaanalyse.xtf` | 16,23 / 51,36 | 0,32 | 0,91 |
| `ch.so.afu.ekat_2005.xtf` | 4,09 / 9,98 | 0,41 | 1,17 |
| `ch.so.afu.ekat_2015.xtf` | 3,78 / 8,95 | 0,42 | 1,22 |
| `2545.ch.so.agi.dmav.relational.toleranzstufen.xtf` | 0,55 / 0,26 | 2,12 | 1,67 |
| `2547.ch.so.agi.dmav.relational.toleranzstufen.xtf` | 0,55 / 0,26 | 2,12 | 1,57 |
| `2549.ch.so.agi.dmav.relational.toleranzstufen.xtf` | 0,56 / 0,25 | 2,24 | 1,73 |

## Vier zusätzliche Messpaare je Stichprobe

Aus den 436 Dateien wurden nach Grösse 20 gleichmässig verteilte Rangplätze
einschliesslich der beiden Enden ausgewählt. Pro Platz wurde die nächstgelegene
Datei mit bislang unberücksichtigter Modellangabe verwendet. Das ergibt
20 unterschiedliche Modellangaben. Die Reihenfolge wechselte je Runde,
beginnend mit ilivalidator. Alle 80 Paare bestätigten den Prüfabschluss.
Die Einzelmessung ist hier ausgeschlossen.

Je Datei und Werkzeug zählt der Median der vier Läufe. Interlis-java
war bei 12 Dateien schneller und hatte bei 14 ein niedrigeres maximales
RSS. Der Zeitfaktor von 0,97 liegt nahe am Gleichstand. Die Auswahl
gewichtet Modellvielfalt stärker als die Häufigkeit im Katalog.

| Messgrösse | interlis-java | ilivalidator | Verhältnis je Datei |
|---|---:|---:|---:|
| Laufzeit in s | 1,12 (0,47–16,11) | 1,27 (0,24–51,30) | 0,97 (0,31–1,98) |
| CPU in s | 4,15 (1,41–24,02) | 4,44 (0,66–60,20) | 0,99 (0,40–2,14) |
| Peak-RSS in MiB | 296,71 (176,84–845,80) | 334,23 (102,08–596,08) | 0,91 (0,55–1,73) |

| XTF | Zeit bei uns / Referenz (s) | Zeitfaktor | RSS-Faktor |
|---|---:|---:|---:|
| `2549.ch.so.agi.dmav.relational.toleranzstufen.xtf` | 0,47 / 0,24 | 1,98 | 1,73 |
| `2514.ch.so.awjf.waldplan.xtf` | 0,86 / 0,48 | 1,80 | 1,48 |
| `2463.ch.so.arp.nutzungsplanung.kommunal.xtf` | 0,90 / 0,59 | 1,52 | 1,11 |
| `2549.ch.so.agi.av.mopublic.xtf` | 0,86 / 0,72 | 1,19 | 0,96 |
| `2502.ch.so.avt.bodenfaktor.xtf` | 0,84 / 0,71 | 1,19 | 1,05 |
| `ch.so.ada.archaeologie.xtf` | 0,97 / 0,83 | 1,17 | 1,05 |
| `ch.so.alw.strukturverbesserungen.xtf` | 1,02 / 1,04 | 0,99 | 0,91 |
| `ch.so.agi.av.hoheitsgrenzen.xtf` | 1,04 / 1,08 | 0,96 | 0,91 |
| `ch.so.awjf.statische_waldgrenze.xtf` | 0,91 / 0,84 | 1,08 | 0,86 |
| `ch.so.afu.gewaesserschutz.xtf` | 1,21 / 1,78 | 0,68 | 0,62 |
| `ch.so.afu.gewaesser.gewaessereigenschaften.xtf` | 1,01 / 1,03 | 0,98 | 0,89 |
| `ch.so.awjf.waldpflege.xtf` | 1,31 / 1,50 | 0,87 | 0,89 |
| `ch.so.awa.netzgebiete.xtf` | 1,23 / 1,46 | 0,84 | 0,88 |
| `ch.so.arp.bauzonengrenzen.xtf` | 1,23 / 1,71 | 0,71 | 0,55 |
| `ch.so.afu.naturgefahrenhinweiskarte.xtf` | 1,41 / 1,75 | 0,81 | 0,89 |
| `ch.so.afu.gewaesser_oekomorphologie.xtf` | 1,32 / 1,60 | 0,83 | 0,73 |
| `ch.so.afu.bodenverdichtung_hinweiskarte.xtf` | 5,64 / 3,62 | 1,56 | 1,42 |
| `ch.so.afu.baugrundklassen.xtf` | 1,92 / 3,42 | 0,56 | 0,60 |
| `ch.so.avt.verkehrsmodell.2019.xtf` | 1,72 / 2,52 | 0,68 | 0,90 |
| `ch.so.afu.klimaanalyse.xtf` | 16,11 / 51,30 | 0,31 | 0,92 |

## Messaufbau und Reproduktion

- Apple M5, 24 GiB RAM, macOS 27.0.1. Temurin 25.0.5, frische JVM je Lauf,
  `-Xms256m -Xmx2g -XX:+UseG1GC`, 300 s Prozesslimit, serielle Ausführung.
  `/usr/bin/time -lp` liefert Echtzeit, CPU (User + System) und maximales
  RSS des Prozesses. Das RSS umfasst auch Speicher ausserhalb des Java-Heaps.
- `./gradlew :interlis-validator-cli:installDist` auf `7cd93c6e303eb70d08f3cddff46d0c480469e748`.
  Start über den Java-Modulpfad mit `--offline --repository <lokal> --json`,
  Standardspeicher und `supplied-dataset`. Die [Referenzdistribution 1.15.1](https://downloads.interlis.ch/ilivalidator/ilivalidator-1.15.1.zip)
  enthält ili2c 5.6.9 und iox-ili 1.24.6. Aufruf mit
  `--modeldir <lokal> --allObjectsAccessible`. Eine Primärdatei je Lauf,
  keine zusätzlichen Referenzdaten. Beide erhalten dasselbe lokale Modellverzeichnis.
- Die Modellquellen stammen aus den Indizes von [SOGIS](https://geo.so.ch/models/ilimodels.xml),
  [Bund](https://models.geo.admin.ch/ilimodels.xml) und [INTERLIS](https://models.interlis.ch/ilimodels.xml).
  Für die Publikationsmodelle Nachführungseinheiten und Stromversorgungssicherheit
  wurden die archivierten Fassungen aus [SOGIS b3cdd5e](https://github.com/sogis/sogis-interlis-repository/tree/b3cdd5e/models)
  verwendet. `SO_Nutzungsplanung_20171118.ili` wurde für beide Werkzeuge
  aus Windows-1252 in UTF-8 umkodiert. Das Original bleibt separat erhalten.
- Lokale Messwurzel unter `build/validator-benchmark/so-7cd93c6e/`.
  `inputs.sha256` und `transfers.sha256` fixieren Modellstände, Werkzeuge,
  Index und Transfers. `catalog.tsv` erfasst alle 634 Pfade,
  `diagnostics.tsv` die Diagnosen einschliesslich der Nachprüfungen.
  `runs.tsv` enthält die Einzelpaare, `repeats.tsv` die
  Wiederholungen. Unter `logs/<Dateistamm>/<Paar>/<ours|ref>/` liegen
  Aufruf, Ausgaben, Exitcode und Zeitmessung. Paar 0 bezeichnet die Einzelmessung.
  `ours_errors` zählt gemeldete Verletzungen, `ref_errors` die mit
  `Error:` beginnenden Logzeilen einschliesslich Folgemeldungen.
  Diese Zahlen sind nicht direkt vergleichbar.

SHA-256 des Katalogs ist `38bfb14274ced341c2fa8d6ea1c6bd31f419328e507818db49f221fdee6923c3`,
der Referenzdistribution `7e5d1f8461b1a53966e245690c75fdefffc0cd7d07d7645e6eae10a81174155a`.
Die Messdaten sind lokale Buildausgaben. Die öffentlichen Downloadlinks
können bei einem späteren Abruf andere Stände liefern.
