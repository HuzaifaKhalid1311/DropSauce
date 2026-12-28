# Changelog

## Unreleased

### New
- Silent auto-update for the app, only on Wi-Fi and when you're not using it (settings > about, GitHub version only)
- Extensions now auto-update too (GitHub version only)
- What's new page after every update
- Guided reading through speech bubbles and narration boxes (reader menu, hold a bubble to zoom)
- Random button in favourites, picking an unfinished title from your current tab (3-dot menu)
- Open manga and novel links straight in the app (paste text with a link in search, share it, or tap it)
- Novel TTS can start reading from any sentence (reader menu)
- Blank page between chapters, page swipe friction, clearer chapter popup and new dock buttons in the reader (settings > reader)
- Option to use your device's system font (settings > appearance)

### Improved
- Favourites and history show chapters read and status in list modes, with a manga/novel filter and an option to remember filters (settings > appearance)
- Section headers stay at the top while you scroll, and more pages have a scrollbar
- Tablet and landscape layouts, with smoother side menu resizing and wide images filling two-page mode
- Floating controls for autoscroll, TTS and guided reading (swipe sideways to collapse). Autoscroll stays enabled but starts paused
- Novel reader menu remembers the last tab you opened
- Redesigned update screen, matching the changelog with live download progress (GitHub version only)
- Full translations for all 22 languages
- Faster and lighter all round: jump anywhere in favourites, history and the feed, and reopen recent chapters without waiting
- Alternative titles from extensions, shown in details and used in search
- Novel plugins show chapter dates, support more filters and site logins, and refresh long chapter lists faster
- Redesigned downloads, bookmarks and storage pages, with Active/History tabs, continuing cancelled downloads and instant pause (6-title queue, 2 per extension)
- Downloaded files keep spaces, symbols and non-English letters in their names
- Redesigned extension pages, manager and stores, with store icons, select all, language switching and failed extensions in global search
- Redesigned chapters, pages and bookmarks sheet, with reversing also applying to Pages
- Discord status without signing in, no more account token or flagged accounts (settings > services, needs an up-to-date Discord app)
- Crop pages removes borders more reliably, black ones too
- Peeking mode shows the chapter name alongside a Peeking badge in the reader
- Marking a title completed on a tracker sets chapters read to the total

### Fixed
- App lock being skipped when quickly reopening the app or returning from recents
- Chapters hanging on mobile data, or when your DNS over HTTPS provider is down
- Cloudflare checks being slow, failing for no reason or closing the app
- One failed title or chapter stopping the whole bulk download
- Downloads getting stuck on captchas, showing wrong progress or saving the whole title instead of the first few chapters (new solve button)
- Chapters asking you to refresh the manga after an extension update
- Novel reader crashing when selecting text, or opening files with # or % in the name
- Crashes from broken extensions and novel plugins, or switching languages while browsing them
- Swiping in the feed triggering pull to refresh, or cards overlapping and breaking the list
- Covers showing the on-device badge when no chapters are actually downloaded
- Other small bug fixes

## 1.2.3 (2026-12-08)

### New
- Turn a PDF into an EPUB to read it like a book, without pages
- Pick the title language for tracker results, defaulting to English
- Filter installed extensions by manga or novel
- Hold a favourite category tab to check that tab for new chapters
- Start over button in Link your library to cancel and reset a run

### Improved
- Faster app startup and lower background battery and CPU usage
- Faster reader page loading
- Faster library loading, downloads and backups
- Faster extension updates and catalog browsing
- Better novel formatting, with fewer unwanted jumps and your saved positions and highlights preserved
- Novel TTS button turns into a mini player with play, pause and skip
- Redesigned search, with live progress, instant source filtering and searching only favourites or history
- Redesigned theme switcher with Black built in, plus faster, smoother switching
- Lighter, smoother scrolling across favourites, history, feed and explore
- Feed has one category popup, a manga/novel filter and an on-device filter
- Bolder, sharper header font on top bars, details, stats and hero screens
- Better touch feedback across covers, menus and buttons
- Bottom bar blur fades out cleanly at the end of lists
- Static app icon set as the default for everyone
- F-Droid build explains why Google sync is GitHub-only

### Fixed
- SFW only mode still showing titles from Mixed extensions
- Reader and pages list getting stuck reloading on short chapters between long ones
- Bulk tracking sometimes picking an unrelated title over exact matches
- Tapping a distant category tab in favourites skipping the swipe animation
- Filter chips in the chapters list using the wrong colors
- Top bar icons in settings taking a moment to update when switching screens

## 1.2.2 (2026-12-02)

### Fixed
- Bulk linking a large library sometimes hitting tracker rate limits

## 1.2.1 (2026-12-02)

### New
- Link your whole library to a tracker in one go, instead of one title at a time
- Unlinking a tracker can also remove the title from your list on its website

### Improved
- Redesigned favourites, with pinned titles, category counts you can hide, filter chips and drag to move
- Redesigned the updates feed, with last updated time, source filters and clearing read entries
- Pop-up messages always show above the nav bar now, and you can swipe them down to dismiss
- Refreshed history to match favourites, with compact sections, a fold-all option and a simple date sort
- Migrating extensions keeps manga and novels apart, picks the match with most chapters and shows chapter differences
- Tracker search results show the type, year and chapter count, so the right one's easy to spot

### Fixed
- SFW only mode still showing titles from 18+ extensions in favourites, history, feed and suggestions
- Getting new chapter notifications way more often than the check frequency you picked
- Copy details on the crash popup copying nothing or crashing the app
- Covers blowing up for a moment when switching to a list layout
- The tracking sheet sometimes jumping to full screen when opened
- Other small bug fixes

## 1.2.0 (2026-11-27)

### New
- PDFs got a big upgrade: links work, you can search, select and highlight text, chapters come from the table of contents, and zoom stays sharp
- Track your reading on Comick
- Hold a suggestion in Explore to never see it again
- New Erza theme, a deep red
- Static app icon option, for launchers that glitch with the themed ones

### Improved
- Redesigned Explore, with a manga/novel switcher and a chips, grid or list layout
- Redesigned history, with sections you can fold away
- New scrollbar that's easier to grab
- Nicer option pickers in settings and the reader
- Searching a book's text shows the results right in the search popup
- The Expressive theme is now called Dynamic

### Fixed
- Newer Keiyoushi extensions like MangaFire failing on a manga's page
- Wrong tracker ratings and statuses after restoring a Mihon backup
- Opening a chapter sometimes opening the one next to it
- Black text and icons in the Dynamic theme on some phones
- The crash report popping up on every start
- Up to four suggestion notifications at once
- Other small bug fixes

## 1.1.5 (2026-11-20)

### New
- Pick your app icon: default, mono, or one that matches your theme (settings > appearance)
- Search several genres at once, and add your own genre chips
- Up to 6 sections in the bottom bar
- Show only manga or only novels in Explore (just hold the tab)
- Sleep timer for text to speech
- Retry all failed downloads in one go

### Improved
- PDFs open instantly, even huge ones, and don't take up extra space
- Genre search gives much better results, the same way Mihon does it
- Migrate any extension, not just broken ones, and choose where to look
- Alternatives finds a lot more matches
- Better on tablets and in landscape: chapters sit next to the details, and the continue button shows everywhere
- The favorite button is back to one simple tap

### Fixed
- Kotatsu backups restore properly from around 90 sources like MangaDex, Webtoons and Asura
- Deleting one chapter of an imported folder no longer deletes the whole thing
- Folders with both comics and EPUBs now import both
- Search suggestions are back
- Plenty of download, reader and other small fixes

## 1.1.4 (2026-11-15)

This is a small update you can skip: it is mainly there to get the app onto F-Droid, with some small UI changes.

### Improved
- Redesigned the display options menu and the reader options menu for manga and novels
- Two page layout options moved to settings > reader, and now on by default
- Backups now include pinned sources, extension settings, saved filters, novel plugin settings and every manga's reader mode

### Fixed
- Bookmarking a page again after removing its bookmark failing with an error
- Random crash when the app was reopened in the background
- Backups missing source settings and chapters, and restores stopping early on a damaged entry
- Backups no longer carry device-only settings like storage folders or the Discord login

## 1.1.3 (2026-11-13)

### New
- JPEG XL image support (fixes sources that use it, like Kagane)
- Quick add to default category button on the details page (hold it to change or disable)
- Option to split wide pages manually with a button instead of automatically (settings > reader > fit wide pages)
- Extensions per row option (settings > extensions)

### Improved
- Refreshed settings design with visual previews for theme, list layout, and reader mode
- Smooth fade transition when switching between light and dark theme
- Faster, lower-memory loading for AVIF and JPEG XL pages
- Pull to refresh in extensions now fully reloads the list
- Sort order and chapter sort menus are now submenus
- Smoother description expand and collapse animation on the details page
- Outlined popups

### Fixed
- Excluded genres showing up in suggestions
- OLED dark mode backgrounds
- EPUB dictionary popup not expanding or scrolling properly
- Other small bug fixes
