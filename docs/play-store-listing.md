# Google Play store listing

Edit the files below, not a second copy of the text in this document. The locale directories also contain the ordered phone screenshots and feature graphic.

| Locale | Title (30) | Short (80) | Full (4,000) | Artwork |
| --- | --- | --- | --- | --- |
| German | [Title](../fastlane/metadata/android/de-DE/title.txt) | [Short](../fastlane/metadata/android/de-DE/short_description.txt) | [Full](../fastlane/metadata/android/de-DE/full_description.txt) | [Images](../fastlane/metadata/android/de-DE/images/) |
| English | [Title](../fastlane/metadata/android/en-US/title.txt) | [Short](../fastlane/metadata/android/en-US/short_description.txt) | [Full](../fastlane/metadata/android/en-US/full_description.txt) | [Images](../fastlane/metadata/android/en-US/images/) |

Use the **production** feature set. Check the actual Play listing and serving versions before upload: the latest GitHub release and open test can both be ahead of production. Do not promise sync while it is a beta feature. Use the existing [listing workflow](../.github/workflows/update-store-listings.yml) only with publishing approval. It is separate from build, track and release-note workflows. The dry run skips graphics; inspect them separately. The live lane replaces localized screenshots as well as text. Check both storefronts after review.

[Historical listing and 4.x release-note archive](https://github.com/D3rPaPaH0d3n/eStundnzettl/blob/d855aa4ad54c2c4595e4f73edc4cf0075a08f883/docs/play-store-listing.md)
