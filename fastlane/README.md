# Fastlane metadata

Play Store listing texts in the layout that Fastlane's
[`supply`](https://docs.fastlane.tools/actions/supply/) action
expects. The repo includes a minimal `Fastfile` + `Appfile` and a
GitHub workflow (`update-store-listings.yml`) that uploads the
listings — APKs/AABs and changelogs continue to be handled by
`deploy-play-store.yml` and the Python script in
`.github/workflows/scripts/deploy-play.py`.

The locale files here are the **single source of truth** for listing copy.
[Store listing guide](../docs/play-store-listing.md) links to the current files.

## Layout

```
fastlane/
  metadata/
    android/
      de-DE/
        title.txt                   — ≤ 30 chars
        short_description.txt       — ≤ 80 chars
        full_description.txt        — ≤ 4000 chars
        images/
          featureGraphic.png        — 1024 × 500
          phoneScreenshots/         — ordered by filename
        changelogs/
          <versionCode>.txt         — ≤ 500 chars, one per release
      en-US/
        (same structure)
```

Changelog file names match the Android `versionCode` (not
`versionName`; both live in `native/app/build.gradle.kts`). The
oldest committed file is `251` (= `versionName 4.1.0`). Older codes
aren't committed — they correspond to development builds that were
never in Play Store production. The deploy workflow adds a new
`<code>.txt` file per language for each release (see below).

## Upload via GitHub Actions

The `Update Play Store Listings` workflow uploads the listing texts and graphics,
not changelogs. The dry run skips graphics. Trigger manually after approval:

1. Open the GitHub repo → **Actions** → **Update Play Store
   Listings** → **Run workflow**.
2. Toggle "Nur validieren, kein Upload" on for a dry-run that
   only validates the metadata against the Play Store API.
3. Hit **Run workflow** — the job decodes the existing
   `PLAY_DEPLOY_KEY_BASE64` secret (same one the deploy
   workflow uses), installs fastlane, and runs `supply` with
   `--skip_upload_apk --skip_upload_aab --skip_upload_changelogs`.
4. New translations are picked up automatically — drop a new
   `<locale>/` folder in here, push, run the workflow.

What the workflow **does not** touch:
- AAB/APK builds and signing
- Changelogs (release notes per `versionCode`)
- Track promotions (Internal/Beta/Production)
- Version bumps

## Local upload (optional)

If you have a service-account JSON locally (NOT committed):

```bash
SUPPLY_JSON_KEY=/path/to/play-key.json fastlane android update_listings
```

Or for a dry-run:

```bash
SUPPLY_JSON_KEY=/path/to/play-key.json fastlane android validate_listings
```

## Adding a new release

1. Add the release to the in-app changelog
   (`native/app/src/main/assets/changelog/changelog.de.json` and
   `changelog.en.json`) with the same `version` and a `playStoreText`
   (≤ 500 characters; its first line becomes the Play release name).
   Without `playStoreText` the workflow falls back to the previous
   release's fastlane text. Details: `docs/release-workflow.md`.
2. Run the `Deploy to Play Store` workflow. It bumps `versionCode`
   (and optionally `versionName`) in `native/app/build.gradle.kts`,
   renders the release notes with `scripts/render_release_notes.py`
   (capped at 500 characters, the Play Console limit) into
   ```
   fastlane/metadata/android/de-DE/changelogs/<newCode>.txt
   fastlane/metadata/android/en-US/changelogs/<newCode>.txt
   ```
   and commits both together.
3. If the base listing changes, edit the applicable locale files here. Do not copy release notes or listing text into the guide.

## Character-count sanity check

```bash
python3 -c "
import os, sys
MAX = {'title.txt': 30, 'short_description.txt': 80, 'full_description.txt': 4000}
for root, _, files in os.walk('fastlane/metadata/android'):
    for f in files:
        path = os.path.join(root, f)
        if not f.endswith('.txt'): continue
        txt = open(path, encoding='utf-8').read().rstrip('\n')
        limit = MAX.get(f, 500 if 'changelogs' in root else None)
        if limit is None: continue
        mark = 'OK ' if len(txt) <= limit else 'OVER'
        print(f'{mark} {path}: {len(txt)}/{limit}')
"
```
