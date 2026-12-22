# Perch Library: design

Date: 2026-12-21. Source of decisions: `docs/backlog.md` and the owner's answers in chat.

## Intent

Track the books you own and read without filling forms. Point the phone at a cover, Perch works out the book, you confirm, it lands in your Library. Everyone who installs Perch gets their own Library; book details are stored once and shared, so a book anyone already added costs nothing to look up again.

## Goals

- Add a book from one photo of its cover or title page; a barcode is a second way.
- Identify in stages, cheapest first; AI only when everything else fails; still save the book if nothing works.
- Own Library per install, no sign-in screen. Optional Google link to survive a lost phone.
- Works offline: the Library opens from the phone; scans made offline wait in a queue.
- No cover images kept on the phone beyond a small capped cache.
- Reading progress from a photo of the current page.

## Non-goals

- Night Owl is not used in any way (its schema was only a reference for the relations).
- No social features, reviews, tags or mood.
- No web front end for the Library (the backend is API only).

## Anti-goals

- Vault data must never reach the network.
- No helper sentences on screens; explanations go behind an "i" button.
- No forms to add a book.

## Parts

```
perch/
  android/   the app (Kotlin, Compose). Library is a new screen in it.
  backend/   one Go server, standard library net/http, deployed to Vercel (Hobby). Owner's Postgres and S3.
```

### Vault stays offline (decided: enforce in code)

The app gains the INTERNET permission. Today's build check that forbids it is replaced by:

- All network code lives in one package, `dev.local.vault.net`, using the JDK's `HttpURLConnection` (no HTTP library).
- A unit test reads the Kotlin sources and fails if any Vault package (`crypto`, `autofill`, `backup`, `data/Vault*`, `ui/VaultScreen`, `ui/Gate`) imports `dev.local.vault.net`, `java.net` or `javax.net`, and if `net` imports any Vault package.
- Deviation for the owner to confirm: the owner picked "Vault's code in its own module". Moving Vault into a separate Gradle module is a large refactor of working code; the package rule plus the failing test gives the same guarantee for far less. Cost if wrong: one refactor later.

### Identity (no sign-in)

- First open of the Library: the app makes a 32-byte random secret, keeps it encrypted under a Keystore key (like `track.bin`), and calls `POST /v1/devices` with it. The server stores only its SHA-256 and returns the user id.
- Every request sends `Authorization: Bearer <secret>`. The server looks up the hash.
- The secret is written into the encrypted backup, so Restore on a new phone brings the Library back.
- Optional, in Settings: "Connect Google account". Credential Manager's Sign in with Google returns an ID token for `GOOGLE_WEB_OAUTH_CLIENT_ID`; `POST /v1/google/link` stores the Google `sub` and email on the user. On a new phone with no backup, `POST /v1/google/recover` with an ID token and a new device secret attaches that secret to the existing user.

### Data (Postgres)

```
users        id, google_sub (unique, null), email (null), created_at
devices      id, user_id, secret_sha256 (unique), created_at, last_seen_at
books        id, title, subtitle, description, pages, published (date, null), genres text[],
             cover_url (default cover), isbns text[] (all editions), google_books_id, open_library_id,
             average_rating, created_at, updated_at
authors      id, name (unique on lower(name))
book_authors book_id, author_id, position
series       id, name (unique on lower(name))
book_series  book_id, series_id, number (text, e.g. "3")
user_books   id, user_id, book_id, status (want | reading | read | on_hold | dropped), current_page,
             rating (1..5, null), started_on, finished_on, cover_key (own photo in S3, null),
             created_at, updated_at;  unique (user_id, book_id)
```

- Status changes set dates: to reading sets `started_on` if empty; to read sets `finished_on`. Advanced lets the reader edit both.
- Migrations are plain numbered SQL files in `backend/migrations`, applied by `go run ./cmd/migrate` with `DATABASE_URL`. The server uses `DATABASE_URL_POOLED`.

### Images

- Covers from book databases are stored as `cover_url` only.
- Own photos (a reader's cover, or an unidentified book) go to S3: the app asks `POST /v1/uploads` for a presigned PUT URL (5 minutes), uploads the JPEG straight to S3, and sends the key. The bucket stays private; the Library response carries presigned GET URLs (24 hours).
- The phone shows covers through a disk cache capped at 100 MB.

### Adding a book: capture

- The camera screen uses ML Kit's Document Scanner (Google Play services): it finds the cover's edges, frames it, then crops and straightens. Free, on-device, about 300 KB added to the app, and no camera permission (it uses Play services' own). Its UI flow comes from Play services, so the first use may wait for a download.
- Check on the phone: that its capture fires by itself when the edges are steady. If it does not, or a book cover does not detect well, build our own CameraX screen with ML Kit object detection instead (more work, same result).
- On the phone, ML Kit reads the text (with each block's position and line height) and any barcode. Both are on-device and offline.

### Adding a book: identification (staged)

Sent to `POST /v1/identify`: barcode (if any) and the text blocks.

0. Barcode gives an ISBN: fetch by ISBN.
1. Perch's own `books`: ISBN match, else title and author match against the text.
2. Layout reading: title = the largest text; author = the next most prominent name. Skip quotes and blurbs (quotation marks, "bestselling", "author of", "a novel", a dash before a name). A series line ("Book Three of the Farseer Trilogy") becomes series and number. Search Google Books, then Open Library, by title and author.
3. Search with all prominent text; score candidates by overlap with the cover text.
4. If still nothing: the app uploads the photo; `POST /v1/identify/photo` sends it to Gemini (vision, with Google Search grounding where the free tier allows) for title, author and ISBN, then back to the ISBN fetch.
5. Nothing: save as unidentified with the photo and the best title/author guess, editable.

Each result returns up to five candidates; the preview shows the best with "not this one?". New books found in stages 2 to 4 are written to `books` so the next reader hits stage 1.

### Offline and the queue

- The Library list is kept on the phone (JSON, like Track) and shown at once; it refreshes when online.
- A scan made offline is saved as a queue item (cropped photo + recognized text) in the app's private storage. When the network returns, a background worker sends them one at a time; each result waits in the Library as "to confirm".
- Queue photos are deleted once their book is confirmed.

### Reading progress

- On a book: "Log page" opens the camera; ML Kit reads the page number (the number standing alone at a top or bottom corner); progress = page / pages. No number found: a number pad. The photo is not kept.

### Amazon link

- Built from the ISBN-10 (`amazon.in/dp/<ISBN-10>`), falling back to an Amazon search by ISBN-13 or title.

## Screens

- Library: title, count, Scan button; filter chips by status; the book being read on top with progress; covers in a three-column grid; queued scans at the top until confirmed.
- Preview sheet: cover, title, author, year, pages, genre, rating; status chips; Add. "Not this one?" swaps candidates.
- Book sheet: status, Log page, rating, Amazon link, Advanced (dates, own cover, delete).
- Dock: Library is added as a tab for now; the dock redesign waits for the owner's Pinterest examples.

## API (all JSON, all but `/health` and `POST /v1/devices` need the bearer secret)

```
GET    /health
POST   /v1/devices                 {secret}            -> {userId}
POST   /v1/google/link             {idToken}
POST   /v1/google/recover          {idToken, secret}   -> {userId}
GET    /v1/library                                     -> [{userBook, book, coverUrl}]
POST   /v1/library                 {bookId | unidentified fields, status, coverKey?}
PATCH  /v1/library/{id}            {status?, currentPage?, rating?, startedOn?, finishedOn?, coverKey?}
DELETE /v1/library/{id}
POST   /v1/identify                {barcode?, blocks:[{text, top, left, height}]} -> {candidates}
POST   /v1/identify/photo          {key}               -> {candidates}
POST   /v1/uploads                 {contentType}       -> {key, url}
```

## Dependencies

- Backend: `pgx` (Postgres driver; the standard library has none), AWS SDK for Go v2 `s3` presign, `google.golang.org/api/idtoken` (Google ID token check). Gemini and the book databases are plain HTTP calls.
- App: CameraX not needed (Document Scanner brings its own UI); ML Kit text recognition and barcode scanning (bundled models), ML Kit Document Scanner, Credential Manager with Google ID, Coil for the capped image cache, WorkManager for the queue.

## Build order (each a separate plan step, testable on its own)

1. Backend foundation: config, Postgres migrations, devices and auth middleware, health. Deploy to Vercel.
2. Book data: `books`/`authors`/`series`, identification stages 0 to 3, `POST /v1/identify`, library CRUD.
3. App: internet enabled with the Vault rule and test; device secret; Library screen from the API with offline cache.
4. App: capture (Document Scanner + ML Kit), preview, add.
5. Uploads to S3, own covers, Gemini stage 4, unidentified books.
6. Offline queue.
7. Reading progress from a page photo; Amazon link.
8. Optional Google link and recovery; secret in the backup.

## Left to the builder

- Exact scoring weights for stage 3; tune on real covers the owner provides.
- Gemini model choice within the free tier; confirm limits in Google AI Studio before relying on stage 4.
- Whether Vercel's Go runtime needs `go 1.24` or newer in `go.mod`.

## Changes made while building (2026-12-21)

- Series is personal: `series` and `series_number` on `user_books`, editable. It is read off a photo, so it is not shared. The `series` and `book_series` tables are gone.
- `POST /v1/library` takes only `{bookId, status, series, seriesNumber}`. Book details are written by the server from the book databases, never by a phone. The unidentified-book plan must keep such books private to their owner.
- `books.published` is text (`1997`, `1997-03` or a full date). Leaving `read` clears `finished_on`; adding a book as already `read` sets no date.
- Google Books allows 0 searches a day without a key, so without `GOOGLE_BOOKS_API_KEY` only Open Library is used.
- Identification (2026-12-23) no longer trusts the largest text: covers print titles in very different sizes. All words, and the title and author guesses, are searched at the same time in every source, and a book counts when its title and author are anywhere on the cover.
- The Gemini step takes the JPEG as the request body instead of an S3 key, keeps nothing, and uses no search grounding: its title and author are checked against the book databases. The app sends the photo only when the server answers `photo: true`.
- Photos picked from the gallery go into the same queue as offline scans, one book per photo.
- Dates use UTC on the server; the app should send the reader's own date when it matters.
