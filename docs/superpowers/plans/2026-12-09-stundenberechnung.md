# Stundenberechnung – Umsetzung im Teststand

**Ziel:** Beim Öffnen sieht man die geltenden Regeln, beim Antippen nur die Einstellungen zum gewählten Thema. Änderungen betreffen ausschließlich die Bedienoberfläche. Basis: Teststand `c39b45a`. [Kurzdesign](../specs/2026-12-09-stundenberechnung.md).

**Beispielansicht** (Werte dienen nur zur Illustration):

- Wochenstunden: **38,5 Stunden**
- Überstunden: **Mehrarbeit und Überstunden getrennt**
- Arbeit und Krankenstand am selben Tag: **Krankenstunden nur bis zur geplanten Zeit** ⓘ
- Zeitausgleich: **Übertrag in den nächsten Monat aktiv**
- Pausen, Urlaub und Feiertage: jeweils einen eigenen Bereich öffnen

Hinter dem ⓘ zur gezeigten Krankenregel: „8 Stunden geplant, 3 gearbeitet: Bis zu 5 Krankenstunden zählen dazu.“ Bei einer anderen Regel darf dieses Beispiel nicht als deren Ergebnis erscheinen.

## Umsetzung und Prüfung

1. [x] **Übersicht statt Sammelformular.** In `native/app/src/main/kotlin/com/estundnzettl/app/ui/settings/CalculationSection.kt` die doppelte Regelübersicht und den Sammelknopf „Erweitert“ durch gezielt aufklappbare Themen ersetzen. Die Wochenstunden bleiben eine Anzeige, keine neue Einstellung. Bestehende Editoren und Speicheraufrufe wiederverwenden. Der einfache Modus erhält keine bisher ausgeblendeten Kontoeinstellungen.
2. [x] **Kurze Texte, gezielte Hilfe.** Regelzustände in `native/app/src/main/assets/i18n/{de,en}.json` passend zur tatsächlichen Auswahl formulieren. Keine Absätze unter jedem Feld. Hilfen nur auf Anforderung; ungültige Eingaben und ihre Korrektur bleiben am Feld sichtbar.
3. [x] **Vor der Neuberechnung bestätigen.** Sichtbarer Text: „Zettl prüft auch frühere Einträge und korrigiert die berechnete Dauer, wenn sie abweicht.“ Erst die Bestätigung ruft `onRecalculate()` auf. Abbrechen oder Zurück ändert nichts.
4. [x] **Kurzer Android-Test.** Mit fiktiven Daten prüfen: Status und Wochenstunden stimmen; „Pausen“ öffnet keine Urlaubsfelder; die Krankenregel zeigt das passende Beispiel; auch bei großer Schrift bleiben die Schaltflächen erreichbar. Bestätigen und Abbrechen getrennt prüfen. Rechenkern und Datenformat bleiben unverändert.

**Grenze:** Andere Einstellungsbereiche, neues Widget und Veröffentlichung sind nicht Teil dieses ersten Schritts.

Lokal geprüft: Android-Emulator, 150 % Schrift, drei Krankenregeln, isolierte Themen, Abbrechen/Zurück/Bestätigen; 34 Android-Tests erfolgreich.
