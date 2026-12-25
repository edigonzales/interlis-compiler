# Normauslegung und Referenzabweichungen

Die massgeblichen Normausgaben sind [INTERLIS 2.3, 13. April 2006][norm23] und [INTERLIS 2.4, eCH-0031 V2.1.0, 24. April 2024][norm24]. Die Seiten verweisen direkt auf die jeweiligen Stellen. Beobachtetes Verhalten von ili2c 5.6.9 dient dem gezielten Vergleich. Der aktuelle Vertrag gilt nach Massgabe der ausdrücklich genannten Kompatibilitätsprofile.

Die [Baseline der Compiler Test Suite](../../testdata/conformance/compiler-test-suite-baseline.json) begründet die
Abweichungen beim Kompilierausgang. Die [JUnit-Tests](../../interlis-compiler-cli/src/test/java/guru/interlis/cli/LanguageDecisionTest.java)
prüfen die zugehörigen Diagnosen und Modellvarianten.


Die [Originalmodelle für Views und abgeleitete Assoziationen](../../testdata/conformance/views)
stammen unverändert aus den INTERLIS-2.3-Testdaten von
[ili2c im Quellstand 4ea207f](https://github.com/claeis/ili2c/tree/4ea207f388ef7d91b03d968cc1636f4de84e36ea/test/data/ili23).
Compiler-, Reuse- und Diagrammtests laden die Modellquellen direkt.

## Bewusst gewählte Kompatibilitätsprofile und Normauslegungen

| Sprachregel | Norm | ili2c 5.6.9 | Compilervertrag |
|---|---|---|---|
| <a id="decision-01"></a>**`OID AS` / `BASKET OID AS` ohne `CONTRACTED`, 2.3** | [2.3 §§2.5.1–2.5.2, S.28–29][ref-norm23-p28]: OID-Definitionen sind nur im Rahmen von Kontrakten zulässig; das Modell ist als `CONTRACTED` zu kennzeichnen. | Akzeptiert. | Akzeptiert. **Bestandskompatibilität.** Ausnahme gilt ausschliesslich für diese OID-Voraussetzung. |
| <a id="decision-40"></a>**Objekt-OID `INTERLIS.ANYOID` auf einem konkreten Topic, 2.3** | [2.3 §2.8.9, S.46][ref-norm23-p46] beschränkt diese Verwendung auf abstrakte Themen und Klassen. | Akzeptiert das [amtliche Strassenmodell](https://models.geo.admin.ch/Swisstopo/OfficialIndexOfStreets_V2_2.ili) und übernimmt die Topic-Regel auf die konkrete Klasse. | **Normregel anwenden.** Die frühere Ausnahme für konkrete Topics entfällt. Ein konkretes Topic mit dieser Objekt-OID wird auch in 2.3 mit `OID_ABSTRACT` abgelehnt. |
| <a id="decision-02"></a>**Strukturen und abstrakte Klassen in `TYPE MODEL`, 2.3/2.4** | [2.3 §2.5.1, S.26][ref-norm23-p26]; [2.4 §3.5.1, S.32][ref-norm24-p32]: Die Aufzählung für `TYPE MODEL` nennt nur Masseinheiten, Wertebereiche, Funktionen und Linienformen; Strukturen und abstrakte Klassen fehlen. | Akzeptiert beide. | Akzeptiert beide. **wie ili2c.** Topics und konkrete Klassen bleiben verboten. |
| <a id="decision-03"></a>**REFSYSTEM BASKET in TYPE MODEL, 2.3/2.4** | [2.3 §2.5.1, S.26][ref-norm23-p26]; [2.4 §3.5.1, S.32][ref-norm24-p32]: Die abschliessende TYPE-MODEL-Aufzählung nennt Masseinheiten, Wertebereiche, Funktionen und Linienformen; Referenzsystemkörbe fehlen. | Akzeptiert unveränderte CHBase-Closure sowie minimierte 2.3/2.4-Kontrollen. | **Bestandskompatibilität.** `TYPE MODEL` lässt `REFSYSTEM BASKET` in beiden Sprachfassungen zu. Topics, konkrete Klassen und andere Korbarten bleiben ausgeschlossen. |
| <a id="decision-04"></a>**Skalierte numerische Bereichsgrenzen** | [2.3 §2.8.5, S.41–42][ref-norm23-p41]; [2.4 §3.8.5, S.52][ref-norm24-p52]: Bei Skalierung sind beide Grenzen in Mantissenform anzugeben; der untere Exponent muss kleiner sein. | Akzeptiert auch gleiche/absteigende Exponenten und gemischte Schreibweisen. | Akzeptiert diese bestehenden Formen. **breiteres Profil erhalten.** Werteordnung, Genauigkeit und Mantissenprüfungen bleiben wirksam. |
| <a id="decision-05"></a>**Exponentialschreibweise bei Konstanten und Einheitenfaktoren**, etwa `1.0e1`, `0.01e1` | [2.3 §2.2.4, S.24][ref-norm23-p24]; [2.4 §3.2.4, S.28][ref-norm24-p28] (`Dec`/`Float`), ergänzt durch [2.3 §2.9.2, S.56][ref-norm23-p56]; [2.4 §3.9.2, S.73][ref-norm24-p73] (Einheitenfaktoren): enge Float-Grammatik, aber widersprüchlich weitere Beispiele wie `1E2`. | Lehnt die geprüften Formen ab. | Akzeptiert und berechnet sie exakt. **unser breiteres Profil erhalten.** |
| <a id="decision-06"></a>**Kontinuierliche Unterteilung ohne bestimmbaren Umrechnungsfaktor** | [2.3 §2.6.1, S.31][ref-norm23-p31]; [2.4 §3.6.1, S.38–39][ref-norm24-p39]: Bei `CONTINUOUS` muss die Bereichsdifferenz zum Einheitenfaktor passen. [2.3 §2.9.2, S.56][ref-norm23-p56]; [2.4 §3.9.2, S.73][ref-norm24-p73] erlauben auch nur durch `FUNCTION` erläuterte Umrechnungen; deren Faktor ist nicht aus einer Zahlenformel bestimmbar. | Akzeptiert. | Akzeptiert unbekannte Faktoren; lehnt nachweisbare Faktorfehler ab. **bestehende Fälle erhalten.** Beschriebene Funktionen werden nicht ausgeführt. |
| <a id="decision-07"></a>**`CONTINUOUS SUBDIVISION` ohne `CIRCULAR`** | [2.3 §2.8.5, S.41][ref-norm23-p41]; [2.4 §3.8.5, S.52][ref-norm24-p52]: Verlangt `CIRCULAR`; kurzes Zitat aus 2.4: «muss der Typ als zirkulär definiert sein.» | Akzeptiert das geprüfte Original trotzdem. | Lehnt ab. **Normprüfung behalten**, konkrete Referenzausnahme mit erfolgreicher `CIRCULAR`-Kontrolle dokumentieren. |
| <a id="decision-08"></a>**Modellweite Klasse als Rollenziel, 2.3** | [2.3 §2.5.3, S.30][ref-norm23-p30]; [2.4 §3.5.3, S.36–37][ref-norm24-p36]: 2.3 verbietet Assoziationen zu direkt im Modell definierten Klassen ausdrücklich; 2.4 enthält dieses Verbot nicht mehr. | Akzeptiert. | Akzeptiert. **bisherige Kompatibilität erhalten.** |
| <a id="decision-09"></a>**Lokale Verdeckung äusserer Typnamen**, 2.3/2.4 | [2.3 §2.5.4, S.30–31][ref-norm23-p30] und [2.4 §3.5.4, S.38][ref-norm24-p38] behandeln Namensräume und Kollisionen. Die informativen Glossare unterscheiden Definitionsbereich und Sichtbarkeit. | Akzeptiert die geprüfte Verdeckung. Die Gegenproben mit ili2c 5.6.8 umfassen `DatasetIdx16` und `IlisMeta16`. | **[Normauslegung für beide Ausgaben](#verdeckung-von-typnamen).** Ein lokaler Typname darf einen im umgebenden Modell sichtbaren Typnamen verdecken. Doppelte Typnamen im selben Definitionsbereich und unmarkierte Kollisionen mit geerbten Typnamen bleiben Fehler. |
| <a id="decision-10"></a>**Relativer Herausgeber-URI**, etwa `AT "x"` | [2.3 §2.5.1, S.27][ref-norm23-p27]; [2.4 §3.5.1, S.33][ref-norm24-p33] (Herausgeber nach `AT`) und [2.3 §2.8.1, S.38][ref-norm23-p38]; [2.4 §3.8.1, S.48][ref-norm24-p48] (URI-Familie, RFC2396, 1023 Zeichen). Die Zulassung relativer URI-Referenzen ist das ausdrücklich gewählte Auslegungsprofil. | Verlangt einen absoluten URI. | Erlaubt relative URI-Referenzen. **relatives Profil erhalten**, mit Syntaxprüfung, ASCII und höchstens 1023 Zeichen; keine Hostauflösung. |
| <a id="decision-11"></a>**`areAreas2` / `areAreas3`, 2.4** | [2.4 §3.14, S.87][ref-norm24-p87] verlangt `areAreas2` mit Objektmenge und zeigt `ALL`; [2.4 Anhang A, S.122][ref-norm24-p122] definiert `areAreas2` mit Einzelobjekt und zusätzlich `areAreas3` mit Objektmenge. **Widerspruch innerhalb der Norm.** | Akzeptiert `areAreas2` mit `ALL` oder `THIS`; kennt `areAreas3` nicht. | Beide Funktionen besitzen `OBJECTS OF ANYCLASS`; Einzelobjekte dürfen als Singleton zugewiesen werden. **bestehendes Profil für beide Namen erhalten.** In 2.3 bleiben beide verboten. |
| <a id="decision-12"></a>**Funktionen mit `OBJECTS`-Parameter in MANDATORY-/Plausibilitätsbedingungen, 2.4** | [2.4 §3.12, S.77][ref-norm24-p77]: Objektbezogene MANDATORY-/Plausibilitätsbedingungen dürfen keine Funktion mit einem `OBJECTS OF`-Argument verwenden. | Akzeptiert sie. | Akzeptiert sie. **Nutzung wie ili2c erhalten.** |
| <a id="decision-13"></a>**Einzelobjektwerte im Hauptausdruck von `SET CONSTRAINT`**, 2.3/2.4 | [2.3 §2.12, S.60][ref-norm23-p60]; [2.4 §3.12, S.78][ref-norm24-p78]: Der SET-Hauptausdruck hat keinen individuellen Objektkontext. Kurzes Zitat aus 2.4: «nie die Werte von Attributen angesprochen werden.» Der `WHERE`-Filter bleibt objektbezogen. | Akzeptiert beispielsweise direkte Attributwerte. | Lehnt direkte Attribut-/Rollen-/`THIS`-Werte dort ab; erlaubt sie im `WHERE`. **Normkontext durchsetzen.** |
| <a id="decision-14"></a>**Überlappungstoleranz `0.0001` bei drei Koordinatennachkommastellen, 2.3** | [2.3 §2.8.12.2, S.50][ref-norm23-p50]: Toleranz muss grösser null sein; hier keine Präzisionsuntergrenze. [2.4 §3.8.12.2, S.64][ref-norm24-p64] fordert dagegen bei expliziter Toleranz dieselbe numerische Stellenzahl wie bei den Stützpunktkoordinaten. | Lehnt das geprüfte 2.3-Original ab. | Akzeptiert es; Null bleibt verboten. **versionsbezogene Normauslegung behalten.** Die 2.4-Regel wird nicht auf 2.3 übertragen. |
| <a id="decision-23"></a>**Referenzen und Beziehungen auf Klassenziele mit `NO OID`, 2.4** | [§3.5.3, S.36][ref-norm24-p36] verbietet Referenzen und Beziehungen auf Klassen mit effektivem `NO OID`. [§§4.3.7–4.3.9, S.104–106][ref-norm24-p104] unterscheiden transferweit eindeutige TIDs bei FULL von global eindeutigen OIDs bei INITIAL und UPDATE. [§4.3.11.16, S.112][ref-norm24-p112] nutzt dieselbe Referenzcodierung für Referenzattribute. | Akzeptiert die Originale, darunter `RoadsExgm2ien`. | **Bestandskompatibilität für FULL.** Rollen und Referenzattribute dürfen Klassen ohne stabile Objekt-OID auch über Behältergrenzen hinweg referenzieren. Die Originale `Roads` und `CoordSys` zeigen Assoziationen ohne Ziel-OID. Die Transfergemeinschaft legt die stabile Identität und den Einsatz inkrementeller Transfers fest. Der Compiler bewahrt die OID-Regeln, prüft die erforderlichen Topic-Deklarationen und verlangt weiterhin eine eigene Identität für Assoziationen als Referenzziel. |
| <a id="decision-38"></a>**Erste konkrete OID-Festlegung in einer abgeleiteten Klasse, 2.4** | [§3.5.3, S.36][ref-norm24-p36] behandelt bei fehlender Festlegung implizites `NO OID` und beschränkt Änderungen an einer bereits gemachten OID-Definition. | Akzeptiert die erste Festlegung in `AdministrativeUnitsCH_V2` aus dem [CHBase-Original][chbase-administrative-units]. | **Bestandskompatibilität.** Eine abgeleitete Klasse darf die erste konkrete OID festlegen, wenn die Basisklasse keine Objektregel hat. Das gilt auch für `EXTENDED` in einem erweiterten Topic. Für vorhandene, vererbte OID-Regeln gelten die bisherigen Konkretisierungsregeln. |

## Verdeckung von Typnamen

**Entscheidung 09 für INTERLIS 2.3 und 2.4.** Die Haupttexte sprechen bei
Vererbung und hierarchischer Unterordnung von der Übernahme von Namen.
Isoliert gelesen lässt sich daraus ein allgemeines Kollisionsverbot ableiten.
Beide informativen Glossare erläutern jedoch ausdrücklich, dass ein Name
in einem untergeordneten Namensraum erneut definiert werden kann.
Für die Auslegung unterscheiden wir deshalb den Definitionsbereich
([2.3 Anhang K, S.171][ref-norm23-p171], [2.4 Anhang M, S.212][ref-norm24-p212])
vom Sichtbarkeitsbereich
([2.3 S.186][ref-norm23-p186], [2.4 S.229][ref-norm24-p229]).

- **Im selben Namensraum** ist ein Typname nur einmal definierbar, auch über
  Deklarationsarten hinweg. Eine Klasse und eine Domäne im selben Topic mit
  gleichem Namen führen zu `SCOPE_TYPE_NAME_UNIQUE`.
- **Im untergeordneten Topic** verdeckt der lokal sichtbare Typname die
  gleichnamige Deklaration des Modells. Für unqualifizierte Typverweise
  entscheidet zunächst der nächste sichtbare Namensraum. Passt die lokale
  Deklaration nicht zur verlangten Typart, scheitert der Verweis. Der
  qualifizierte Modellname bleibt verwendbar. Die Regeln zur
  Deklarationsreihenfolge gelten weiterhin. Eine spätere lokale Klasse
  `Id` verdeckt die Modelldomäne `Id` erst nach der vorausgehenden
  Topic-Angabe `BASKET OID AS Id`.
- **Bei Topic-Vererbung** erfordert die Fortsetzung eines geerbten Typs
  `(EXTENDED)`. Eine unmarkierte Neudeklaration ergibt
  `SCOPE_INHERITED_TYPE_NAME`. Ein explizites `EXTENDS` wählt eine Basis
  und ersetzt die Kennzeichnung einer Fortsetzung nicht.

Die bisher separat zugelassenen Fälle Klasse/Topic und Assoziation/Domäne
folgen aus derselben Regel. Im [Originalmodell DatasetIdx16](https://models.interlis.ch/core/DatasetIdx16.ili)
bezeichnen `DatasetIdx16.Metadata` und `DatasetIdx16.DataIndex.Metadata`
zwei verschiedene Symbole. Die Klasse und die beiden weiteren Ableitungen
im Topic binden ihre qualifizierte Basis an die Struktur im Modell.
In [IlisMeta16](https://models.interlis.ch/core/IlisMeta16.ili) bleibt
`IlisMeta16.BasketOID` die Domäne der Korbidentität trotz der gleichnamigen
Assoziation im Topic. Die [Regressionstests](../../interlis-compiler/src/test/java/guru/interlis/compiler/ScopeNamespaceContractTest.java)
prüfen diese Bindungen und die Grenzen der Regel in beiden Ausgaben.

## Struktursammlungen als Funktionsargumente

Für INTERLIS 2.4 ([Referenzhandbuch][norm24], Abschnitte 3.6.4 und 3.14)
gilt eine eng begrenzte Kompatibilitätsentscheidung für deklarierte
Funktionen. Das [Fixpunktmodell](https://github.com/edigonzales/dmav-validation/blob/main/docs/fixpunkte.md)
übergibt das Ergebnis von `ObjectPool_V1_0.filter` als Sammlung an
`KGKCGC_DMAVTYM_Topologie_V1_1.isInside`. Ein uneingeschränkter
Formalparameter `ANYSTRUCTURE` akzeptiert deshalb auch `BAG` und `LIST`
mit Strukturelementen sowie mehrwertige Objektpfade mit gebundenem Ziel.
Der tatsächliche Ausdruck behält Typ, Mehrwertigkeit und bei Listen die
Reihenfolge. `ATTRIBUTE OF @` bei einem Struktursammlungsparameter bindet
an den Elementtyp.

Die Ausnahme umfasst weder eingeschränkte Strukturparameter noch skalare
Werte, direkte Geometrien, Sammlungen primitiver Werte oder `ALL`.
Gewöhnliche Zuweisungen, vordefinierte Funktionen wie `objectCount` und
INTERLIS 2.3 behalten ihre bisherigen Regeln. Compiler, öffentliche
Zuweisungsabfrage und Validierung verwenden dafür die gemeinsame
Typprüfung.

## ALL in externen Mengenfunktionen

[INTERLIS 2.4, S. 78 und 84][norm24] verlangt für `ALL` einen Parameter
`OBJECTS OF`. Der Compiler weist `ALL` an `ANYSTRUCTURE` weiterhin ab.
Die vier [DMAV-Perimeterprüfungen](https://github.com/edigonzales/dmav-validation/blob/main/docs/perimeter.md)
benutzen daher eine explizit gewählte lokale Version der Topologiedeklaration.
Die erste Menge ist `OBJECTS OF ANYCLASS`, die zweite entspricht mit
`BAG OF ANYSTRUCTURE` dem deklarierten Ergebnis von `ObjectPool.filter`.
Das `WHERE` einer globalen SET-Regel auf einer Projektion schränkt die
implizite Objektmenge vor dem Funktionsaufruf ein. Die Hauptbedingung hat
weiterhin keinen Einzelobjektkontext.

Ein für den Formalparameter zulässiges einzelnes Objekt wie `THIS` wird
bei einer externen Mengenfunktion in seinem vorhandenen Zeilenkontext
als einelementige Menge ausgewertet. Beispiel ist der Aufruf
`DMAVTYM_Topologie_V1_0.covers(THIS, >>Geometrie, THIS, >>Streitig)`
im [Hoheitsgrenzenmodell](https://github.com/geostandards-ch/DMAV-Validierungsmodell/blob/dc99b2ae1995aed8b53794df31d386ee72a85351/models/DMAV_HoheitsgrenzenAV_V1_0.ili#L82).
Die Typprüfung bleibt unverändert. Die Bindung an eine Menge verändert
weder die Objektidentität noch den Geltungsbereich von `ALL`.

## Punkt- und Grenzvergleiche in DMAV

**Funktionsprofil.** Das [KGK-Topologiemodell](https://github.com/geostandards-ch/DMAV-Validierungsmodell/blob/dc99b2ae1995aed8b53794df31d386ee72a85351/models/KGKCGC_DMAVTYM_Topologie_V1_1.ili#L31)
beschreibt die Übereinstimmung von Stützpunkten. Für `coversWithTolerance`
gilt die Toleranz wie bei den [Geraden der Referenzimplementierung](https://github.com/claeis/iox-ili/blob/iox-ili-1.24.6/jtsext/src/main/java/ch/interlis/iom_j/itf/impl/jtsext/geom/StraightSegment.java#L64-L76)
je Achse einschliesslich der Grenze. Verglichen werden die Dezimalwerte.
Ein Versatz von 0,002 m bleibt damit bei 0,002 m Toleranz unabhängig von
der Lage und Richtung gültig. Bei `CH130153` akzeptierte ilivalidator
1.15.1 die Änderung von 2587249.734 auf 2587249.736, beanstandete jedoch
2588981.084 auf 2588981.086. Unsere Tests verlangen beides innerhalb
der Toleranz. Alle Segmente müssen derselben Referenzlinie, Multilinie
oder demselben einzelnen Flächenring zugeordnet werden können. Die
Segmentierung bleibt erhalten. Bei Kreisbögen müssen der orientierte
Drehsinn und der Zwischenpunkt oder die Bogenmitte übereinstimmen.
`covers` im Bundesmodell verlangt exakte Segmentgeometrien und darf
Referenzen kombinieren. Die Mengengleichheit von Flächen hat einen
eigenen Distanzbegriff.

Bei `pointInPoints` gilt numerische Gleichheit der beiden Lagekoordinaten
ohne Abstandsgrenze. Für Linien sowie Aussen- und Innenringe zählen die
Start- und Endpunkte der Originalsegmente. Der Hilfspunkt eines Kreisbogens
beschreibt die Krümmung. Die
[Referenzfunktion](https://github.com/claeis/iox-ili/blob/iox-ili-1.24.6/src/main/java/ch/interlis/iox_j/validator/functions/DmavtymTopologie.java#L518-L572)
prüft ihn ebenfalls nicht als Vermessungspunkt.
Ein importiertes Modell ohne gelieferten Basket
belegt keine leere Referenzmenge. Diese Festlegungen betreffen die
externen DMAV-Funktionen, die INTERLIS-Sprachregeln bleiben unverändert.

## Funktionsresultate im Grundstücksmodell

Das [Validierungsmodell](https://github.com/geostandards-ch/DMAV-Validierungsmodell/blob/dc99b2ae1995aed8b53794df31d386ee72a85351/models/DMAV_Grundstuecke_Validierung_V1_1.ili#L49-L51)
vergleicht ein Flächenmass in m² mit dem Ergebnis einer Funktion mit
unbeschränktem Rückgabetyp `NUMERIC`. Im Validator darf ein so deklariertes,
gebundenes externes Ergebnis als Zahlenwert in der Vergleichseinheit dienen.
Das ist keine Einheitenumrechnung. Zwei verschiedene explizite Einheiten
und abweichende Referenzsysteme bleiben getrennt. Die Typprüfung des
Compilers bleibt unverändert.

Die lokale [Elements-Variante](https://github.com/edigonzales/dmav-validation/blob/main/models/local/Elements_V1_0.ili)
verpackt jede projizierte Koordinate als `ProjectedCoord2`. Damit behält
`BAG OF ANYSTRUCTURE` seine Struktursemantik. Der Sonderfall eines
undefinierten Referenzattributs in `pointInPoints` betrifft ausschliesslich
den Provider. Die Originaldeklarationen bleiben im Profil `original`.

## Höhen in ungeordneten Struktursammlungen

[INTERLIS 2.4 Abschnitt 3.6.4, S. 41][norm24] unterscheidet ungeordnete BAGs
und geordnete LISTs. [Abschnitt 3.13, S. 83][ref-norm24-p83] beschreibt die
Indexierung geordneter Unterstrukturen. [Abschnitt 3.15, S. 89][norm24] führt
`INSPECTION OF` zur Aufschlüsselung ein. Für CH092551 verwenden wir
eine eigene Inspection-Zeile pro Punktelement. Ein skalarer Vergleich
über einen BAG-Pfad erhält keine implizite Allquantifizierung.
Die Position im Diagnosepfad beschreibt das Vorkommen im Transfer.
Die Sprachregeln für 2.3 und 2.4 bleiben unverändert.

## Leere Struktursammlungen zählen

[INTERLIS 2.4 `3.14, S. 86][norm24] unterscheidet `elementCount` für
Struktur-BAGs und -LISTs von `objectCount` für Objektmengen. Die
[KGK-Quelle für Einzelobjekte](https://github.com/geostandards-ch/DMAV-Validierungsmodell/blob/dc99b2ae1995aed8b53794df31d386ee72a85351/models/DMAV_Einzelobjekte_Validierung_V1_1.ili#L39)
verwendet `objectCount` für drei Strukturattribute. Der Compiler lehnt
diese Aufrufe weiterhin ab. Die [lokale Modellvariante](https://github.com/edigonzales/dmav-validation/blob/main/docs/einzelobjekte.md)
ruft an diesen Stellen `INTERLIS.elementCount` auf.

**Auslegung für 2.3 und 2.4.** Erreicht der Pfad das vollständige
Besitzerobjekt und fehlen alle Vorkommen eines optionalen Struktur-BAGs
oder einer entsprechenden LIST, zählt `elementCount` null. Auch
[iox-ili 1.24.6](https://github.com/claeis/iox-ili/blob/iox-ili-1.24.6/src/main/java/ch/interlis/iox_j/validator/functions/Interlis.java#L153-L170)
liefert in diesem Fall null. Die Entscheidung betrifft allein die Zählung
des ausgelassenen Endattributs. Ein fehlender Besitzer, ein fehlender
Listeneintrag weiter vorne im Pfad oder ein explizites `UNDEFINED` lassen
keinen Rückschluss auf die Anzahl zu. Die Auswertung von `DEFINED` bleibt
unverändert.

## Numerische Datenauswertung

INTERLIS 2.4 §3.13 S.82 nennt IEEE-754 für Ausdrücke mit voller Genauigkeit
und verweist für Rundung auf §2.8. Die allgemeine Ausdrucksarithmetik ist
eine Neuerung von 2.4. Numerische Literale und Transferwerte bleiben in
beiden Sprachfassungen exakte Dezimalwerte.

Der Validator verwendet endliche Dezimalwerte. Addition, Subtraktion,
Negation, Multiplikation und terminierende Division bleiben innerhalb des
Grössenbudgets exakt. PI und LNBASE sowie nichtterminierende Quotienten
werden auf 50 signifikante Stellen mit HALF_EVEN gerundet. Das übernimmt
die bisher für Konstanten verfügbare Grössenordnung der Präzision und
liefert für Berechnung, Vergleich, Schlüssel und Funktionsargumente
denselben Wert. Die vorhandenen Grenzen für Dezimalskala und Koeffizient
führen zu einem technischen Fehler. Es gibt keinen Unterlauf auf null.

Damit ist `0.1 + 0.2 == 0.3` wahr, während `(1/3)*3 == 1` und
`PI == 3.141592653589793` falsch sind. Binary64, wie es iox-ili verwendet,
liefert für diese drei Einzelrechnungen falsch, wahr und wahr.

Der Compiler verwendet dieselbe Dezimalrechnung für aus dem Modell herleitbare
Ergebnisgrenzen. Nichtterminierende Einzelquotienten folgen der Rundung des
Validators. Bereichsdivision schliesst alle Ergebnisse mit nach aussen
gerundeten Grenzen ein. Für einen numerischen Vergleich genügt der numerische
Typ der Operanden. Bei einer Zuweisung an einen begrenzten
Typ wird der fehlende Nachweis als unvollständige Unterstützung ausgewiesen.

Die Attributrundung folgt weiterhin dem deklarierten Raster nach §2.8.
[INTERLIS-Referenzhandbuch][norm24]

Für `INTERLIS.convertUnit` prüft der Compiler die gemeinsame Umrechnungsbasis.
Bei berechenbaren Skalierungen prüft er in Zuweisungen und Funktionsargumenten
auch den umgerechneten Wertebereich. Ein Vergleich bindet die Zieleinheit.
Bei typkompatiblen `FUNCTION`-Umrechnungen enthält das Schema den Aufruf und den
deklarierten Zieltyp. Für die Berechnung ist eine ausführbare Umrechnung nötig.
Der Validator meldet fehlenden Auswertungskontext, wenn diese nicht vorliegt.
[INTERLIS-Referenzhandbuch §3.14][ref-norm24-p87]

## Gemeinsame Segmentendpunkte bei Linienzügen

Das Referenzhandbuch definiert einfache Linienzüge über die Injektivität
ihrer Abbildung. Für `WITHOUT OVERLAPS` folgt der Validator in INTERLIS 2.3
und 2.4 der Kompatibilitätsregel der Validator Test Suite und von ilivalidator
1.15.1. Beide akzeptieren `RPO.T02c`, dessen Kreuzungspunkt in beiden
Durchgängen als Segmentendpunkt vorliegt.
[INTERLIS 2.3, § 2.8.12](https://www.interlis.ch/download/interlis2/ili2-refman_2006-04-13_d.pdf#page=48) ·
[INTERLIS 2.4, § 3.8.12](https://geostandards-ch.github.io/doc_refhb24/#_geometrie_des_linienzugs) ·
[Originalfall](https://github.com/geostandards-ch/suite-interlis/blob/f30711184d2374feacb81c5742382d35597164ca/doc/de/attribute.adoc#L358)

Die JTS-Engine wendet die Regel in der XY-Projektion eines einzelnen
Linienzugs an. Ein Kontakt zählt nur dann als gemeinsamer Stützpunkt,
wenn er an einem vorhandenen Endpunkt beider Segmente liegt. Für
Schnitte im Segmentinneren und Überlagerungen gelten die Konfliktprüfung
und die definierte Bogenüberlappungstoleranz. Flächenränder verwenden
die Flächentopologie.

## Bogenüberlappung und Lücken

INTERLIS 2.3 §2.8.12.2 beschränkt die Bogenoverlap-Ausnahme beim einzelnen
`POLYLINE`-Linienzug auf aufeinanderfolgende Segmente. INTERLIS 2.4
§3.8.12.2 bezieht dabei alle konkurrierenden Segmente des Linienzugs ein.
Für `SURFACE` und `AREA` gelten die Konkurrenzregeln der Flächendefinition
auch zwischen Randlinien. Bei einer zulässigen Linse liegt ein Schnittpunkt
an einem gemeinsamen Segmentendpunkt. Die Pfeilhöhe bezieht sich auf die
tatsächlich durchlaufenen Teilbögen zwischen den beiden Schnitten und darf
die Modellgrenze erreichen. Ein gelieferter Radius bestimmt die Kreisgrösse,
und der Bogenzwischenpunkt dient zur Wahl des durchlaufenen Bogens.
Ein vollständig von Rändern eingeschlossener Rest ist eine Lücke für
`areAreasWithoutGaps`. `areAreas` lässt solche Restflächen zu.
[INTERLIS 2.3, §§2.8.12–13](https://www.interlis.ch/download/interlis2/ili2-refman_2006-04-13_d.pdf#page=49) ·
[INTERLIS 2.4, §§3.8.12–13](https://www.interlis.ch/download/interlis2/STAN_d_DEF_2024-04-24_eCH-0031_V2.1.0_INTERLIS_2-Referenzhandbuch.pdf#page=64) ·
[INTERLIS 2.4, §3.14](https://geostandards-ch.github.io/doc_refhb24/#_funktionen)

Für die Aufteilung von Flächenrändern erlaubt INTERLIS 2.3 mehrere
Darstellungen derselben Fläche mit Stützpunktkontakten. INTERLIS 2.4
verlangt für diesen Fall die Aufteilung aus Variante a. Die Transferdarstellung
als einzelner Ring mit einem wiederholten inneren Stützpunkt bleibt ein
Befund in 2.4. Für einen Randzug mit mehreren Schleifen in 2.3 entscheidet
die Lage des Aussenrands unabhängig vom gewählten Ringstart. Mehrere Ränder
am selben Stützpunkt bilden einen gemeinsamen Kontakt. Ein trennender Zyklus
verläuft über verschiedene Kontaktpunkte.
[INTERLIS 2.3, §2.8.13.1 und Figur 22](https://www.interlis.ch/download/interlis2/ili2-refman_2006-04-13_d.pdf#page=53) ·
[INTERLIS 2.4, §3.8.13.1](https://geostandards-ch.github.io/doc_refhb24/#_geometrie_von_fl%C3%A4chen)

## Kontinuität von Flächenrändern

INTERLIS 2.3 §2.8.12.1 und §3.3.11.13 sowie INTERLIS 2.4
§3.8.12.1 und §4.3.11.15 verlangen übereinstimmende Endpunkte beim
Zusammensetzen und Schliessen der Randlinien. Der Validator vergleicht
alle gelieferten Ordinaten numerisch. Die Flächentopologie und die geometrische
Identität gemeinsamer Kanten werden in der Lageprojektion beurteilt.

## Gemeinsame Kanten nativer AREA-Transfers

Bei übertragenen `AREA`- und `MULTIAREA`-Werten prüft der Validator die
Transferidentität geometrisch gemeinsamer Kanten zusätzlich zur Topologie.
Er vergleicht alle Ordinaten der Stützpunkte auf dem wirksamen Modellraster,
die Bogenzwischenpunkte mit gelieferter Präzision und die gelieferten Radien
einschliesslich ihres Vorhandenseins. In XTF 2.3 wird bei gegenläufiger
Übertragung das Vorzeichen des Radius umgekehrt. In XTF 2.4 müssen die
gemeinsamen Kanten gegenläufig übertragen sein. `areAreas` und
`areAreasWithoutGaps` prüfen die geometrische Gebietseinteilung.
[INTERLIS 2.3, §3.3.11.13](https://www.interlis.ch/download/interlis2/ili2-refman_2006-04-13_d.pdf#page=92) ·
[INTERLIS 2.4, §4.3.11.4](https://www.interlis.ch/download/interlis2/STAN_d_DEF_2024-04-24_eCH-0031_V2.1.0_INTERLIS_2-Referenzhandbuch.pdf#page=108) ·
[INTERLIS 2.4, §4.3.11.15](https://www.interlis.ch/download/interlis2/STAN_d_DEF_2024-04-24_eCH-0031_V2.1.0_INTERLIS_2-Referenzhandbuch.pdf#page=112)

## Weitere historische Fälle: ausdrücklich der Norm folgen

| Sprachregel | Norm | ili2c 5.6.9 | Compilervertrag |
|---|---|---|---|
| <a id="decision-15"></a>**Assoziation als Rollenziel ohne eigene OID** | [2.3 §2.7.1, S.35][ref-norm23-p35]: Nur mit eigener Objektidentifikation kann eine Beziehung selbst in Rollen als Bezug verwendet werden. | Akzeptiert das Original. | Lehnt ab; OID-Kontrolle besteht. **Norm beibehalten.** |
| <a id="decision-16"></a>**Mehrere Links zwischen denselben Teilnehmern ohne OID** | [2.3 §2.7.1, S.35][ref-norm23-p35]: Mehrere Beziehungsinstanzen zwischen derselben Objektkombination verlangen eine Kardinalität mit Obergrenze grösser eins und eine eigene OID. | Akzeptiert das Original. | Lehnt ab. **Norm beibehalten.** |
| <a id="decision-17"></a>**`HIDING` mit widersprüchlicher Geschwisterrolle** | [2.3 §2.7.1, S.34][ref-norm23-p34]: `HIDING` verdeckt die allgemeinere Beziehung; eine nicht verdeckende Geschwisterbeziehung mit demselben Ziel ist unzulässig. | Akzeptiert das Original. | Lehnt ab. **Norm beibehalten.** |
| <a id="decision-18"></a>**Ableitung `TEXT*20` → `TEXT*10`** | [2.3 §2.6.1, S.31][ref-norm23-p31] (Ableitung/Zuweisung) und [2.3 §2.8.1, S.38][ref-norm23-p38] (TEXT-Bereiche): Der abgeleitete Wert muss in den Zielbereich passen; `TEXT*20` passt nicht in `TEXT*10`. | Akzeptiert das Original. | Lehnt ab. **Strikte Zuweisungskompatibilität.** |
| <a id="decision-19"></a>**Unbeschränktes TEXT-Funktionsergebnis → `TEXT*80`** | [2.3 §2.6.1, S.31][ref-norm23-p31] und [2.3 §2.8.1, S.38][ref-norm23-p38]: Unbeschränktes TEXT passt nicht in den engeren Zieltyp `TEXT*80`. | Akzeptiert das Original. | Lehnt ab. **Strikte Zuweisungskompatibilität.** |
| <a id="decision-20"></a>**Numerische Ableitung → BOOLEAN** | [2.3 §2.6.1, S.31][ref-norm23-p31] und [2.3 §2.8.4, S.41][ref-norm23-p41]: Eine numerische Ableitung ist nicht dem booleschen Attributtyp zuweisungskompatibel. | Akzeptiert das Original. | Lehnt ab. **Strikte Zuweisungskompatibilität.** |
| <a id="decision-21"></a>**Laufzeitparameter ohne `CONTRACTED`, 2.3** | [2.3 §2.11, S.59][ref-norm23-p59] zusammen mit [2.3 §2.5.1, S.28][ref-norm23-p28]: Laufzeitparameter dürfen nur in Modellen mit Kontrakten definiert werden; `CONTRACTED` ist erforderlich. | Akzeptiert die zwei Originalfälle. | Lehnt ab. **Norm beibehalten.** Die OID-Ausnahme wird nicht auf Laufzeitparameter ausgedehnt. |
| <a id="decision-22"></a>**`ALL OF` bei AREA-Inspektionen** | [2.3 §2.15, S.69][ref-norm23-p69]; [2.4 §3.15, S.91][ref-norm24-p91]: `ALL OF` ist bei Gebietsinspektionen ausdrücklich unzulässig. | Akzeptiert auch die direkte Form. | Lehnt direkte und über Views geerbte Formen ab. **Norm beibehalten und Umgehung schliessen.** |

## Weitere dokumentierte Unterschiede und Spezifikationskorrekturen

| Sprachregel | Norm | ili2c 5.6.9 | Compilervertrag |
|---|---|---|---|
| <a id="decision-24"></a>**Rollen bei `ALL OF`, 2.4** | [2.3 §2.15, S.69][ref-norm23-p69]; [2.4 §3.15, S.91][ref-norm24-p91]: 2.3 nennt bei `ALL OF` Attribute; 2.4 ausdrücklich Attribute und Rollen. | Lässt die geprüften 2.4-Rollen im Ergebnis weg. | Übernimmt in 2.4 auch Rollen mit Typ, Ziel, Reihenfolge und Herkunft. **Versionsbezogen der Norm folgen.** |
| <a id="decision-25"></a>**Reservierte Wörter und `XML` als Name** | [2.3 §2.2.7, S.25][ref-norm23-p25]; [2.4 §3.2.7, S.29–31][ref-norm24-p29] enthalten die vollständigen reservierten Worttabellen. [2.3 §2.8.10, S.46][ref-norm23-p46]; [2.4 §3.8.10, S.59][ref-norm24-p59] verwenden `XML` im Kontext `BLACKBOX XML`, nicht als allgemein reservierten Namen. | Erlaubt mehrere weiterhin reservierte Legacywörter als Namen und sperrt `XML` allgemein. | **Normtabellen durchsetzen**; `XML` ausserhalb seines Schlüsselwortkontexts erlauben. |
| <a id="decision-26"></a>**Namen mit mehr als 255 Zeichen** | [2.3 §2.2.2, S.23][ref-norm23-p23]; [2.4 §3.2.2, S.27][ref-norm24-p27]: Namen sind auf 255 Zeichen begrenzt. | Akzeptiert die geprüften 256-Zeichen-Namen. | Lehnt sie ab. **Normgrenze durchsetzen.** |
| <a id="decision-27"></a>**Struktur-/Listenindizes** | [2.3 §2.13, S.63–64][ref-norm23-p64]; [2.4 §3.13, S.82–83][ref-norm24-p83]: FIRST/LAST und numerische Auswahl gelten für geordnete Unterstrukturen; erster Index ist 1, die maximale Kardinalität darf nicht überschritten werden. | Akzeptiert etwa `BAG[FIRST]`, `LIST[0]` und `LIST[4]` bei maximal drei Elementen. | Lehnt diese Formen ab. **Typ und Grenzen prüfen.** |
| <a id="decision-28"></a>**Koordinatenachsen und grosse gültige Listenindizes** | [2.3 §2.13, S.63–64][ref-norm23-p64]; [2.4 §3.13, S.82–83][ref-norm24-p83]: Koordinatenachsen und LIST-Elemente werden einbasiert adressiert; die Norm legt keine zusätzliche Java-`int`-/`long`-Grenze fest. Es gelten die fachlichen Grenzen und unsere dokumentierten Ressourcenbudgets. | Scheitert in geprüften Fällen an Indexfehlern beziehungsweise Ganzzahlgrenzen. | Bindet die gültigen Zugriffe korrekt und rechnet exakt. **Referenzfehler nicht übernehmen.** |
| <a id="decision-29"></a>**EXISTENCE-Typkompatibilität** | [2.3 §2.12, S.59–60][ref-norm23-p59]; [2.4 §3.12, S.77–78][ref-norm24-p77] verlangen kompatible Attribute. [2.3 §2.6.4, S.33][ref-norm23-p33]; [2.4 §3.6.4, S.41–42][ref-norm24-p41] unterscheiden Strukturwerte und geordnete/ungeordnete Collections. Die genaue Collection-Kompatibilität ist unsere dokumentierte Auslegung der Wertsemantik; kein dort vollständig vorgegebener Algorithmus. | Akzeptiert mehrere inkompatible Kombinationen anhand grober Typklassen. | Prüft die tatsächlichen Typmerkmale. **Keine pauschale Gleichsetzung von BAG/LIST oder Strukturtypen.** |
| <a id="decision-39"></a>**EXISTENCE-Pfade durch Struktursammlungen, 2.4** | [§§3.12–3.13, S.77–83][ref-norm24-p77] verwenden für beide Vergleichsseiten Attributpfade und verlangen kompatible Endwerte. | ili2c 5.6.8 akzeptiert `Entries->Code` im [CHBase-Original][chbase-administrative-units]. | **Bestandskompatibilität.** Bindet bei `EXISTENCE` den Attributpfad über die effektiven Strukturtypen einer Sammlung. Allgemeine Wertpfade und `UNIQUE` behalten ihre Kardinalitätsregeln. |
| <a id="decision-30"></a>**`ANYOID` als Attribut und im passenden EXISTENCE-Vergleich** | [2.3 §2.8.9, S.45–46][ref-norm23-p46]; [2.4 §3.8.9, S.58–59][ref-norm24-p59] erlauben `ANYOID` als Attributwertebereich unter Mitführung der konkreten OID-Domäne; für den Vergleich zusätzlich [2.3 §2.12, S.59][ref-norm23-p59]; [2.4 §3.12, S.77][ref-norm24-p77]. | Lehnt die geprüften Fälle ab. | Akzeptiert sie unter Erhaltung der konkreten Trägerart. **Normzulassung umsetzen.** |
| <a id="decision-31"></a>**FORMAT-Präzision, Auffüllung und Grenzen** | [2.3 §§2.8.5–2.8.6, S.41–44][ref-norm23-p41]; [2.4 §§3.8.5–3.8.6, S.52–55][ref-norm24-p52]: Numerische Genauigkeit, lexikalische Auffüllung, Formatbestandteile und Vererbungsgrenzen müssen eingehalten werden. | Toleriert mehrere ungültige Formen; scheitert umgekehrt an einzelnen gültigen verschachtelten Formaten. | Prüft die Regeln exakt und unterstützt die gültigen Fälle. **Norm statt Referenzfehler.** |
| <a id="decision-32"></a>**`len(THIS)` bei numerischem THIS** | [2.3 §2.14, S.65–66][ref-norm23-p65]; [2.4 §3.14, S.86][ref-norm24-p86] sowie die jeweiligen normativen Anhänge A: Die Signatur von `len` verlangt TEXT. | Akzeptiert die geprüften numerischen Fälle. | Lehnt ab. **Signatur prüfen.** |
| <a id="decision-33"></a>**Konkretisierung von `NUMERIC [ANYUNIT]` auf eine lokale Metereinheit** | [2.3 §2.9.1, S.55][ref-norm23-p55]; [2.4 §3.9.1, S.72][ref-norm24-p72]: Alle Einheiten erben direkt oder indirekt von `ANYUNIT`, auch ohne explizite Deklaration. | Lehnt die geprüften Konkretisierungen ab. | Akzeptiert sie. **Normative Einheitenhierarchie umsetzen.** |
| <a id="decision-34"></a>**Eigene Linienform mit gewöhnlicher Struktur als Segmenttyp** | [2.3 §2.8.12.3, S.51][ref-norm23-p51]; [2.4 §3.8.12.3, S.66][ref-norm24-p66]: Die Linienstruktur muss eine Erweiterung von `LineSegment` sein. | Akzeptiert die geprüfte gewöhnliche Struktur. | Lehnt ab. **LineSegment-Vertrag durchsetzen.** |
| <a id="decision-35"></a>**Eigene Linienform ohne `CONTRACTED`, 2.4** | [2.4 §3.8.12.3, S.66][ref-norm24-p66] enthält im Unterschied zu [2.3 §2.8.12.3, S.51][ref-norm23-p51] keine Kontraktpflicht. Die Aufhebung der Kontrakte ist zusätzlich im [2.4 Vorwort – Erweiterungen gegenüber 2.3, S.8][ref-norm24-p8] dokumentiert. | Verlangt sie in der geprüften Gegenprobe weiterhin. | Akzeptiert. **2.4-Regel anwenden.** |
| <a id="decision-36"></a>**Fremde Signaturklasse bei Grafikregeln** | [2.3 §2.16, S.71][ref-norm23-p71]; [2.4 §3.16, S.92–93][ref-norm24-p92]: Die verantwortliche Signaturklasse ergibt sich aus Metaobjekt und verwendeten Parametern; sie muss mit der deklarierten OF-Klasse in einer passenden Vererbungskette liegen. | Akzeptiert auch die geprüfte fremde Klasse. | Akzeptiert passende Basis-/Unterklassen, lehnt die fremde Klasse ab. **Verantwortlichkeit fachlich prüfen.** |
| <a id="decision-37"></a>**Wiederholte Metadaten und mehrzeilige `!!@`-Strings** | Projektprofil: [Quell-Metaattribute](sources-and-syntax.md#quell-metaattribute-und-dokumentation). Die Normkapitel [2.3 §2.2.8.1, S.25][ref-norm23-p25]; [2.4 §3.2.8.1, S.31][ref-norm24-p31] definieren Zeilenkommentare, aber keinen öffentlichen `fn.param`-Mehrfachwertvertrag. Unser ursprüngliches Kommentarprofil war enger. | Kein gleichwertiger öffentlicher Mehrfachwertvertrag wurde als Referenzgleichheit abgenommen. | **Vom Nutzer freigegebener Kompatibilitätsfix:** mehrere unterschiedliche `fn.param` an Funktionen und Stringfortsetzungen erlauben; sonstige Skalarkonflikte bleiben Fehler. |

## Ziel-BID bei basketübergreifenden Referenzen in XTF 2.3 und 2.4

<a id="xtf-decision-38"></a>**XTF 38. Bei einem Behälterwechsel verlangt XTF 2.3 die Ziel-BID. XTF 2.4 sieht sie an der Referenz nicht vor.**

**XTF 2.3.** `EXTERNAL` erlaubt, dass das Ziel in einem anderen Behälter liegt
([2.3 §2.7, S. 36](https://www.interlis.ch/download/interlis2/ili2-refman_2006-04-13_d.pdf#page=36)). Für die Codierung zählt der tatsächliche
Standort des Ziels. Im selben Behälter genügt `REF`. Bei einem anderen
Behälter muss die Referenz zusätzlich dessen `BID` angeben, auch wenn
beide Behälter in derselben Transferdatei stehen und die TID eindeutig ist.

Die optionale Stelle in der Grammatik deckt beide Fälle ab. Der Begleittext
in [§3.3.9.2, S. 88](https://www.interlis.ch/download/interlis2/ili2-refman_2006-04-13_d.pdf#page=88) legt fest, wann die Angabe erforderlich ist.
Dies gilt auch für eingebettete Beziehungen (§3.3.9.1) und
[Referenzattribute (§3.3.11.14, S. 92)](https://www.interlis.ch/download/interlis2/ili2-refman_2006-04-13_d.pdf#page=92).

ilivalidator 1.15.1 akzeptierte die fehlende Ziel-BID in der
[Solothurner Nutzungsplanung der Gemeinde 2549](https://github.com/edigonzales/interlis-validator/blob/main/docs/development/validator-data-findings.md#basket-verweise-in-der-nutzungsplanung).
Der Validator folgt hier der Transferregel von INTERLIS 2.3.

**XTF 2.4.** Auch bei einer `EXTERNAL`-Rolle mit Ziel in einem anderen
Behälter identifiziert `ili:ref` das Zielobjekt. Die Codierung für
[eingebettete und nicht eingebettete Beziehungen (§4.3.9, S. 106)](https://www.interlis.ch/download/interlis2/STAN_d_DEF_2024-04-24_eCH-0031_V2.1.0_INTERLIS_2-Referenzhandbuch.pdf#page=106)
und [Referenzattribute (§4.3.11.16, S. 112)](https://www.interlis.ch/download/interlis2/STAN_d_DEF_2024-04-24_eCH-0031_V2.1.0_INTERLIS_2-Referenzhandbuch.pdf#page=112)
enthält keine Ziel-BID. Der [Behälter selbst (S. 103)](https://www.interlis.ch/download/interlis2/STAN_d_DEF_2024-04-24_eCH-0031_V2.1.0_INTERLIS_2-Referenzhandbuch.pdf#page=103)
trägt weiterhin `ili:bid`. Der Validator prüft weiterhin, ob der
Behälterwechsel zulässig ist. Eine fehlende Ziel-BID beanstandet er
nur in XTF 2.3.

## Zusätzliche Modellnamen im XTF-2.4-Vorspann

[Abschnitt 4.3.4, S. 103][norm24] verlangt die Hauptmodelle, zu denen
Objekte im Transfer vorkommen können. Daraus folgt keine Mindestzahl an
Objekten je deklariertem Modell. Der Vorspann kann auch Hilfsmodelle
nennen. Bei vorgegebenem Transferplan darf der Host unbenutzte zusätzliche
Namen als Metadaten lesen. Der Reader erhält die Namensliste und bindet
nur bekannte Deklarationen. Eine fehlende Hauptdeklaration, unbekannte
Baskets, Objekte und doppelte Einträge bleiben Fehler.

Gegenprobe mit ilivalidator 1.15.1 und iox-ili 1.24.6. Bei automatischer
Modellwahl scheitert ein erfundener Zusatzname bereits bei der Auflösung.
Mit `--models` akzeptiert ilivalidator auch einen fehlenden Hauptnamen.
Diese letzte Lockerung übernehmen wir nicht. Das Profil betrifft allein
XTF 2.4. Die Typprüfung des Compilers bleibt unverändert.

## Reihenfolge der Kreisbogenkoordinaten in XTF 2.4

<a id="xtf-decision-39"></a>**XTF 39. In `geom:arc` steht der Endpunkt vor dem Zwischenpunkt.**

Nach [§4.3.11.14, S. 110–111](https://www.interlis.ch/download/interlis2/STAN_d_DEF_2024-04-24_eCH-0031_V2.1.0_INTERLIS_2-Referenzhandbuch.pdf#page=110)
folgen auf `geom:c1` und `geom:c2` bei 3D-Linienzügen noch `geom:c3`
und danach bei allen Kreisbögen die Zwischenpunktkoordinaten `geom:a1`
und `geom:a2`. Ein optionaler Radius `geom:r` steht zuletzt.
Das [normative Geometrieschema in Anhang C](https://www.interlis.ch/download/interlis2/STAN_d_DEF_2024-04-24_eCH-0031_V2.1.0_INTERLIS_2-Referenzhandbuch.pdf#page=131)
legt dieselbe Reihenfolge fest. `ArcSegmentType` erweitert die Sequenz
von `LineSegmentType` um die Zwischenpunktkoordinaten und den Radius.

**DMAV-Kompatibilität.** In den [Solothurner Fixpunktlieferungen](https://github.com/edigonzales/interlis-validator/blob/main/docs/development/validator-data-findings.md#fixpunkte-der-kategorie-3)
steht im Nachführungsperimeter teilweise `a1, a2, c1, c2`.
ilivalidator 1.15.1 akzeptiert diese Reihenfolge. Unser Validator lehnt sie
im Standardprofil beim Lesen als `INVALID_WIRE` ab. Das vom Object Explorer
verwendete Leseprofil `DMAV_1_1` akzeptiert zusätzlich die abweichende
Reihenfolge und behält die Bedeutung von End- und Zwischenpunkt bei.

## UUID-Schreibweise in XTF 2.4

<a id="xtf-decision-40"></a>**XTF 40. Stabile OIDs der Domäne `INTERLIS.UUIDOID` erfordern Kleinbuchstaben.**

Das normative XML-Schema definiert für [`UUIDOID` in Anhang B, S. 127](https://www.interlis.ch/download/interlis2/STAN_d_DEF_2024-04-24_eCH-0031_V2.1.0_INTERLIS_2-Referenzhandbuch.pdf#page=127)
das Muster `[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}`.
Der allgemeine [Typ von `ili:tid`, S. 125](https://www.interlis.ch/download/interlis2/STAN_d_DEF_2024-04-24_eCH-0031_V2.1.0_INTERLIS_2-Referenzhandbuch.pdf#page=125)
enthält diese Einschränkung nicht. Bei [FULL, §4.3.7, S. 104–105](https://www.interlis.ch/download/interlis2/STAN_d_DEF_2024-04-24_eCH-0031_V2.1.0_INTERLIS_2-Referenzhandbuch.pdf#page=105)
verlangt die Transferregel die Eindeutigkeit der TIDs innerhalb des Transfers.

**Auslegung des Validators.** Gibt das Modell für ein Objekt oder einen
Behälter eine stabile UUID-OID vor, prüft der Validator deren Schreibweise
auch bei FULL gegen die Domäne. Bei einer rein transferlokalen Kennung
lässt die UUID-Formprüfung Gross- und Kleinbuchstaben zu. Der Validator
ändert die gelieferten Kennungen nicht.

ilivalidator 1.15.1 akzeptierte die grossgeschriebenen OIDs der
[DMAV-Fixpunkte in Gemeinde 2549](https://github.com/edigonzales/interlis-validator/blob/main/docs/development/validator-data-findings.md#fixpunkte-der-kategorie-3).
Dort legt das Topic `OID AS INTERLIS.UUIDOID` fest.

## Codierung von BAG OF und LIST OF in XTF 2.4

<a id="xtf-decision-41"></a>**XTF 41. Jeder Eintrag eines BAG oder einer LIST erhält ein eigenes Attribut-Element.**

Die Grammatik für [Attribute (§4.3.11, S. 107)](https://www.interlis.ch/download/interlis2/STAN_d_DEF_2024-04-24_eCH-0031_V2.1.0_INTERLIS_2-Referenzhandbuch.pdf#page=107)
wiederholt das gesamte Attribut-Element mit jeweils einem Wert.
Bei `BAG OF` oder `LIST OF` eines Strukturtyps besteht dieser Wert aus
[genau einem Strukturelement (§4.3.11.12, S. 110)](https://www.interlis.ch/download/interlis2/STAN_d_DEF_2024-04-24_eCH-0031_V2.1.0_INTERLIS_2-Referenzhandbuch.pdf#page=110).
Auch die [XML-Schema-Herleitung (S. 118)](https://www.interlis.ch/download/interlis2/STAN_d_DEF_2024-04-24_eCH-0031_V2.1.0_INTERLIS_2-Referenzhandbuch.pdf#page=118)
legt die Kardinalität der Sammlung am Attribut-Element fest.

Für das Attribut `Dokumente` vom Typ `BAG OF Dokument` werden zwei
Einträge so codiert (Namensräume und weitere Felder weggelassen):

```xml
<Dokumente><Dokument><Titel>Reglement</Titel></Dokument></Dokumente>
<Dokumente><Dokument><Titel>Plan</Titel></Dokument></Dokumente>
```

In der [Solothurner Solaranlagen-Lieferung](https://github.com/edigonzales/interlis-validator/blob/main/docs/development/validator-data-findings.md#strukturwerte-bei-solaranlagen)
stehen mehrere Strukturelemente im selben Attribut-Element.
ilivalidator 1.15.1 akzeptiert diese Gruppierung. Der XTF-2.4-Reader meldet
im Standardprofil beim zweiten Strukturelement `INVALID_WIRE`.
Das Kompatibilitätsprofil `DMAV_1_1` nimmt auch gruppierte Einträge an.

## Steuerzeichen in TEXT und MTEXT

<a id="xtf-decision-42"></a>**XTF 42. TEXT erlaubt keine Steuerzeichen. MTEXT erlaubt nur Tabulator, Wagenrücklauf und Zeilenvorschub.**

Für [INTERLIS 2.3, Anhang B, S. 98](https://www.interlis.ch/download/interlis2/ili2-refman_2006-04-13_d.pdf#page=98)
und [INTERLIS 2.4, Anhang D, S. 134](https://www.interlis.ch/download/interlis2/STAN_d_DEF_2024-04-24_eCH-0031_V2.1.0_INTERLIS_2-Referenzhandbuch.pdf#page=134)
gilt dieselbe Ausnahme für MTEXT (U+0009, U+000D und U+000A).
Ein erweiterter Zeichenvorrat hebt diese Einschränkung nicht auf.

Der Reader übergibt decodierbare Textwerte unverändert an die Validierung.
Der Validator beanstandet das erste unzulässige Steuerzeichen je Wert.
So bleibt U+0081 auch in einem gültig UTF-8-codierten Text unzulässig.
ilivalidator 1.15.1 akzeptierte die beiden betroffenen
[Standortnamen der Solothurner Wanderwege](https://github.com/edigonzales/interlis-validator/blob/main/docs/development/validator-data-findings.md#steuerzeichen-in-standortnamen).

## Gemeinsame Randintervalle und Koordinatengenauigkeit in XTF 2.3

<a id="xtf-decision-43"></a>**XTF 43. Benachbarte AREA-Flächen teilen sich vollständig übereinstimmende Kurvenstücke. Ein Flächenrand darf dasselbe Intervall nicht mehrfach durchlaufen.**

- Bei einer Gebietseinteilung muss jedes gemeinsame Kurvenstück auf beiden
  Seiten in Geometrie und Linienattributen genau einem Kurvenstück entsprechen.
  A–B–C auf der einen und C–A auf der anderen Seite verletzen diese Regel
  auch dann, wenn B exakt im Innern der Strecke AC liegt
  ([§2.8.13.3, S. 54–55](https://www.interlis.ch/download/interlis2/ili2-refman_2006-04-13_d.pdf#page=55)).
- Innerhalb einer Fläche gilt das Schnitt- und Überlappungsverbot für alle
  Linienzüge ihres Randes. Ein Rücklauf über ein bereits durchlaufenes
  Intervall ist unzulässig. Bei einer zulässigen punktuellen Randberührung
  muss der Kontakt auf beiden Seiten ein Stützpunkt sein
  ([§2.8.13.1, S. 51–54](https://www.interlis.ch/download/interlis2/ili2-refman_2006-04-13_d.pdf#page=52)).

**Auslegung zur Präzision.** Der Validator rundet gelieferte Stützpunkte
standardmässig auf die Modellpräzision. Diese Auflösung ist keine
Fangtoleranz. Der Validator rundet den berechneten Abstand eines Punktes
zu einer Strecke nicht nochmals auf das Koordinatenraster. Auch
`WITHOUT OVERLAPS` erlaubt keine solche Gleichsetzung. Die Toleranz für
bestimmte Überschneidungen mit Kreisbögen bezieht sich auf die Pfeilhöhe
([§2.8.12.2, S. 49–50](https://www.interlis.ch/download/interlis2/ili2-refman_2006-04-13_d.pdf#page=49)).

ilivalidator 1.15.1 akzeptierte die beiden [Waldplan-Lieferungen](https://github.com/edigonzales/interlis-validator/blob/main/docs/development/validator-data-findings.md#waldplan-2461-und-2465).
Die Prüfung der 39 Befunde bestätigt die Unterscheidung zwischen
gemeinsamem Randintervall und punktueller Berührung.

## Verschachtelte Innenränder in XTF 2.3

<a id="xtf-decision-44"></a>**XTF 44. Innerhalb derselben `SURFACE` darf ein Innenrand keinen weiteren Innenrand umschliessen.**

Das erste `BOUNDARY`-Element einer vollständigen Einzelfläche beschreibt ihren
Aussenrand. Alle weiteren `BOUNDARY`-Elemente sind Innenränder dieser
Fläche. Weder die Reihenfolge der Innenränder noch ihre Umlaufrichtung
macht einen davon zum Aussenrand einer weiteren Fläche
([§3.3.11.13, S. 92](https://www.interlis.ch/download/interlis2/ili2-refman_2006-04-13_d.pdf#page=92)).

Die Unzulässigkeit der Verschachtelung folgt aus der Flächendefinition.
Jeder Innenrand begrenzt eine Aussparung. Innerhalb dieser Aussparung
kann ein weiterer Ring kein Loch derselben Fläche begrenzen. Soll sein
Inneres wieder zur dargestellten Fläche gehören, wäre es vom übrigen
Flächeninneren getrennt. Eine solche Insel braucht eine eigene Einzelfläche
([§2.8.13.1, S. 51–52](https://www.interlis.ch/download/interlis2/ili2-refman_2006-04-13_d.pdf#page=51)
und [§2.8.13.2, S. 54](https://www.interlis.ch/download/interlis2/ili2-refman_2006-04-13_d.pdf#page=54)).

Der XTF-Reader liest die Ränder in der gelieferten Reihenfolge. Der
Validator meldet jedes nachgewiesene verschachtelte Ringpaar mit
`GEOMETRY_HOLE_OUTSIDE_SHELL`. Der Datenpfad bezeichnet den eingeschlossenen
Innenrand, der zugehörige zweite Pfad den umschliessenden Innenrand.
ilivalidator 1.15.1 akzeptierte die
[Naturgefahren-Lieferung und die Gegenproben](https://github.com/edigonzales/interlis-validator/blob/main/docs/development/validator-data-findings.md#naturgefahren)
auch mit verschachtelten Innenrändern.

## Zeichenvorrat von Textwerten in XTF

<a id="xtf-decision-45"></a>**XTF 45. Der Validator akzeptiert standardmässig zusätzliche Zeichen. `--strict-charset` meldet sie in INTERLIS 2.3 als Fehler und in INTERLIS 2.4 als Hinweis.**

**INTERLIS 2.3.** Zum Standardvorrat gehören die druckbaren ASCII-Zeichen
von 32 bis 126 und die weiteren Zeichen aus
[Anhang B, S. 98–100](https://www.interlis.ch/download/interlis2/ili2-refman_2006-04-13_d.pdf#page=98).
Die Parteien können zusätzliche Zeichen vertraglich vereinbaren. Aus der
UTF-8-Codierung lässt sich diese Vereinbarung nicht ablesen. Der Validator
nimmt im Standardmodus einen entsprechenden Kontrakt an. Wer mit
`--strict-charset` prüft, setzt den Standardvorrat ohne Erweiterungen voraus.

**INTERLIS 2.4.** Das Modell legt mit `CHARSET` fest, welche Zeichen eine
Software verarbeiten können muss. Fehlt die Angabe, gilt Anhang D.
[§3.5, S. 34](https://www.interlis.ch/download/interlis2/STAN_d_DEF_2024-04-24_eCH-0031_V2.1.0_INTERLIS_2-Referenzhandbuch.pdf#page=34)
unterscheidet diese Anforderung vom zulässigen Transferzeichenvorrat.
[Anhang D, S. 134](https://www.interlis.ch/download/interlis2/STAN_d_DEF_2024-04-24_eCH-0031_V2.1.0_INTERLIS_2-Referenzhandbuch.pdf#page=134)
sieht bei der Verarbeitung eines Zeichens ausserhalb dieses Vorrats einen
Ersatz mit optionalem Hinweis vor und schliesst eine Fehlermeldung aus.
Für die Prüfung bleibt der gelieferte Wert erhalten. Nur im strengen Modus
gibt der Validator den Hinweis aus.

Beide Modi prüfen die [Steuerzeichen gemäss XTF 42](#xtf-decision-42),
die Textlänge und die sonstigen Typregeln. Der Reader decodiert den
Transfer in beiden Fällen gleich. Die Prüfung normalisiert den Text
nicht. So unterscheidet sie `ü` (U+00FC) von `u` mit nachfolgendem
U+0308. Das zeigen die [Solothurner Gegenproben](https://github.com/edigonzales/interlis-validator/blob/main/docs/development/validator-data-findings.md#zeichenvorrat).

## Kardinalitäten bei unvollständigen Beziehungen

<a id="xtf-decision-46"></a>**XTF 46. Ein unklarer Beziehungsteilnehmer lässt nur die Kardinalitätsprüfungen offen, deren Ergebnis von ihm abhängt.**

**Normgrundlage.** Für eine Rolle zählt man die verschiedenen Zielobjekte
bei festgehaltenen Teilnehmern aller übrigen Rollen. Für die Assoziation
selbst zählt man die Beziehungen mit derselben vollständigen Kombination
von Teilnehmern. Zwei Links zwischen denselben Objekten können also die
Kardinalität der Assoziation verletzen, obwohl die Anzahl verschiedener
Rollenziele stimmt. Das gilt nach
[INTERLIS 2.3 §2.7.3, S. 36](https://www.interlis.ch/download/interlis2/ili2-refman_2006-04-13_d.pdf#page=36)
und [INTERLIS 2.4 §3.7.3, S. 45](https://www.interlis.ch/download/interlis2/STAN_d_DEF_2024-04-24_eCH-0031_V2.1.0_INTERLIS_2-Referenzhandbuch.pdf#page=45).

**Entscheidung für die Fehlerbehandlung.** Der Validator prüft unabhängige
Beziehungen im selben Basket weiter. Fehlt in einem vollständigen Bestand
ein obligatorischer Verweis, ist die Untergrenze verletzt. Ist ein Verweis
vorhanden, sein Ziel aber unklar, bleibt die betroffene Zählung offen,
soweit der bekannte Teil keine Entscheidung erlaubt.

- Eine bereits überschrittene Obergrenze bleibt eine Verletzung.
- Ohne Obergrenze genügt eine bereits erreichte Mindestzahl. Die reine
  Anzahl erfüllt `{0..*}` immer. Referenzen und Reihenfolge werden separat geprüft.
- Eine unterschrittene Mindestzahl ist erst bei vollständiger Zählung
  nachgewiesen. Bei einer mehrstelligen Beziehung kommt es auf die
  konkrete Kombination der übrigen Teilnehmer an.

Fehlt in XTF 2.3 allein die Ziel-`BID`, bleibt die Referenz gemäss
[XTF 38](#xtf-decision-38) fehlerhaft. Ist das Ziel eindeutig identifiziert,
typgerecht und über die externe Rolle im anderen Basket zulässig, zählt
es für die Kardinalität. Das macht die Referenz für Objektpfade nicht
gültig. Für ein fehlendes, mehrdeutiges oder unzulässiges Ziel gilt diese
Ausnahme nicht. Die [Gegenproben zur Nutzungsplanung](https://github.com/edigonzales/interlis-validator/blob/main/docs/development/validator-data-findings.md#kardinalitäten-in-der-nutzungsplanung)
zeigen den Unterschied an derselben Lieferung.

## Vollständigkeit bei geerbten Eindeutigkeitsbedingungen

<a id="xtf-decision-47"></a>**XTF 47. Für eine geerbte Eindeutigkeitsbedingung zählen die Objekte aller konkreten Unterklassen gemeinsam. Die Basisklasse braucht keinen eigenen Transferdeskriptor.**

**Normgrundlage.** Die abstrakte Klasse `INTERLIS.METAOBJECT` verlangt
`UNIQUE Name` nach [INTERLIS 2.3 §2.10.3, S. 58](https://www.interlis.ch/download/interlis2/ili2-refman_2006-04-13_d.pdf#page=58)
und [INTERLIS 2.4 §3.10.3, S. 76](https://www.interlis.ch/download/interlis2/STAN_d_DEF_2024-04-24_eCH-0031_V2.1.0_INTERLIS_2-Referenzhandbuch.pdf#page=76).
Die Bedingung gilt global, also auch über Basketgrenzen hinweg
([2.3 §2.11, S. 60](https://www.interlis.ch/download/interlis2/ili2-refman_2006-04-13_d.pdf#page=60)
und [2.4 §3.11, S. 78](https://www.interlis.ch/download/interlis2/STAN_d_DEF_2024-04-24_eCH-0031_V2.1.0_INTERLIS_2-Referenzhandbuch.pdf#page=78)).

**Entscheidung für die Validierung.** Der Validator beurteilt die
Vollständigkeit im vereinbarten Prüfumfang. Fehlt der Basisklasse ein
eigener Transferdeskriptor, kann der Transferplan ihre Objektmenge über
die übertragbaren Unterklassen bestimmen. Ob in der Lieferung tatsächlich
Instanzen vorkommen, entscheidet dabei nicht über die Vollständigkeit.

- Bei vollständigem Bestand erfüllt auch eine leere Objektmenge die
  anwendbare Eindeutigkeitsbedingung (`SATISFIED`).
- Bei einem Teilbestand oder einem als unvollständig gekennzeichneten
  Basket bleibt die globale Aussage ohne nachgewiesenes Duplikat offen
  (`NO_VIOLATION_IN_AVAILABLE_SCOPE`).
- Ein nachgewiesenes Duplikat verletzt die Bedingung in beiden Fällen
  (`VIOLATED`). Der Validator meldet `DATASET_UNIQUE_DUPLICATE` mit
  beiden Objektstellen.

Die [Gegenproben mit DMAV, CoordSys und Fruchtfolgeflächen](https://github.com/edigonzales/interlis-validator/blob/main/docs/development/validator-data-findings.md#eindeutigkeit-von-metaobjektnamen)
decken beide Sprachversionen ab.

## Lokale Datenwerte

Der Validator zählt TEXT und MTEXT gemäss 2.3 §2.8.1 und 2.4 §3.8.1
mit Unicode 17.0.0. Die Länge entspricht der Zahl der Zeichen mit
kanonischer Kombinationsklasse 0 nach kanonischer Zerlegung. Ein Wert mit
Länge 0 ist fachlich undefiniert. Die TEXT-/MTEXT-Steuerzeichenregel gilt unabhängig vom Repertoire.
Für den Zeichenvorrat gilt [XTF 45](#xtf-decision-45). NAME folgt den reservierten Wörtern
der Sprachversion, URI der URI-Syntax von RFC 2396 ohne Netzwerkzugriff.

Numerische Transferwerte werden unverändert gegen inklusive Modellgrenzen
verglichen. Höhere Genauigkeit führt innerhalb des Bereichs zu keinem
Datenfehler (2.3 §3.3.11.4, 2.4 §4.3.11.4). Die Prüfung rundet keinen
Transferwert und rechnet keine Einheiten um.

Lokale Geometrieprüfungen verwenden die Achsenbereiche der wirksamen
Domäne und die deklarierten Standardsegmentformen. Eine konkrete Erweiterung
einer generischen Domäne behält ihre eigenen Achsen. Basket-Bindungen
konkretisieren generische Verwendungen. Gelieferte Bogenradien bleiben
unverändert und werden als ungeprüfter Teil der Geometrieregel ausgewiesen.

Eine vollständig lokal ausführbare MANDATORY-Bedingung, die wegen ihrer
Daten fachlich undefiniert ist, gilt nach 2.4 §3.12 als erfüllt. In 2.3
gilt das für die belegte ilivalidator-1.15.0-Kompatibilität von Vergleichen
mit undefiniertem Operand. Der Bericht kennzeichnet diese Fälle separat.
Nicht unterstützte Ausdrücke (unter anderem Funktionsaufrufe, Fremdobjektpfade
und Division) und fehlender Laufzeitkontext bleiben als ungeprüft erkennbar.

`UNIQUE (LOCAL)` prüft die über den gebundenen Präfix erreichbaren BAG-/LIST-
Strukturen pro Besitzerinstanz (2.3 und 2.4 §3.12). Geerbte Felder werden über
die effektiven Slots gelesen. Schlüssel aus Text, Zahlen, Aufzählungen,
Ausrichtungen und BOOLEAN werden in Deklarationsreihenfolge verglichen.
Zahlen mit gleichem exaktem Wert kollidieren auch bei unterschiedlicher
Schreibweise. Ein Element mit einer undefinierten Komponente, einschliesslich
TEXT mit normativer Länge null, nimmt nicht am Vergleich teil. Die Diagnose enthält den Pfad der
späteren Stelle sowie die Vorkommensindizes beider Stellen. Der Index endet
mit der Prüfung des Besitzers. WHERE, andere Schlüsseltypen, geometrische
Linienattribute in 2.3 und nicht unterstützte Pfade erscheinen als
ungeprüfte Regeln. Globales und basketweites UNIQUE bleiben ausserhalb des
lokalen Prüfumfangs.

## Quellen

[norm23]: https://www.interlis.ch/download/interlis2/ili2-refman_2006-04-13_d.pdf
[ref-norm23-p171]: https://www.interlis.ch/download/interlis2/ili2-refman_2006-04-13_d.pdf#page=171
[ref-norm23-p186]: https://www.interlis.ch/download/interlis2/ili2-refman_2006-04-13_d.pdf#page=186
[norm24]: https://www.interlis.ch/download/interlis2/STAN_d_DEF_2024-04-24_eCH-0031_V2.1.0_INTERLIS_2-Referenzhandbuch.pdf
[ref-norm24-p212]: https://www.interlis.ch/download/interlis2/STAN_d_DEF_2024-04-24_eCH-0031_V2.1.0_INTERLIS_2-Referenzhandbuch.pdf#page=212
[ref-norm24-p229]: https://www.interlis.ch/download/interlis2/STAN_d_DEF_2024-04-24_eCH-0031_V2.1.0_INTERLIS_2-Referenzhandbuch.pdf#page=229
[chbase-administrative-units]: https://models.geo.admin.ch/CH/CHBase_Part4_ADMINISTRATIVEUNITS_V2.ili
[ref-norm23-p28]: https://www.interlis.ch/download/interlis2/ili2-refman_2006-04-13_d.pdf#page=28
[ref-norm23-p26]: https://www.interlis.ch/download/interlis2/ili2-refman_2006-04-13_d.pdf#page=26
[ref-norm24-p32]: https://www.interlis.ch/download/interlis2/STAN_d_DEF_2024-04-24_eCH-0031_V2.1.0_INTERLIS_2-Referenzhandbuch.pdf#page=32
[ref-norm23-p41]: https://www.interlis.ch/download/interlis2/ili2-refman_2006-04-13_d.pdf#page=41
[ref-norm24-p52]: https://www.interlis.ch/download/interlis2/STAN_d_DEF_2024-04-24_eCH-0031_V2.1.0_INTERLIS_2-Referenzhandbuch.pdf#page=52
[ref-norm23-p24]: https://www.interlis.ch/download/interlis2/ili2-refman_2006-04-13_d.pdf#page=24
[ref-norm24-p28]: https://www.interlis.ch/download/interlis2/STAN_d_DEF_2024-04-24_eCH-0031_V2.1.0_INTERLIS_2-Referenzhandbuch.pdf#page=28
[ref-norm23-p56]: https://www.interlis.ch/download/interlis2/ili2-refman_2006-04-13_d.pdf#page=56
[ref-norm24-p73]: https://www.interlis.ch/download/interlis2/STAN_d_DEF_2024-04-24_eCH-0031_V2.1.0_INTERLIS_2-Referenzhandbuch.pdf#page=73
[ref-norm23-p31]: https://www.interlis.ch/download/interlis2/ili2-refman_2006-04-13_d.pdf#page=31
[ref-norm24-p39]: https://www.interlis.ch/download/interlis2/STAN_d_DEF_2024-04-24_eCH-0031_V2.1.0_INTERLIS_2-Referenzhandbuch.pdf#page=39
[ref-norm23-p30]: https://www.interlis.ch/download/interlis2/ili2-refman_2006-04-13_d.pdf#page=30
[ref-norm24-p36]: https://www.interlis.ch/download/interlis2/STAN_d_DEF_2024-04-24_eCH-0031_V2.1.0_INTERLIS_2-Referenzhandbuch.pdf#page=36
[ref-norm24-p38]: https://www.interlis.ch/download/interlis2/STAN_d_DEF_2024-04-24_eCH-0031_V2.1.0_INTERLIS_2-Referenzhandbuch.pdf#page=38
[ref-norm23-p27]: https://www.interlis.ch/download/interlis2/ili2-refman_2006-04-13_d.pdf#page=27
[ref-norm24-p33]: https://www.interlis.ch/download/interlis2/STAN_d_DEF_2024-04-24_eCH-0031_V2.1.0_INTERLIS_2-Referenzhandbuch.pdf#page=33
[ref-norm23-p38]: https://www.interlis.ch/download/interlis2/ili2-refman_2006-04-13_d.pdf#page=38
[ref-norm24-p48]: https://www.interlis.ch/download/interlis2/STAN_d_DEF_2024-04-24_eCH-0031_V2.1.0_INTERLIS_2-Referenzhandbuch.pdf#page=48
[ref-norm24-p87]: https://www.interlis.ch/download/interlis2/STAN_d_DEF_2024-04-24_eCH-0031_V2.1.0_INTERLIS_2-Referenzhandbuch.pdf#page=87
[ref-norm24-p122]: https://www.interlis.ch/download/interlis2/STAN_d_DEF_2024-04-24_eCH-0031_V2.1.0_INTERLIS_2-Referenzhandbuch.pdf#page=122
[ref-norm24-p77]: https://www.interlis.ch/download/interlis2/STAN_d_DEF_2024-04-24_eCH-0031_V2.1.0_INTERLIS_2-Referenzhandbuch.pdf#page=77
[ref-norm23-p60]: https://www.interlis.ch/download/interlis2/ili2-refman_2006-04-13_d.pdf#page=60
[ref-norm24-p78]: https://www.interlis.ch/download/interlis2/STAN_d_DEF_2024-04-24_eCH-0031_V2.1.0_INTERLIS_2-Referenzhandbuch.pdf#page=78
[ref-norm23-p50]: https://www.interlis.ch/download/interlis2/ili2-refman_2006-04-13_d.pdf#page=50
[ref-norm24-p64]: https://www.interlis.ch/download/interlis2/STAN_d_DEF_2024-04-24_eCH-0031_V2.1.0_INTERLIS_2-Referenzhandbuch.pdf#page=64
[ref-norm23-p35]: https://www.interlis.ch/download/interlis2/ili2-refman_2006-04-13_d.pdf#page=35
[ref-norm23-p34]: https://www.interlis.ch/download/interlis2/ili2-refman_2006-04-13_d.pdf#page=34
[ref-norm23-p59]: https://www.interlis.ch/download/interlis2/ili2-refman_2006-04-13_d.pdf#page=59
[ref-norm23-p69]: https://www.interlis.ch/download/interlis2/ili2-refman_2006-04-13_d.pdf#page=69
[ref-norm24-p91]: https://www.interlis.ch/download/interlis2/STAN_d_DEF_2024-04-24_eCH-0031_V2.1.0_INTERLIS_2-Referenzhandbuch.pdf#page=91
[ref-norm24-p41]: https://www.interlis.ch/download/interlis2/STAN_d_DEF_2024-04-24_eCH-0031_V2.1.0_INTERLIS_2-Referenzhandbuch.pdf#page=41
[ref-norm23-p25]: https://www.interlis.ch/download/interlis2/ili2-refman_2006-04-13_d.pdf#page=25
[ref-norm24-p29]: https://www.interlis.ch/download/interlis2/STAN_d_DEF_2024-04-24_eCH-0031_V2.1.0_INTERLIS_2-Referenzhandbuch.pdf#page=29
[ref-norm23-p46]: https://www.interlis.ch/download/interlis2/ili2-refman_2006-04-13_d.pdf#page=46
[ref-norm24-p59]: https://www.interlis.ch/download/interlis2/STAN_d_DEF_2024-04-24_eCH-0031_V2.1.0_INTERLIS_2-Referenzhandbuch.pdf#page=59
[ref-norm23-p23]: https://www.interlis.ch/download/interlis2/ili2-refman_2006-04-13_d.pdf#page=23
[ref-norm24-p27]: https://www.interlis.ch/download/interlis2/STAN_d_DEF_2024-04-24_eCH-0031_V2.1.0_INTERLIS_2-Referenzhandbuch.pdf#page=27
[ref-norm23-p64]: https://www.interlis.ch/download/interlis2/ili2-refman_2006-04-13_d.pdf#page=64
[ref-norm24-p83]: https://www.interlis.ch/download/interlis2/STAN_d_DEF_2024-04-24_eCH-0031_V2.1.0_INTERLIS_2-Referenzhandbuch.pdf#page=83
[ref-norm23-p33]: https://www.interlis.ch/download/interlis2/ili2-refman_2006-04-13_d.pdf#page=33
[ref-norm23-p65]: https://www.interlis.ch/download/interlis2/ili2-refman_2006-04-13_d.pdf#page=65
[ref-norm24-p86]: https://www.interlis.ch/download/interlis2/STAN_d_DEF_2024-04-24_eCH-0031_V2.1.0_INTERLIS_2-Referenzhandbuch.pdf#page=86
[ref-norm23-p55]: https://www.interlis.ch/download/interlis2/ili2-refman_2006-04-13_d.pdf#page=55
[ref-norm24-p72]: https://www.interlis.ch/download/interlis2/STAN_d_DEF_2024-04-24_eCH-0031_V2.1.0_INTERLIS_2-Referenzhandbuch.pdf#page=72
[ref-norm23-p51]: https://www.interlis.ch/download/interlis2/ili2-refman_2006-04-13_d.pdf#page=51
[ref-norm24-p66]: https://www.interlis.ch/download/interlis2/STAN_d_DEF_2024-04-24_eCH-0031_V2.1.0_INTERLIS_2-Referenzhandbuch.pdf#page=66
[ref-norm24-p8]: https://www.interlis.ch/download/interlis2/STAN_d_DEF_2024-04-24_eCH-0031_V2.1.0_INTERLIS_2-Referenzhandbuch.pdf#page=8
[ref-norm23-p71]: https://www.interlis.ch/download/interlis2/ili2-refman_2006-04-13_d.pdf#page=71
[ref-norm24-p92]: https://www.interlis.ch/download/interlis2/STAN_d_DEF_2024-04-24_eCH-0031_V2.1.0_INTERLIS_2-Referenzhandbuch.pdf#page=92
[ref-norm24-p31]: https://www.interlis.ch/download/interlis2/STAN_d_DEF_2024-04-24_eCH-0031_V2.1.0_INTERLIS_2-Referenzhandbuch.pdf#page=31
[ref-norm24-p104]: https://www.interlis.ch/download/interlis2/STAN_d_DEF_2024-04-24_eCH-0031_V2.1.0_INTERLIS_2-Referenzhandbuch.pdf#page=104
[ref-norm24-p112]: https://www.interlis.ch/download/interlis2/STAN_d_DEF_2024-04-24_eCH-0031_V2.1.0_INTERLIS_2-Referenzhandbuch.pdf#page=112

### Topologie und Bogenradius

XTF-2.3-Radien kodieren die Umlaufrichtung im Vorzeichen (positiv im
Uhrzeigersinn, 2.3 §3.3.11.12). In XTF 2.4 muss der Radius positiv
sein und der Zwischenpunkt wählt den Bogen (2.4 §3.8.12.2 und
§4.3.11.14). Die neutrale Darstellung bewahrt Zahl und Konvention.
Der XTF-2.4-Reader erhält numerisch dekodierbare nichtpositive Radien.
Die Engine bewertet sie fachlich als ungültig, und der Writer weist
sie zurück. Bei explizitem Radius prüft die Engine zuerst, ob der
Durchmesser die Sehne aufnehmen kann. Bei signiertem Radius kann der
Zwischenpunkt innerhalb der erlaubten Abweichung auch auf der anderen
Seite der Sehne liegen. Ein verwendbarer Bogen bleibt auch bei kleiner
Pfeilhöhe analytisch. Die Werteprüfung bewahrt den ursprünglichen
Transferwert. Die implizite Spurbreite in INTERLIS 2.4 ist die exakte
Rasterweite geteilt durch die Quadratwurzel von zwei. Die
Bogenoverlap-Prüfung schliesst die Gleichheit ein.

AREA-Prüfungen verwenden die wirksame Attributdeklaration und
vergleichbare Koordinatentypen. Restflächen sind zulässig. Die
WithoutGaps-Varianten prüfen begrenzte unbelegte Regionen innerhalb
einer abgeschlossenen Auswahl. Bei den Standardfunktionen gilt für
Vergleiche in einer heterogenen Menge die grösste wirksame
Überlappungstoleranz ausgewählter Halter nach ilivalidator 1.15.1.
Jeder Einzelwert behält seine eigene Toleranz.

Für die modell-deklarierten Funktionen `INTERLIS_ext.areAreas2/3`
bindet der Compiler literale TEXT-Pfade an ihre Starttypen. Bei
`SurfaceBag = UNDEFINED` bilden die Flächen des übergebenen Objekts
bzw. der Objektmenge eine gemeinsame Prüfgruppe. Bei gesetztem
`SurfaceBag` bildet jedes erreichte Strukturelement eine eigene Gruppe,
wie in der Erweiterungsbeschreibung festgelegt. ilivalidator 1.15.1
fasst im Standardmodus die Flächen in diesem zweiten Fall zusammen.
Die Originalfälle `RSU.T18a–e` und `RSU.T19a–e` verwenden
`SurfaceBag = UNDEFINED`.
[Beschreibung von INTERLIS_ext](https://www.interlis.ch/download/interlis2/INTERLIS_ext_d.pdf) ·
[Flächenprüfung in iox-ili 1.24.6](https://github.com/claeis/iox-ili/blob/31163d966981731ca7e82d9f80a10156bba34d7b/src/main/java/ch/interlis/iox_j/validator/Validator.java#L2623)

Der Kurvenpfad verwendet mathematische Kreisprimitive und JTS-Primitive
für Orientierung, Kreismittelpunkt, Geradenschnitt und räumliche Indizes.
Die iox-ili-1.24.6-Quellen und die jeweiligen Fixes dienten als
Vergleich. Aus iox-ili wurde kein Quellcode übernommen.
