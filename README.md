# ELIO

**Illuminate your ideas.** Read and write on anything: web pages, PDFs, ebooks and documents.

ELIO is an Android reading app for phones and tablets with a pen.

## What works now

- Open a web page by address, or share a link to ELIO from another app. The page's own fonts, layout and scroll effects run as normal.
- Pen and highlighter in three colours and three sizes. Eraser, undo and redo. The pen writes while your fingers scroll and zoom.
- Typed text on the page, and comments behind a small marker. A side panel lists both.
- Everything is saved on the device and comes back when you reopen the page.
- Notes stay with their paragraph when the page above them grows or shrinks.

Not there yet: offline copies, PDFs, ebooks, documents, the library and sync.

## How it works

| File | Job |
| --- | --- |
| `InkWebView.kt` | The page plus the ink. Sorts pen from finger, and draws finished strokes in the same pass as the page so they cannot drift while scrolling. |
| `elio.js` | Runs inside the page. Locks the layout width and finds the paragraph nearest to a stroke. |
| `InkModel.kt`, `InkStore.kt` | The ink format, one JSON file per page. |
| `MainActivity.kt` | Connects the page, the ink and the toolbar. |

The stroke under the pen is drawn by Android's [Ink API](https://developer.android.com/develop/ui/views/touch-and-input/stylus-input/about-ink-api), which is built for low delay.

## Build

Every push builds an APK under **Actions**. Locally: `./gradlew assembleDebug` (JDK 17 and the Android SDK).
