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

## Screenshots

<table align="center">
  <tr>
    <td align="center"><img src="docs/screenshots/home.png" width="240" alt="Home screen with a list of recent files"></td>
    <td align="center"><img src="docs/screenshots/pdf.png" width="240" alt="A PDF with its page number"></td>
    <td align="center"><img src="docs/screenshots/word.png" width="240" alt="A Word document with a picture, lists and a table"></td>
  </tr>
  <tr>
    <td align="center">Recent files</td>
    <td align="center">PDF</td>
    <td align="center">Word</td>
  </tr>
  <tr>
    <td align="center"><img src="docs/screenshots/excel.png" width="240" alt="An Excel sheet with column and row headings"></td>
    <td align="center"><img src="docs/screenshots/powerpoint.png" width="240" alt="PowerPoint slides in one scrolling list"></td>
    <td align="center"><img src="docs/screenshots/dark.png" width="240" alt="The Word document in dark mode"></td>
  </tr>
  <tr>
    <td align="center">Excel</td>
    <td align="center">PowerPoint</td>
    <td align="center">Dark mode</td>
  </tr>
</table>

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

## Build

Needs JDK 21 and the Android SDK (platform 37.2). Set `sdk.dir` in `local.properties`, then:

    ./gradlew testDebugUnitTest assembleRelease

The APK is written to `app/build/outputs/apk/release/`. Local builds are signed with your debug key and don't look
for updates.

## Release

1. Raise `appVersion` in `gradle.properties`, for example to `1.3.0`.
2. Commit and push to `main`.

GitHub Actions runs the tests, builds and signs the APK, and publishes the release. Pushes that don't change the
version are only tested. Signing uses the repository secrets `LEAF_KEYSTORE_BASE64` and `LEAF_KEYSTORE_PASSWORD`.
Every release has to use the same key, or Android rejects the update.

## Code

- `doc/` turns files into something to show. Office and text formats become HTML; PDFs use Android's `PdfRenderer`, through `PdfEngine`.
- `ui/` holds the Compose screens. HTML is shown in a WebView with JavaScript off.
- `update/` finds, downloads and installs new versions.

## License

[MIT](LICENSE)
