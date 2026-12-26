<p align="center">
  <img src="docs/logo.svg" width="128" alt="Leaf logo">
</p>

<h1 align="center">Leaf</h1>

<p align="center">
  A small document viewer for Android 8.0 and later.<br>
  No ads or accounts, and your documents never leave the phone.
</p>

<p align="center">
  <a href="https://github.com/tanvirCF/leaf/releases/latest"><b>Download the latest APK</b></a>
</p>

<p align="center">
  <a href="docs/leaf.mp4"><img src="docs/leaf.webp" width="800" alt="Leaf opening Word, PDF, Excel and PowerPoint files, finding a line and switching to dark mode"></a>
  <br>
  <a href="docs/leaf.mp4">Watch the video with sound</a> (32 seconds)
</p>

## Screenshots

<p align="center">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/1_home.png" width="24%" alt="Home screen with a list of recent files">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/2_pdf.png" width="24%" alt="A PDF with its page number">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/3_word.png" width="24%" alt="A Word document with a picture, a list and a table">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/4_excel.png" width="24%" alt="An Excel sheet with column and row headings">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/5_powerpoint.png" width="24%" alt="PowerPoint slides in one scrolling list">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/6_search.png" width="24%" alt="A search result highlighted in a Word document">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/7_dark.png" width="24%" alt="The Word document in dark mode">
</p>

## Formats

| Format | What you get |
|---|---|
| PDF | Continuous scrolling, pinch and double-tap zoom, search, text copying, links, go to page, password-protected files |
| DOCX | Text that reflows to the screen, with styles, lists, tables, images, links and footnotes |
| XLSX | One tab per sheet, number and date formats, merged cells |
| PPTX | Slides with theme colours, text, shapes, pictures and tables |
| Markdown, CSV, text | Formatted text, tables or plain text |

Search works in every format. Leaf reopens recent files where you stopped reading. Dark mode follows the system.

In PDFs, search, copying, links and passwords need Android 15, or Android 12 to 14 with recent Google Play system
updates. Passwords are never stored.

## Not supported

- Old `.doc`, `.xls` and `.ppt` files, and password-protected Office files
- Some links inside a PDF, because Android doesn't report every kind
- Charts, SmartArt, EMF/WMF pictures, and Word headers and footers
- Editing

## Updates

When Leaf starts, it looks for a new version on this repository's Releases page, at most every six hours. It
downloads the update and shows an **Update** button on the home screen. Android asks you to allow and confirm the
first update; later ones can install without asking (Android 12 and later). This is the only thing Leaf uses the
internet for.

Each release has two APKs. Download `Leaf-<version>.apk`; the one ending in `-fdroid.apk` is for F-Droid.

The F-Droid version has no updater and no internet permission, because F-Droid installs its updates.

Versions up to 1.2.0 had another app ID, `app.leaf.viewer`, and can't update to newer ones. Install the new version,
then uninstall the old one.

## Build

Needs JDK 21 and the Android SDK (platform 37.2). Set `sdk.dir` in `local.properties`, then:

    ./gradlew testGithubDebugUnitTest assembleRelease

This writes two APKs to `app/build/outputs/apk/`:

- `github/release/` is the version for GitHub Releases. Local builds are signed with your debug key and don't look for updates.
- `fdroid/release/` is the version for F-Droid. Local builds are unsigned.

## Release

1. Raise `appVersion` and `appVersionCode` in `gradle.properties`, for example to `1.3.0` and `10300`.
2. Describe the changes in `fastlane/metadata/android/en-US/changelogs/10300.txt`, in at most 500 characters.
3. Commit and push to `main`.

GitHub Actions runs the tests, builds and signs both APKs, and publishes the release. Pushes that don't change the
version are only tested. Signing uses the repository secrets `LEAF_KEYSTORE_BASE64` and `LEAF_KEYSTORE_PASSWORD`.
Every release has to use the same key, or Android rejects the update.

F-Droid builds `Leaf-<version>-fdroid.apk` again from the tagged commit and only publishes it if the result is
identical. The workflow checks this before each release.

## Code

- `doc/` turns files into something to show. Office and text formats become HTML; PDFs use Android's `PdfRenderer`, through `PdfEngine`.
- `ui/` holds the Compose screens. HTML is shown in a WebView with JavaScript off.
- `update/` finds, downloads and installs new versions. Only the `github` flavor contains it.
- `fastlane/` holds the text and pictures for the F-Droid page.

## License

[MIT](LICENSE)
