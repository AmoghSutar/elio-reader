# ELIO

**Illuminate your ideas.** Read and write on anything: web pages, PDFs, ebooks and documents.

ELIO is an Android reading app for phones and tablets with a pen.

**[Download the newest version](https://github.com/AmoghSutar/elio-reader/releases/latest)** (Android 10 or later). After that, ELIO updates itself.

## What works now

- Web pages with their own fonts, layout and scroll effects, saved so they open without internet.
- PDFs, HTML and text files. Word, Excel and PowerPoint files become PDFs through your own Google Drive.
- Pen, highlighter, typed text and comments on all of them, with undo and redo. The pen writes while your fingers scroll and zoom.
- Notes stay with their paragraph when the page above them grows or shrinks.
- A library with covers, groups, favourites, reading lists and search. Everything opens where you stopped.
- Sync between devices through a folder on your own Google Drive. ELIO can only see files it made there.
- A floating toolbar that docks to any edge, folds into one button and ignores a resting hand.
- Dark and light, and a dark mode for the pages themselves. Backup to one file.

Not there yet: ebooks and the Windows page.

## How it works

| File | Job |
| --- | --- |
| `InkWebView.kt` | The page plus the ink. Sorts pen from finger, and draws finished strokes in the same pass as the page so they cannot drift while scrolling. |
| `elio.js` | Runs inside the page. Locks the layout width and finds the paragraph nearest to a stroke. |
| `PageSaver.kt` | Saves a page: loads it once in a hidden WebView, scrolls through it and keeps every file it asks for. |
| `OfflineCopy.kt` | Answers a saved page's requests from those files, so its scripts run as they did online. |
| `Library.kt`, `HomeScreen.kt`, `assets/home` | The list of items, and the home screen, which is a small web page inside the app. |
| `Docs.kt`, `assets/pdf` | Imported files. Each gets an address of its own, so it is read and written on like a web page. PDFs use [PDF.js](https://mozilla.github.io/pdf.js/). |
| `SyncEngine.kt`, `Merge.kt`, `DeviceFiles.kt` | Sync. Knows what both sides had last time, so a deletion is not mistaken for something new. Tested with hundreds of random stories on three simulated devices. |
| `DriveClient.kt`, `GoogleAccount.kt` | Google Drive and signing in. |
| `ToolPalette.kt` | The floating toolbar. |
| `Updater.kt` | Finds a newer release here, checks it and installs it. |
| `Backup.kt` | Backup and restore. |
| `InkModel.kt`, `InkStore.kt` | The ink format, one JSON file per page. |
| `MainActivity.kt` | Connects the page, the ink and the toolbar. |

The stroke under the pen is drawn by Android's [Ink API](https://developer.android.com/develop/ui/views/touch-and-input/stylus-input/about-ink-api), which is built for low delay.

## Build

Every push builds an APK under **Actions**. A new version number on `main` becomes a release. Locally: `./gradlew assembleDebug` (JDK 17 and the Android SDK).

## Google sign-in

Sync needs an OAuth client of type Android in Google Cloud, with the package name `io.github.amoghsutar.elio` and the SHA-1 of the signing certificate, and the Google Drive API switched on. The only permission used is `drive.file`.
