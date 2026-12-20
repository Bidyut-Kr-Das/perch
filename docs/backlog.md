# Backlog

Requests collected from the owner. Work them as one batch: build once, and install on the phone only when the owner says "install".

## Done in code, not yet built or checked on the phone

- The dashed "+ Add" slot always stays at the end of the Track grid, even with no cards left. It used to vanish after the last card (here, the last Axis EMI) was paid.
- Swipe colours: green behind "Paid" (swipe right), amber behind "Undo" (swipe left). They were plain white.
- Paid sheet: an "i" button beside the title shows the explanation; rows drop the "Clears ..." line; the empty list says only "Nothing paid yet".
- Month card, Months view: header "Average, last 6 months"; the "Tap a bar..." line is gone.

## To do

1. **Rebrand to Perch.** Decided: the app is named **Perch**, and its theme and icon are Perch's (an owl's perch, a home base; it sits beside the owner's nightowl, day-owl and player-owl projects). More features are coming that have nothing to do with passwords; "Vault" becomes the name of the password feature only. The look will follow the owner's Pinterest examples.
   - **Icon chosen: variant 5, "Side branch"** in `.superpowers/brainstorm/track-v2/perch-icons-v2.html`: two amber eyes high in a black square, and a short branch with a leaf running low off the right edge, never under the eyes. The eyes blink on the lock screen.
   - **Package id changed to `dev.local.perch`** (owner's choice, 2026-12-21). It installs as a new app beside the old Vault: move data with Back up now in the old app, then Restore from backup in Perch (needs the master password or recovery code), then set up fingerprint, autofill and notifications again, and uninstall the old app. The Kotlin namespace stays `dev.local.vault` (internal only). Google sign-in's Android OAuth client must use `dev.local.perch`.
2. **Internet for the new features, never for Vault.** The password vault stays fully offline. Other features will need the internet.
   - **Decided: enforce in code.** One app with the INTERNET permission. Vault's code lives in its own module that never gets any network code, and the build fails if it ever does. The guarantee is now enforced by the build, not by Android. Today's check that fails the build on INTERNET is replaced by this module check.
3. **Bug: every backup creates a new file** instead of overwriting the previous one.
   - Found so far (`backup/Backup.kt`): it writes to the one file picked in Settings, opened in "wt" (truncate) mode. A new file each time suggests the Drive provider does not truncate in place, or the picker is being run again. Confirm on the phone which it is.
4. **Bug: backups save to local storage, not Google Drive.** Possibly because the app has no internet access; not confirmed. Investigate together with 2 and 3.
5. **Books: a library feature.** A fresh build for Perch. Night Owl (the owner's earlier Next.js site) is not used in any way: not its backend, database, storage or code.
   - Point the camera at a book: the app finds the book's outline, adjusts to its frame and captures it automatically, no shutter tap.
   - It scans that area, looks the book up, shows a preview, and adds it to the **Library** on confirm.
   - Use AI instead of forms. Needs the internet (see 2).
   - **Identify from a photo of the cover (or title page): the main path.** Most books will be added this way; a barcode/ISBN scan is a second way, not the only one. Pipeline:
     1. On the phone: read the text on the cover (ML Kit text recognition, free, offline); also read a barcode if one happens to be visible.
     2. Backend: search free book databases (Google Books, Open Library) with that text, get candidates with their ISBNs, then fetch full details by ISBN.
     3. If nothing matches well: the backend sends the photo to an AI with vision and web search (Gemini free tier is the candidate; confirm live limits in Google AI Studio), gets title/author/ISBN, and goes back to step 2.
     4. Preview the best match, with "not this one?" to pick another candidate.
   - **Everyone with the app gets their own Library.** Shared catalogue, personal shelves, as Night Owl modelled it (reference only): `books` (shared details, default cover, all ISBNs), `authors`/`book_authors`, `series`/`book_series`, `users`, and `user_books` (status, current page, own cover in S3, started, finished, rating, tags; unique per user and book). A scan first checks Perch's own `books` table (ISBN, or title and author) so a book anyone added before costs no lookup, AI or web search; a new reader just gets a `user_books` row. Each reader may set their own cover for a book; others keep the default.
   - **Identity without sign-in.** On first open the app silently creates a random secret key, kept in the Keystore; the backend registers it as a user and stores only its hash. Every request carries it. The key also goes into the encrypted backup, so restoring on a new phone brings the Library back.
   - **Optional: connect a Google account** in Settings, not required. Sign in with Google links the user's Google account and email to their Perch user, so on a new phone without a backup, signing in with Google reconnects the Library. No manual email entry. The backend verifies Google's sign-in token.
   - **Per book, kept:** status, current page, rating, series (with the book's number in it), started and finished dates. **Dropped:** tags, mood.
     - Dates are automatic: moving a book to Reading sets the start date, moving it to Read sets the finish date. The reader never types them; an **Advanced** option on a single book lets them be changed.
   - **Offline:** the Library opens without internet, from the last-loaded copy on the phone.
   - **Scan queue:** scans made offline (say, in a library with no signal) wait in a queue on the phone; when the internet is back they are identified one at a time, then shown for confirmation.
   - **Not identified even by AI:** save the book anyway with the cover photo and the best guess at title and author, editable later.
   - **Identification is staged, cheapest first; AI is the last stage:**
     0. A barcode in the photo gives the ISBN: done.
     1. Perch's own `books` table: match the cover text against books anyone already added.
     2. Read the cover's layout: ML Kit gives each text block with its position and line height. Title = the largest text; author = the next most prominent name, often all caps at the top or bottom. Skip blurbs and quotes (quotation marks, "bestselling", "author of", "a novel", a dash before a reviewer's name). Turn a series line into series and number ("Book Three of the Farseer Trilogy" means series Farseer, number 3). Search the book databases by title and author.
     3. If that fails: search with all the prominent text and score each candidate by how much of it matches the cover.
     4. AI with vision and web search.
     5. Save as unidentified (above).
     - Real example to test with: *Assassin's Quest* by Robin Hobb. The cover carries "Book Three of the Farseer Trilogy" and a review quote. Collect real cover photos as test cases.
   - **Amazon link** built from the ISBN (a book's ISBN-10 is its Amazon product ID); no search needed.
   - **No covers stored on the phone.** Book data and images live remotely; the phone keeps only a small, size-capped image cache. The backend (database, image storage, book lookup) is to be designed fresh for Perch.
   - **Reading progress from a page photo.** While reading, snap the current page: the app reads the page number and records progress against the book's page count. The photo is not kept.
6. **Repo layout (decided).** One local repo (no GitHub remote yet; the owner handles versioning), renamed to `perch`:
   - `android/`: everything that exists today (the Android project).
   - `backend/`: the Go server, Go standard library (`net/http`), no framework; add chi only if route groups are ever needed. One monolith, deployed to Vercel with Root Directory `backend` (Hobby plan). Uses the owner's hosted Postgres and S3; uploads go phone-to-S3 through short-lived links the server signs.
   - CI at the root, triggered only by changes under `android/`.
7. **A better dock.** Many more features are coming, most reached from the dock, so it must scale beyond three tabs. The owner will share Pinterest examples for inspiration.

## Standing rules

- No explanatory or helper sentences on screens or sheets. Explanations go behind an "i" button.
