# Changelog

## Unreleased

### New
- The Advanced animation now curls manga pages in horizontal, vertical and two-page modes (Settings > Reading > Page animation, choose Default to turn it off)
- Install all button for recommended extensions in manage extensions

### Improved
- Redesigned categories, alternatives, settings search, legacy navigation bar, the genre picker and the tracker link sheet
- Auto-update extensions can now be turned off (settings > extensions, on by default on GitHub)
- Bookmarked pages are saved on the device so the bookmarks page works offline and opening one shows the page right away
- Favorites stay selected when you rotate the screen or resize the app
- The keyboard closes after you search a source or Local storage
- Faster and lighter all round: source and extension pages no longer keep redrawing while you're not touching them
- Android's backup to your Google account no longer includes tracker logins or the app lock (sign in again after restoring)
- Restoring a new backup turns off password-protected proxies (set up again in settings > storage & network > proxy)

### Fixed
- Restoring an older backup before syncing with Google Drive overwriting newer progress (GitHub version only)
- Novel text getting clipped at the side in justified mode on some phones
- Losing the whole CBZ if deleting a chapter failed
- Wrong pages or broken bookmarks after adding chapters to a single CBZ (if pages are already mixed up, delete the download and download it again)
- Downloaded novels showing the wrong text or chapter order after new chapters were inserted
- Incomplete backup files restoring only part of your library without telling you
- Linking a title to the wrong entry when switching trackers
- Titles missing from a tracker's list when it didn't answer (settings > services > your tracker)
- Guided reading buttons missing when opening a chapter you already loaded
- App closing on start when Android's WebView is turned off
- Web view going blank after unfolding the phone or switching theme
- Other small bug fixes

## 1.3.0 (2026-12-28)

### New
- App updates itself on Wi-Fi while you're not using it (settings > about to turn off, GitHub version only)
- Guided reading, which goes through a page bubble by bubble (reader menu, experimental, not for webtoon mode)
- Hold a speech bubble to zoom in on it (replaces long tap actions, settings > reader to turn off)
- Extensions update themselves in the background (optional on F-Droid: settings > extensions)
- Open manga and novel links in the app (tap or share the link, or paste it in search)
- Random button in favourites, which picks an unfinished title from the current tab (3-dot menu)
- Novel TTS can start from any sentence (tap the icon on the TTS controls, then the sentence)
- Blank page between chapters and page swipe friction (settings > reader)
- Web view, share page and crop pages buttons for the reader (settings > reader > reader dock)
- Option to use your device's font (settings > appearance)
- What's new page after every update

### Improved
- Discord status works through your Discord app, without signing in (settings > services, needs an up-to-date Discord app)
- Redesigned downloads page, with active and history tabs, a continue button for cancelled downloads and readable file names
- Redesigned extension pages, manager and stores, with select all and a language switcher
- Redesigned bookmarks, local storage and the chapters sheet
- Favourites and history have a manga/novel filter, and show status and chapters read in list layouts
- Option to remember filters after closing the app (settings > appearance)
- Better tablet and landscape layouts, with wide images filling both pages in two-page mode
- Faster and lighter all round: smoother scrolling in big libraries, and recent chapters reopen without waiting
- Autoscroll, TTS and guided reading controls can be collapsed (swipe them sideways)
- Novel plugins support chapter dates, site logins and more filters
- Alternative titles from extensions, shown in details and used in search
- Crop pages removes borders more reliably, black ones too
- Marking a title completed on a tracker sets chapters read to the total
- Full translations for all 22 languages

### Fixed
- App lock being skipped when quickly reopening the app or returning from recents
- Chapters loading forever on mobile data, or when your DNS over HTTPS provider is down
- Cloudflare checks being slow, failing for no reason or closing the app
- Downloads getting stuck on captchas (new solve button), or one failure stopping all the others
- Downloading the first few chapters saving the whole title
- Chapters asking you to refresh the manga after an extension update
- Broken extensions and novel plugins crashing the app
- "Add store" links on extension store websites not opening the app
- Novel reader crashing when selecting text, or opening files with # or % in the name
- Swiping in the feed triggering pull to refresh, and feed cards overlapping
- On-device badge showing on titles with nothing downloaded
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
