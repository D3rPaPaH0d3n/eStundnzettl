# kAInerlei Plan

**Schreibweise:** `kAInerlei Plan` · **Duo:** Markus & Waywi · **Instagram:** [@kainerlei_plan](https://www.instagram.com/kainerlei_plan/)

**Absender, nicht Produktname.** „Eine App von kAInerlei Plan“ / “An app by kAInerlei Plan”. eStundnzettl behält sein Produktlogo, sein App-Icon, den Namen und die technischen IDs. Impressum und Datenschutz nennen weiterhin den rechtlich Verantwortlichen. Auf Instagram bleibt das Duo-Porträt die persönliche Wiedererkennung.

## Dateien

- [Wortmarke](assets/kainerlei-plan/logo.svg) auf Tannengrün für helle und dunkle Flächen. Das gerahmte Zwinker-k ist bereits der erste Buchstabe. Kein zweites k oder zusätzliches Icon davorstellen. Die grüne Trennlinie am kupfernen A gehört zum Logo.
- [Zeichen](assets/kainerlei-plan/zeichen.svg) für quadratische Flächen. Der Rahmen ist hier geschlossen. Bei 16–32 px ist das Zwinkern nur eingeschränkt erkennbar.
- [Android-Vektorgrafik](../native/app/src/main/res/drawable/kainerlei_plan.xml) mit den gleichen Pfaden wie die Wortmarke. Den Absender in der App über [StudioLogo und StudioCredit](../native/app/src/main/kotlin/com/estundnzettl/app/ui/StudioLogo.kt) einbinden, keine Bilder aus dem Netz laden.

Tannengrün `#103C32`, Creme `#FFF6E7`, Kupfer `#E6A77E`, Rahmen `#6F9589`. Seitenverhältnis und Innenabstand beibehalten.

## Einsatz

Beim ersten Start läuft „Graphit & Thock“ direkt im Absender, ohne vorgeschalteten Bildschirm oder Wartezeit. Die Markenkarte in den Einstellungen spielt den Clip beim ersten sichtbaren Verweilen noch einmal. Ein Tipp auf die Wortmarke in der Karte stoppt oder wiederholt die Animation. „Mehr über uns“ führt getrennt zur [Markenseite](https://kainer.co.at/kainerleiplan/). Der Produktlink führt weiterhin zur App.

[App-Fassung](../native/app/src/main/res/raw/kainerlei_intro.mp4): 4 Sekunden, 760 × 208, 60 Bilder/s, H.264 ohne Tonspur. Das Endbild entspricht der Wortmarke. Bei deaktivierten Systemanimationen oder fehlender Wiedergabe bleibt die Vektorgrafik sichtbar. Die beiden lokalen Merker gehören nicht ins Backup. Hilfe, Umstiegsgruß und aktuelle Neuerungen nutzen die ruhende Wortmarke. Keine Marke auf Zeitbuchungen, Firmenbriefköpfen oder exportierten Stundenzetteln.

Die Android-Storetexte liegen in `fastlane/metadata/android/`. Der kontoweite öffentliche Entwicklername ist davon getrennt und wird über die [Google Play Console](https://support.google.com/googleplay/android-developer/answer/13634081?hl=de) verwaltet. Der verifizierte rechtliche Name bleibt davon unberührt.
