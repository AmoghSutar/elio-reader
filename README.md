# ELIO

**Illuminate your ideas.** Read and write on anything: web pages, PDFs, ebooks and documents.

ELIO is an Android reading app for phones and tablets with a pen.

## What works now

- Open a web page by address, or share a link to ELIO from another app. The page's own fonts, layout and scroll effects run as normal.
- Pen and highlighter in three colours and three sizes. Eraser, undo and redo. The pen writes while your fingers scroll and zoom.
- Typed text on the page, and comments behind a small marker. A side panel lists both.
- A library with search, favourites, reading lists and your own categories. Pages open where you stopped.
- Save a page and it opens without internet, with its own fonts, images and scripts.
- Notes stay with their paragraph when the page above them grows or shrinks.
- Back up the whole library to one file, and restore it without losing anything already there.

Not there yet: PDFs, ebooks, documents and sync. Embedded videos and live data still need internet.

## How it works

| File | Job |
| --- | --- |
| `InkWebView.kt` | The page plus the ink. Sorts pen from finger, and draws finished strokes in the same pass as the page so they cannot drift while scrolling. |
| `elio.js` | Runs inside the page. Locks the layout width and finds the paragraph nearest to a stroke. |
| `PageSaver.kt` | Saves a page: loads it once in a hidden WebView, scrolls through it and keeps every file it asks for. |
| `OfflineCopy.kt` | Answers a saved page's requests from those files, so its scripts run as they did online. |
| `Library.kt`, `LibraryScreen.kt` | The list of pages and the home screen. |
| `Backup.kt` | Backup and restore. |
| `InkModel.kt`, `InkStore.kt` | The ink format, one JSON file per page. |
| `MainActivity.kt` | Connects the page, the ink and the toolbar. |

The stroke under the pen is drawn by Android's [Ink API](https://developer.android.com/develop/ui/views/touch-and-input/stylus-input/about-ink-api), which is built for low delay.

## Build

Every push builds an APK under **Actions**. Locally: `./gradlew assembleDebug` (JDK 17 and the Android SDK).
