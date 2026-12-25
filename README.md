# Shelf

A local-first EPUB reader for Android, modelled on Apple Books. Point it at a folder of EPUBs and read. No accounts, no cloud, and no copying or uploading of your books.

## Features

- **Library:** scans a folder you choose (and its subfolders) for EPUBs. Shows covers, a Continue Reading card, progress per book, and a grid or list view sorted by recently read, title, author or date added. Long-press a book for its details (description, year and pages from Open Library), Recommend, and Mark as Finished. Press Back twice to leave the app.
- **Reader:** paginated reading with tap and swipe page turns, a table of contents, and a scrubber to jump anywhere. Opening a book shows its cover, then zooms into it with a blur while the first page loads.
  - Themes: Original, Sepia, Quiet and Night.
  - Fonts: the book's own, Charter, Literata, Source Serif or Sans Serif.
  - Text size, line spacing, margins, justification and hyphenation (off by default, because Android's WebView misplaces a selection handle when it's on).
  - Brightness: the sun button sets the reader's own brightness, remembered between sessions, or follows the phone's.
- **Highlights and notes:** select text to highlight it in one of five colours or add a note. The page stays still while you adjust the selection. Tap a highlight to change or delete it, and find them all, newest first, under Contents → Highlights.
- **Want to Read:** search for books by title, author or ISBN and keep a list of what to read next, with covers and descriptions saved for offline use. English editions come first, then Spanish ones. Books you already have show as In Library, matched by title and author or paired by hand. Mark any of them as finished, whether or not you have the EPUB, and they move to a Finished group.
  - Import a list from a text file, a Shelf backup, a Google Keep note, or any app's Share button (one "Title — Author" per line). Choose to merge it into your list or replace it. Imports run in the background with a progress notification, so you can keep reading, and list any books Open Library and Google Books couldn't find.
  - Export as text through the share sheet (to paste into Keep or anywhere) or as a JSON backup file. Shared text has only the books still to read; a backup keeps the finished ones too.
- **Recommend a book:** from a book's details, in the library or Want to Read. Shelf shares the cover with "Emilio recommends *Dune* by Frank Herbert" and a link. On a phone with Shelf the link opens a card with **Add to Want to Read**; without Shelf it opens a web page with the book. The book's details travel in the link itself, after the `#`, so they never reach a server.
- **Welcome and What's New:** a welcome with the main features on the first open after installing, and the release notes, newest first, on the first open after each update. Each shows once; What's New is also in the ⋮ menu.
- **Reading goals:** a daily minutes goal with a progress ring, the last 7 days, streaks, and a yearly books goal, which also counts books finished from Want to Read. Reading time is only counted while you're actually turning pages.
- **Morning reminder:** a daily notification with your goal and current book; tap it to open the book where you left off.
- **Share a quote:** select up to 400 characters and turn them into an Instagram Story image, coloured from the book's cover.

## Building

Needs JDK 21 and the Android SDK (compile SDK 37). Shelf runs on Android 8.0 (API 26) and later.

```bash
./gradlew installDebug
```

This builds a debug APK and installs it on a connected device. The APK is written to `app/build/outputs/apk/debug/app-debug.apk`. Debug builds let Chrome's DevTools inspect the reader page (`chrome://inspect`).

### Release build

To share an APK, sign it with your own key. Add the keystore details to `local.properties` (not committed):

```properties
RELEASE_STORE_FILE=/path/to/release.jks
RELEASE_STORE_PASSWORD=your-password
RELEASE_KEY_ALIAS=your-alias
```

Then run:

```bash
./gradlew assembleRelease
```

The signed APK is written to `app/build/outputs/apk/release/app-release.apk`. Updates only install over an existing copy if they're signed with the same key and have a higher `versionCode`, so keep a backup of the keystore.

### Book search

The Want to Read search uses [Open Library](https://openlibrary.org/developers/api), which needs no key. It's the only part of Shelf that uses the network, and it sends only the text you search for, the titles in a list you import or a recommendation you open, and the title and author of a library book whose details you open. Imports look books up one at a time, at most one request a second per service, and back off when a service answers 429 or 5xx.

### Recommendation links

Links look like `https://emilioobertoh.github.io/shelf/r/#k=ol:/works/OL893414W&t=Dune&a=Frank+Herbert&f=Emilio`. The site is the [emilioobertoh.github.io](https://github.com/emilioobertoh/emilioobertoh.github.io) repo (GitHub Pages): `.well-known/assetlinks.json` lists the release and debug signing fingerprints so Android opens these links in Shelf (App Links, `autoVerify`), and `shelf/r/` is the fallback page. A build signed with another key needs its fingerprint added there. To check a phone: `adb shell pm get-app-links app.shelf`; to retry: `adb shell pm verify-app-links --re-verify app.shelf`.

To also fall back to Google Books, add an API key to `local.properties` (not committed):

```properties
GOOGLE_BOOKS_KEY=your-key
```

## Built with

- Kotlin and Jetpack Compose
- [Readium Kotlin Toolkit](https://github.com/readium/kotlin-toolkit) for opening and rendering EPUBs
- Room for the library and reading history
- WorkManager for background reading list imports
- [Open Library](https://openlibrary.org) for book search and covers

## Licence

The code is under the [MIT licence](LICENSE). The bundled fonts keep their own licences, found next to them in `app/src/main/assets/fonts`.
