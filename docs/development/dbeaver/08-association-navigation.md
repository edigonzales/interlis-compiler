# 08 – Assoziationsnavigation und Abnahme des Prototyps

Lies die [README](README.md), `docs/usage/dbeaver.md` und den
[Explorer-Vertrag](../../contracts/explorer.md). Voraussetzung ist die
aufklappbare Ansicht aus 07. Prüfe das Verhalten von Swing in `ExplorerFrame`
und die Erwartungswerte in `ExplorerTest`.

## Umsetzung

1. Verwende die eindeutigen Zielpositionen der gemeinsamen Inspektions-API
   für direkte und verschachtelte Referenzen sowie für Rollen eingebetteter
   und eigenständiger Assoziationen. Erhalte alle Rollen, Linkattribute,
   mehrfach vorkommende Links und den Hinweis bei begrenzten Ergebnissen.
2. Kennzeichne erreichbare Ziele und öffne sie per Klick oder Enter im
   selben Inspector. Fehlende oder mehrdeutige Ziele bleiben sichtbar und
   ohne Sprung. Keine Auflösung aus Text und keine rekursive Expansion von
   Verweisen. Lade Ziele über die bestehende asynchrone Objektanzeige.
3. Implementiere **Back** und **Forward** im Plugin. Speichere pro Besuch
   Sitzung, Objektposition, expandierte fachliche Pfade und Auswahl.
   Übernimm einen Sprung erst nach erfolgreichem Laden. Bei Abbruch oder
   Fehler bleiben der letzte gültige Besuch und sein Verlauf erhalten.
   Neue Sprünge verwerfen den Vorwärtszweig.
4. Das Raster behält seine Auswahl. Fokuswechsel dürfen den Inspector nicht
   zurücksetzen. Eine bewusst neu gewählte Ergebniszeile beginnt einen neuen
   Verlauf. Beim Wechsel oder Schliessen der Sitzung, bei neuem Resultat
   oder Verlust der Objektherkunft alten Verlauf und ausstehende Sprünge
   verwerfen. Schütze vor verspäteten Ergebnissen.
5. Ergänze gezielte Tests für Pfadwiederherstellung, Zyklen, Vorwärtszweig,
   erfolglosen Sprung und Sitzungswechsel. Aktualisiere Anleitung, Doku-Index,
   Architektur und Explorer-Vertrag soweit erforderlich. Entferne verbliebene
   Übergangsaktionen und Diagnoseausgaben aus dem Prototyp.

## Endabnahme in einer frischen DBeaver-CE-Testinstallation

Baue und installiere das lokale p2-Feature nach README. Teste ohne IDE und
ohne persönliche DBeaver-Einstellungen den vollständigen Benutzerweg.

1. Verbinde A offline. Prüfe im Navigator zwei Items und einen Parent.
   Erstelle ein IQL-Skript, ergänze `i->title` in der Beispielabfrage über
   Content Assist, speichere, öffne erneut und führe die Abfrage aus.
2. Kehre die Sortierung um. Wähle i1. Öffne `details → owner` und springe
   zu p1. Prüfe den Titel **Parent**. Gehe zurück und vor. Aufklappzustand
   und Auswahl müssen je Besuch wiederhergestellt werden.
3. Prüfe bei p1 beide Beziehungen und folge jeweils der Rolle zu i1.

   | Beziehung | Rollen | Linkattribut |
   | --- | --- | --- |
   | eingebetteter Link | parent = p1, items = i1 | note = linked |
   | eigenständiger Review | subject = i1, reviewer = p1 | remark = reviewed |

4. Prüfe, dass Skript und Raster unverändert bleiben. Wähle i2. Der
   verschachtelte Verweis p404 ist sichtbar und nicht anklickbar. Ein
   Aggregat ohne eindeutigen Ursprung darf keinen alten Sprung anbieten.
5. Öffne B parallel, wechsle zwischen A und B und trenne A während einer
   laufenden Arbeit. B bleibt benutzbar. Prüfe C, einen fehlgeschlagenen
   Import und erneutes Verbinden nach Neustart.

## Abschluss

Führe die betroffenen Plugin-Tests und bei Änderungen an gemeinsamen Modulen
deren gezielte Regressionstests aus. Nutze gültige frühere Läufe für
unveränderte Teile. Berichte die installierte Version, den p2-Pfad, genaue
Befehle, beobachtete Ergebnisse und alle noch offenen Abnahmepunkte.
Keine Entfernung von Swing, keine Veröffentlichung und keine zusätzlichen
Produktfunktionen. Die Entscheidung über eine Ablösung trifft der Benutzer.
