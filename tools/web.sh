#!/bin/sh
# The computer version (docs/app) uses the same home screen, reading script and PDF viewer as the app.
# GitHub Pages can only publish docs/, so this copies them there. Run it after changing one of them; the build checks it.
cd "$(dirname "$0")/.." || exit 1
from=app/src/main/assets to=docs/app/shared
rm -rf "$to" && mkdir -p "$to/home" "$to/pdf" "$to/book"
cp $from/home/home.js $from/home/home.css $from/home/*.woff2 $from/home/FONT-LICENSES.txt "$to/home/"
cp -r $from/pdf/pdf.mjs $from/pdf/worker.mjs $from/pdf/viewer.js $from/pdf/viewer.css $from/pdf/cmaps $from/pdf/standard_fonts $from/pdf/PDFJS-LICENSE.txt "$to/pdf/"
cp $from/book/book.js $from/book/book.css $from/book/epub.js $from/book/unzip.js "$to/book/"
cp $from/elio.js "$to/"
