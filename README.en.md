<p align="center">
  <a href="./README.md">Deutsch</a> · <strong>English</strong>
</p>

<p align="center">
  <img src="./docs/assets/github-banner.png" alt="eStundnzettl — time tracking from Styria. Styrian landscape in a screen-print style. German banner." width="100%" />
</p>

<p align="center">
  <strong>Track your hours offline. Share a weekly or monthly PDF timesheet.</strong><br>
  Android 8.0+ · English &amp; German · Free · No ads, subscriptions or app account
</p>

<p align="center">
  <a href="https://play.google.com/store/apps/details?id=com.estundnzettl.app"><img src="./docs/assets/button-play-en.svg" width="240" alt="Google Play — View on the store" /></a>
  <a href="https://github.com/D3rPaPaH0d3n/eStundnzettl/releases/latest"><img src="./docs/assets/button-release-en.svg" width="240" alt="GitHub release — Download the APK" /></a>
  <a href="https://d3rpapah0d3n.github.io/eStundnzettl/en.html"><img src="./docs/assets/button-website-en.svg" width="240" alt="Website — More about the project" /></a>
</p>

<p align="center">
  <a href="https://github.com/D3rPaPaH0d3n/eStundnzettl/releases/latest"><img src="https://img.shields.io/github/v/release/D3rPaPaH0d3n/eStundnzettl?label=GitHub%20Release&amp;color=2f6b4f" alt="Latest GitHub release" /></a>
  <a href="https://github.com/D3rPaPaH0d3n/eStundnzettl/actions/workflows/ci.yml"><img src="https://img.shields.io/github/actions/workflow/status/D3rPaPaH0d3n/eStundnzettl/ci.yml?branch=main&amp;label=CI" alt="CI status" /></a>
  <a href="./LICENSE"><img src="https://img.shields.io/badge/Source%20code-MIT-2f6b4f" alt="Source code licensed under MIT" /></a>
</p>

## From the job site to a PDF

You started at 7:00, finished at 15:30 and took a half-hour break. That’s **8 hours**. Save the job and its signed work slip with the entry. At the end of the week, check the totals and share a single PDF instead of chasing paperwork.

Built by **Markus in Styria, Austria**, for people keeping their own records, not for monitoring a team.

<p align="center">
  <img src="./docs/assets/tag-en.webp" width="205" alt="Time entry with start, end and break" />
  <img src="./docs/assets/konto-en.webp" width="205" alt="Hours worked and balance by week" />
  <img src="./docs/assets/pdf-en.webp" width="205" alt="PDF timesheet preview" />
</p>

## Which version should I use?

- **[Google Play](https://play.google.com/store/apps/details?id=com.estundnzettl.app)** is the regular Android download. Enter shifts manually or use the timer, log travel and time off, and save or share PDF reports.
- **[GitHub releases](https://github.com/D3rPaPaH0d3n/eStundnzettl/releases/latest)** provide a universal APK and its SHA-256 checksum. [5.3.0](https://github.com/D3rPaPaH0d3n/eStundnzettl/releases/tag/v5.3.0) introduced a quick start without a profile, optional guided setup and dated schedule changes that leave earlier weeks intact.
- **[Open beta on Google Play](https://play.google.com/apps/testing/com.estundnzettl.app)**: 5.4.0 adds optional time entry sync between your phone and tablet. Use the same cloud account on both devices. Back up your records before testing. [What to try](https://d3rpapah0d3n.github.io/eStundnzettl/en.html#beta).

The channels can have different versions. Check the version available to you before installing. Keep your existing installation and export a backup before changing channels.

## Everyday use

- **Record** start, finish, break, project and activity, or reuse your previous times. Add photos, work slips, travel time and overnight stays. Expenses are not calculated automatically.
- **Check** hours against your schedule, or turn off targets. Track vacation, sick leave, overtime and time off in lieu. Regional holidays are available for Austria, Germany and Switzerland. Check the calculation rules against your contract.
- **Share** a week or a month. Preview supporting pages, add an optional company logo or footer, then save or share the PDF. Check attachments before sending.

## Your data and backups

- **Local first**

  Work records stay on your device. Time tracking needs neither internet nor an app account.

  *No ads. No usage analytics.*

- **Your choice of backup**

  A local folder, your Google Drive or your Nextcloud. Automatic backups and a monthly PDF archive are configurable.

  *Nextcloud is set up in power-user mode.*

- **Open beta 5.4.0 · Optional time entry sync**

  Connect the same Drive or Nextcloud account on both devices and enable **Time entry sync** in Settings on each. Local entries appear immediately; sync runs without a startup prompt. Open the history icon when its dot shows new changes, or compare conflicting versions there. Android may defer background work.

  Only entries are synced, not attachments, settings or PDFs. Keep separate backups. An exportable local copy of your entries is made before first use. After a restore or reset, check your sync settings.

  From version 5.4.0, separately recorded shifts that overlap are shown for review in history. Until you choose, only one of the entries counts; the originals can be compared in history. Update both devices if you used the earlier sync preview. Ordinary backups include booked entries, not unresolved alternatives.

- **Documents in backups**

  The actual files are included too: **up to 15 MB in total per backup**, newest first.

  Keep separate copies of additional or larger original files. Files that were already missing before the backup need to be uploaded again.

- **No signal right now?**

  Cloud uploads are retried once a connection is available. Only **changed data** is uploaded.

  When restoring, choose your backup and review a summary first.

- **Share deliberately**

  Cloud backups and sharing reports are **your choice**. Check included receipts and personal details before sending.

**Important:** Without a separate backup, device loss or uninstalling the app can mean losing your data.

Read more in the [privacy policy](./docs/privacy.html) (German).

## 🛠️ Under the bonnet & lending a hand

The current app lives in [`native/`](./native/).

**Kotlin · Jetpack Compose · Material 3 · Room**

- **`:core`** — models, calculations and the backup format; independent of Android.

- **`:app`** — Android UI, storage, cloud connections and native PDF generation.

### Build & test locally

Use **Android Studio**, the matching **Android SDK** and **JDK 21**, as used in [CI](./.github/workflows/ci.yml).

Project conventions and build notes are in [`CLAUDE.md`](./CLAUDE.md) (German).

```sh
cd native
./gradlew :core:test :app:testBetaDebugUnitTest :app:testProdDebugUnitTest
./gradlew :app:assembleBetaDebug :app:assembleProdDebug
```

*On Windows, replace `./gradlew` with `.\gradlew.bat`.*

- **`beta`** — internal testing and open beta, including the diagnostics card in power-user mode. The default flavor.

- **`prod`** — production and GitHub releases, without the diagnostics card. Verbose debug logging is removed in release builds.

- **Coverage** — `./gradlew :core:koverHtmlReport` generates the report in `native/core/build/reports/kover/html/`.

The former Capacitor app is archived in the [`legacy/capacitor-4.5.x`](https://github.com/D3rPaPaH0d3n/eStundnzettl/tree/legacy/capacitor-4.5.x) branch.

## 💬 A question, an idea — or something playing up?

Join the [discussion](https://github.com/D3rPaPaH0d3n/eStundnzettl/discussions) for questions and ideas. Please use Issues for bugs.

If something isn’t working, these help:

- **App and Android versions**
- **Steps to reproduce**
- A **screenshot without personal information**, if useful

Prefer a direct message, or have a licensing question? **You can reach Markus by email too.**

<p align="center">
  <a href="https://github.com/D3rPaPaH0d3n/eStundnzettl/issues"><img src="./docs/assets/button-issues-en.svg" width="240" alt="Feedback &amp; ideas — Open GitHub Issues" /></a>
  <a href="mailto:project@kainer.co.at"><img src="./docs/assets/button-mail-en.svg" width="240" alt="Contact Markus — project@kainer.co.at" /></a>
</p>

## ☕ Buy the tinkerer a coffee

eStundnzettl is free — **no ads, no subscription, no catch**.

If it saves you a little paperwork, you can buy Markus a coffee:

<p align="center">
  <a href="https://revolut.me/mkainer/pocket/QAt1Q0Ntsb">
    <img src="./docs/assets/revolut-coffee.svg" width="360" alt="Buy Markus a coffee — optional support via Revolut" />
  </a>
</p>

*Entirely optional.* As we say in Styria: “Vergelt’s Gott!” — a heartfelt thank you. 😄

## 📄 License & branding

**Source code → [MIT License](./LICENSE)**

Keep the copyright notice and license text when reusing it.

**The name, logo, screenshots and branding** are excluded. See the [Trademark & Branding Policy](./TRADEMARK.md).

*Forks are welcome — with your own name and logo.*

---

<p align="center">
  Tinkered together with heart, thought and a little AI by <strong>Markus Kainer</strong>. 🌲<br />
  <em>🏔️ Damit ka Stund verloren geht! — So no hour gets lost.</em>
</p>
