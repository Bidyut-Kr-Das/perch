# Perch Backend (Library foundation) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A Go server in `backend/` that registers phones by device secret, identifies a book from cover text in stages 0 to 3, and keeps each user's Library (add, list, update, delete).

**Architecture:** One `net/http` server (standard-library routing, `GET /x/{id}` patterns), small internal packages by responsibility (store, auth, identify, api), Postgres through pgx, plain SQL migrations embedded in the binary. Book databases are plain HTTP clients with configurable base URLs so tests point them at `httptest` servers.

**Tech Stack:** Go 1.24 (`go.mod`), standard library, `github.com/jackc/pgx/v5` (pgxpool). Nothing else in this plan.

**Spec:** `docs/superpowers/specs/2026-12-21-perch-library-design.md` (build-order steps 1 and 2).

## Global Constraints

- Standard library `net/http` only; no web framework. Routes use Go 1.22+ patterns (`"POST /v1/devices"`, `"PATCH /v1/library/{id}"`).
- One dependency in this plan: `github.com/jackc/pgx/v5`. S3, Google ID tokens and Gemini are later plans.
- All request and response bodies are JSON. Errors are `{"error":"<message>"}` with a fitting status; never a stack trace.
- Every route except `GET /health` and `POST /v1/devices` needs `Authorization: Bearer <secret>`.
- The server keeps only SHA-256 of a device secret, never the secret.
- The secret is 32 random bytes, base64url without padding: exactly 43 characters of `[A-Za-z0-9_-]`. Anything else is 400.
- Env names (from `backend/.env.example`): `DATABASE_URL` (direct; migrations and tests), `DATABASE_URL_POOLED` (the server), `GOOGLE_BOOKS_API_KEY` (optional), `PORT`.
- Book statuses, exactly: `want`, `reading`, `read`, `on_hold`, `dropped`.
- Moving to `reading` sets `started_on` (today, UTC) if empty; moving to `read` sets `finished_on` if empty. Explicit dates in a PATCH win.
- Tests that need Postgres use `DATABASE_URL`, create a fresh schema `test_<random>`, run all migrations into it, and drop it at the end; they skip when `DATABASE_URL` is unset. They never touch the `public` schema.
- Neon's pooled endpoint: if prepared statements fail through it, set `DefaultQueryExecMode = pgx.QueryExecModeExec` on the pool config.

## Review Focus

1. The same user adds the same book twice: no duplicate shelf entry; the second add returns the existing one with 200. (Task 8 test)
2. A cover where no author can be told apart (title only): identification still searches by title and returns candidates. (Task 3 and Task 7 tests)
3. Google Books down, slow or returning 429: falls through to Open Library; if both fail, an empty candidate list with 200, never 500. (Task 7 test)
4. A missing, unknown or malformed bearer secret: 401 or 400, never 500. (Task 2 test)
5. One user patching or deleting another user's shelf entry: 404, and the entry is unchanged. (Task 8 test)
6. ISBN written with hyphens or as ISBN-10: matches the same book as its ISBN-13. (Task 6 test)

---

## File structure

```
backend/
  main.go                         wiring: config, pool, routes, ListenAndServe (exists; extended)
  main_test.go                    health test (exists)
  config.go                       Config from env, .env loader for local runs
  cmd/migrate/main.go             applies migrations with DATABASE_URL
  internal/store/store.go         Open(pool), Migrate(ctx, pool), schema_migrations bookkeeping
  internal/store/migrations/001_init.sql
  internal/store/testdb.go        TestPool(t) helper: temp schema + migrations (build tag-free, used by tests)
  internal/store/users.go         CreateDevice, UserBySecretHash
  internal/store/books.go         FindByISBNs, FindByTitleAuthor, SaveBook
  internal/store/library.go       Shelf CRUD
  internal/auth/auth.go           ValidSecret, HashSecret, Middleware, UserID(ctx)
  internal/identify/isbn.go       NormalizeISBN, ISBN13to10
  internal/identify/layout.go     Block, Guess, ReadCover
  internal/identify/sources.go    Candidate, GoogleBooks, OpenLibrary clients
  internal/identify/score.go      Score, Top
  internal/identify/pipeline.go   Pipeline.Identify
  internal/api/api.go             Routes(deps) http.Handler, JSON helpers
  internal/api/devices.go, identify.go, library.go
```

---

### Task 1: Config, migrations, schema

**Files:**
- Create: `backend/config.go`, `backend/cmd/migrate/main.go`, `backend/internal/store/store.go`, `backend/internal/store/testdb.go`, `backend/internal/store/migrations/001_init.sql`
- Test: `backend/internal/store/store_test.go`

**Interfaces:**
- Produces: `store.Migrate(ctx context.Context, db *pgxpool.Pool) error` (applies embedded `migrations/*.sql` in name order, records each in `schema_migrations(name text primary key, applied_at timestamptz)`, skips applied ones); `store.TestPool(t *testing.T) *pgxpool.Pool`; `Config{DatabaseURL, DatabaseURLPooled, GoogleBooksKey, Port string}`, `LoadConfig() Config` (reads `.env` in the working directory first, never overriding variables already set).

- [ ] **Step 1: Write `001_init.sql`** with the spec's tables exactly: `users(id bigserial pk, google_sub text unique, email text, created_at timestamptz default now())`; `devices(id bigserial pk, user_id bigint references users on delete cascade, secret_sha256 bytea unique not null, created_at, last_seen_at)`; `books(id bigserial pk, title text not null, subtitle text, description text, pages int, published date, genres text[] not null default '{}', cover_url text, isbns text[] not null default '{}', google_books_id text, open_library_id text, average_rating real, created_at, updated_at)` with a GIN index on `isbns` and an index on `lower(title)`; `authors(id bigserial pk, name text not null)` with unique index on `lower(name)`; `book_authors(book_id, author_id, position int, primary key(book_id, author_id))`; `series(id, name)` with unique `lower(name)`; `book_series(book_id, series_id, number text, primary key(book_id, series_id))`; `user_books(id bigserial pk, user_id, book_id, status text not null check (status in ('want','reading','read','on_hold','dropped')), current_page int, rating smallint check (rating between 1 and 5), started_on date, finished_on date, cover_key text, created_at, updated_at, unique(user_id, book_id))`.

- [ ] **Step 2: Write the failing test** `TestMigrateTwice`: `db := store.TestPool(t)`; call `store.Migrate` again; assert no error and `select count(*) from schema_migrations` = 1; assert `insert into user_books(..., status) values (..., 'finished')` fails (check constraint).

- [ ] **Step 3: Run** `cd backend && go test ./internal/store/ -run TestMigrateTwice -v` (with `DATABASE_URL` from `.env` exported). Expected: FAIL to compile (no `store` package).

- [ ] **Step 4: Implement** `store.go` (embed with `//go:embed migrations/*.sql`, one transaction per file), `testdb.go` (`TestPool` parses `DATABASE_URL`, creates `test_<8 hex>` schema, sets `RuntimeParams["search_path"]` to it on the pool config, runs `Migrate`, registers `t.Cleanup` that drops the schema cascade; `t.Skip` if `DATABASE_URL` unset), `config.go`, and `cmd/migrate/main.go` (`LoadConfig` equivalent for `DATABASE_URL`, then `Migrate`, prints each applied file). Add pgx with `go get github.com/jackc/pgx/v5`.

- [ ] **Step 5: Run** the same command. Expected: PASS.

- [ ] **Step 6: Commit** `feat(backend): config, embedded SQL migrations, schema`.

---

### Task 2: Devices and auth

**Files:**
- Create: `backend/internal/auth/auth.go`, `backend/internal/store/users.go`, `backend/internal/api/api.go`, `backend/internal/api/devices.go`
- Test: `backend/internal/auth/auth_test.go`, `backend/internal/api/devices_test.go`

**Interfaces:**
- Consumes: `store.TestPool`.
- Produces: `auth.ValidSecret(s string) bool`; `auth.HashSecret(s string) []byte` (SHA-256 of the string's bytes); `auth.Middleware(lookup func(ctx context.Context, hash []byte) (int64, error)) func(http.Handler) http.Handler`; `auth.UserID(ctx context.Context) int64`; `store.CreateDevice(ctx, db, hash []byte) (userID int64, err error)` (new user + device in one transaction; an existing hash returns its user, so a retried registration is safe); `store.UserBySecretHash(ctx, db, hash) (int64, error)` (also updates `last_seen_at`; `pgx.ErrNoRows` when unknown); `api.Deps{DB *pgxpool.Pool}` (Task 7 adds `Identify *identify.Pipeline`); `api.Routes(d api.Deps) http.Handler`; `api.writeJSON(w, status int, v any)`, `api.writeErr(w, status int, msg string)`.

- [ ] **Step 1: Write failing tests.** `TestValidSecret`: true for a 43-char base64url string; false for 42 chars, 44 chars, a string with `+` or `=`. `TestDevices` (httptest against `api.Routes`): `POST /v1/devices {"secret":"<valid>"}` returns 200 `{"userId":N}`; the same secret again returns the same `userId`; `{"secret":"short"}` returns 400; `GET /v1/library` with no header, with `Bearer <unknown valid secret>`, and with `Bearer bad` each return 401.

- [ ] **Step 2: Run** `go test ./internal/... -run 'TestValidSecret|TestDevices' -v`. Expected: FAIL to compile.

- [ ] **Step 3: Implement.** `Routes` mounts `GET /health` (moved from `main.go`), `POST /v1/devices`, and the authenticated routes behind `Middleware`; for now `GET /v1/library` returns `[]` so the 401 test has a route. Bodies are read with `http.MaxBytesReader(w, r.Body, 1<<20)`.

- [ ] **Step 4: Run** the same command. Expected: PASS. Also `go test ./...` passes (the moved health test now targets `api.Routes`).

- [ ] **Step 5: Commit** `feat(backend): device secrets and bearer auth`.

---

### Task 3: Reading a cover's layout

**Files:**
- Create: `backend/internal/identify/layout.go`
- Test: `backend/internal/identify/layout_test.go`

**Interfaces:**
- Produces: `Block{Text string; Top, Left, Height float64}` (positions as fractions 0..1 of the image; JSON `text`, `top`, `left`, `height`); `Guess{Title, Author, Series, SeriesNumber string; Words []string}`; `ReadCover(blocks []Block) Guess`.

Rules (the spec's stage 2): drop blurb blocks (any of: contains `"` or `“`/`”`; contains, case-insensitive, `bestselling`, `author of`, `a novel`, `praise`, `winner`, `—` or `-` followed by a capitalised name at the end); a series line matching `(?i)^book\s+(\w+)\s+of\s+(?:the\s+)?(.+?)(?:\s+(trilogy|series|saga|cycle|quartet))?$` sets `Series` (group 2, original casing) and `SeriesNumber` (number words one..twelve or digits, as digits); of what remains, `Title` = the block with the greatest `Height` (joined with the next block if its height is within 10% and it sits directly below); `Author` = the tallest remaining block of 2 to 4 words that are each capitalised (or all-caps); `Words` = every remaining word of 3+ letters, lowercased, de-duplicated.

- [ ] **Step 1: Write the failing test** `TestReadCoverAssassinsQuest` with blocks `{"ROBIN HOBB", top .08, height .07}`, `{"Assassin's Quest", top .30, height .11}`, `{"Book Three of the Farseer Trilogy", top .45, height .035}`, `{"\"Fantasy as it ought to be written\" — George R. R. Martin", top .85, height .025}`. Assert `Title == "Assassin's Quest"`, `Author == "ROBIN HOBB"`, `Series == "Farseer"`, `SeriesNumber == "3"`, and that `Words` contains `farseer` but not `martin`.

- [ ] **Step 2: Add** `TestReadCoverTitleOnly`: a single block `{"Educated", height .2}` gives `Title == "Educated"`, `Author == ""`.

- [ ] **Step 3: Run** `go test ./internal/identify/ -run TestReadCover -v`. Expected: FAIL to compile.

- [ ] **Step 4: Implement** `ReadCover` per the rules above.

- [ ] **Step 5: Run** the same command. Expected: PASS.

- [ ] **Step 6: Commit** `feat(backend): read title, author and series from cover text`.

---

### Task 4: Book database clients

**Files:**
- Create: `backend/internal/identify/sources.go`, `backend/internal/identify/isbn.go`, `backend/internal/identify/testdata/googlebooks_search.json`, `backend/internal/identify/testdata/openlibrary_search.json`
- Test: `backend/internal/identify/sources_test.go`

**Interfaces:**
- Produces: `Candidate{BookID int64; Title, Subtitle, Description, Published, CoverURL, GoogleBooksID, OpenLibraryID string; Authors, ISBNs, Genres []string; Pages int; Rating float64; Series, SeriesNumber string}` (JSON camelCase; `BookID` 0 when not stored yet); `Query{ISBN, Title, Author, Text string}`; `type Source interface{ Search(ctx context.Context, q Query) ([]Candidate, error) }`; `GoogleBooks{BaseURL, Key string; Client *http.Client}` (default `https://www.googleapis.com/books/v1`); `OpenLibrary{BaseURL string; Client *http.Client}` (default `https://openlibrary.org`); `NormalizeISBN(s string) (isbn13 string, ok bool)` (strips spaces and hyphens, validates the check digit, converts ISBN-10 to ISBN-13); `ISBN13to10(s string) (string, bool)` (only for `978` prefixes).

Query building: ISBN set → Google `q=isbn:<13>`, Open Library `search.json?isbn=<13>`; else Google `q=intitle:"<Title>"+inauthor:"<Author>"` (author part omitted when empty) or `q=<Text>` when Title is empty; Open Library `search.json?title=..&author=..` or `?q=<Text>`. Ask for at most 10 results. Google cover: `volumeInfo.imageLinks.thumbnail` with `http:` turned into `https:`; Open Library cover: `https://covers.openlibrary.org/b/id/<cover_i>-L.jpg`. Every returned ISBN goes through `NormalizeISBN`. Client timeout 6 s. A non-200 response is an error.

- [ ] **Step 1: Write the fixtures** as small hand-made JSON in each API's real shape (Google: `items[].id`, `items[].volumeInfo{title, subtitle, authors, industryIdentifiers[{type, identifier}], pageCount, publishedDate, categories, imageLinks{thumbnail}, description, averageRating}`; Open Library: `docs[]{key, title, author_name, isbn, number_of_pages_median, first_publish_year, cover_i, subject}`), both describing *Assassin's Quest* by Robin Hobb, ISBN-13 9780553565690.

- [ ] **Step 2: Write failing tests.** `TestNormalizeISBN`: `"0-553-56569-1"` gives `"9780553565690", true`; `"978-0-553-56569-0"` gives the same; `"9780553565691"` (bad check digit) gives false. `TestGoogleBooksSearch` and `TestOpenLibrarySearch`: an `httptest.Server` serves the fixture and records the request; assert the request query (title and author for a title query, `isbn:` for an ISBN query) and the parsed candidate (title, `Authors == ["Robin Hobb"]`, ISBN `9780553565690`, pages, https cover URL). `TestGoogleBooks429`: server returns 429; `Search` returns an error.

- [ ] **Step 3: Run** `go test ./internal/identify/ -run 'TestNormalizeISBN|Search|429' -v`. Expected: FAIL to compile.

- [ ] **Step 4: Implement** `isbn.go` and `sources.go`.

- [ ] **Step 5: Run** the same command. Expected: PASS.

- [ ] **Step 6: Commit** `feat(backend): Google Books and Open Library clients, ISBN normalising`.

---

### Task 5: Scoring candidates

**Files:**
- Create: `backend/internal/identify/score.go`
- Test: `backend/internal/identify/score_test.go`

**Interfaces:**
- Consumes: `Candidate`, `Guess`.
- Produces: `Score(c Candidate, g Guess) float64` in 0..1; `Top(cs []Candidate, g Guess, n int) []Candidate` (sorted by score, highest first, ties keep input order, duplicates by shared ISBN or equal lowercased title+first author removed, at most n).

Score = 0.6 × title similarity + 0.3 × author similarity + 0.1 × share of `g.Words` found in the candidate's title, subtitle and authors. Similarity = Dice coefficient on lowercased letter bigrams (letters and digits only). An empty guess field contributes 0 and its weight is not redistributed. Stage 3 accepts a candidate only when `Score >= 0.45`.

- [ ] **Step 1: Write the failing test** `TestScoreRanksTheRightBook`: guess from the Task 3 example; candidates *Assassin's Quest* / Robin Hobb and *Assassin's Creed: Renaissance* / Oliver Bowden; assert the first scores higher and at least 0.45, the second below 0.45. `TestTopDeduplicates`: two candidates sharing an ISBN give one result.

- [ ] **Step 2: Run** `go test ./internal/identify/ -run 'TestScore|TestTop' -v`. Expected: FAIL to compile.

- [ ] **Step 3: Implement** `Score` and `Top`.

- [ ] **Step 4: Run** the same command. Expected: PASS.

- [ ] **Step 5: Commit** `feat(backend): score book candidates against the cover`.

---

### Task 6: Stored books

**Files:**
- Create: `backend/internal/store/books.go`
- Test: `backend/internal/store/books_test.go`

**Interfaces:**
- Consumes: `identify.Candidate`, `identify.NormalizeISBN`, `store.TestPool`.
- Produces: `store.SaveBook(ctx, db, c identify.Candidate) (int64, error)` (inserts the book, or when any ISBN already belongs to a stored book, merges new ISBNs and fills empty fields into that book and returns its id; upserts authors by `lower(name)` keeping order as `position`, and series with number); `store.FindByISBNs(ctx, db, isbns []string) ([]identify.Candidate, error)`; `store.FindByTitleAuthor(ctx, db, title, author string) ([]identify.Candidate, error)` (case-insensitive exact title; when author is non-empty, also an author name match; at most 5). Returned candidates carry `BookID`, authors in order, series.

- [ ] **Step 1: Write the failing test** `TestSaveAndFindBooks`: save *Assassin's Quest* with ISBN `9780553565690`, author `Robin Hobb`, series `Farseer` number `3`; `FindByISBNs([]string{"9780553565690"})` returns it with the same `BookID`, `Authors == ["Robin Hobb"]`, `Series == "Farseer"`; `FindByTitleAuthor("assassin's quest", "ROBIN HOBB")` finds it; saving the same book again with an extra ISBN returns the same id and both ISBNs are stored. `TestFindByISBN10`: a lookup with the ISBN-10 `0553565691` after `NormalizeISBN` finds the same book.

- [ ] **Step 2: Run** `go test ./internal/store/ -run 'TestSaveAndFindBooks|TestFindByISBN10' -v`. Expected: FAIL to compile.

- [ ] **Step 3: Implement** in one transaction per save.

- [ ] **Step 4: Run** the same command. Expected: PASS.

- [ ] **Step 5: Commit** `feat(backend): store and find shared books`.

---

### Task 7: Identification pipeline and `POST /v1/identify`

**Files:**
- Create: `backend/internal/identify/pipeline.go`, `backend/internal/api/identify.go`
- Test: `backend/internal/identify/pipeline_test.go`, `backend/internal/api/identify_test.go`

**Interfaces:**
- Consumes: everything from Tasks 3 to 6.
- Produces: the `Identify *identify.Pipeline` field on `api.Deps`; `Pipeline{Stored Stored; Sources []Source}` with `type Stored interface{ FindByISBNs(ctx, []string) ([]Candidate, error); FindByTitleAuthor(ctx, title, author string) ([]Candidate, error) }` (the api package adapts `store` functions to it); `(*Pipeline) Identify(ctx context.Context, barcode string, blocks []Block) Result`; `Result{Stage int; Candidates []Candidate}`. Request `{"barcode":"...","blocks":[...]}`, response `{"stage":N,"candidates":[...]}`.

Stages, stopping at the first that yields candidates: 0 barcode → `NormalizeISBN` → stored by ISBN, else each source with `Query{ISBN}`; 1 `ReadCover` → stored by title and author; 2 each source with `Query{Title, Author}`; 3 each source with `Query{Text: strings.Join(Words, " ")}` filtered by `Score >= 0.45`. Sources run in order (Google Books, then Open Library); a source error is logged and the next source tried. Results go through `Top(..., 5)`. Nothing found: `Stage: -1` and an empty list. Identification saves nothing; books are saved when added to a Library (Task 8). That differs from the spec's "written in stages 2 to 4": only confirmed books get stored, which keeps the shared table clean and still lets the next reader hit stage 1.

- [ ] **Step 1: Write failing tests** with a fake `Stored` and fake `Source`s (structs with canned results and a call counter): `TestStage0Barcode` (barcode found in stored: stage 0, no source called); `TestStage1Stored` (no barcode, stored has the title: stage 1, sources not called); `TestStage2FallsThroughGoogleError` (first source errors, second returns the book: stage 2, candidate present); `TestStage3Text` (stage 2 empty, text search returns one good and one poor candidate: stage 3, only the good one); `TestNothingFound` (all empty or erroring: stage -1, empty slice, no panic). `TestIdentifyRoute`: authenticated `POST /v1/identify` with the Task 3 blocks against a pipeline with a fake source returns 200 and `stage` 2; a body over 1 MB returns 413.

- [ ] **Step 2: Run** `go test ./internal/... -run 'TestStage|TestNothingFound|TestIdentifyRoute' -v`. Expected: FAIL to compile.

- [ ] **Step 3: Implement** `pipeline.go` and the route.

- [ ] **Step 4: Run** the same command. Expected: PASS.

- [ ] **Step 5: Commit** `feat(backend): staged book identification`.

---

### Task 8: Library routes

**Files:**
- Create: `backend/internal/store/library.go`, `backend/internal/api/library.go`
- Test: `backend/internal/store/library_test.go`, `backend/internal/api/library_test.go`

**Interfaces:**
- Consumes: `SaveBook`, `auth.UserID`, `Candidate`.
- Produces: `store.Shelf{ID, BookID int64; Status string; CurrentPage *int; Rating *int; StartedOn, FinishedOn *time.Time; CoverKey *string; Book identify.Candidate}`; `store.ListShelf(ctx, db, userID) ([]Shelf, error)` (newest first); `store.AddToShelf(ctx, db, userID, bookID int64, status string, today time.Time) (Shelf, created bool, err error)`; `store.UpdateShelf(ctx, db, userID, id int64, p Patch, today time.Time) (Shelf, error)` returning `pgx.ErrNoRows` when the id is not the user's; `store.DeleteShelf(ctx, db, userID, id int64) error` (same rule); `Patch{Status *string; CurrentPage, Rating *int; StartedOn, FinishedOn *time.Time}`; `store.ApplyStatus(s Shelf, newStatus string, today time.Time) Shelf` (the date rule from Global Constraints).

Routes: `GET /v1/library` → `[Shelf]`; `POST /v1/library {bookId}` or `{candidate}` (a candidate without `bookId` is saved with `SaveBook` first) plus `status` (default `want`) → 201 new, 200 existing; `PATCH /v1/library/{id}` → 200, 404 not yours, 400 bad status or rating; `DELETE /v1/library/{id}` → 204, 404 not yours. Dates in JSON as `YYYY-MM-DD`.

- [ ] **Step 1: Write failing tests.** `TestApplyStatus`: want→reading sets `StartedOn` to today; reading→read sets `FinishedOn`; reading→reading keeps the original `StartedOn`. `TestLibraryFlow` (two device secrets A and B): A adds a candidate (201), adds the same book again (200, same id, list length 1); A patches status `reading` and sees `startedOn`; B's `PATCH` and `DELETE` on A's id return 404 and A's entry is unchanged; B adds the same book by `bookId` (201) and the `books` table still has one row; A deletes (204) and A's list is empty while B's still has the book; `PATCH` with `status:"finished"` returns 400.

- [ ] **Step 2: Run** `go test ./internal/... -run 'TestApplyStatus|TestLibraryFlow' -v`. Expected: FAIL to compile.

- [ ] **Step 3: Implement** store functions and routes.

- [ ] **Step 4: Run** the same command. Expected: PASS.

- [ ] **Step 5: Commit** `feat(backend): personal Library routes`.

---

### Task 9: Wiring, docs, deploy notes

**Files:**
- Modify: `backend/main.go`, `README.md`
- Create: `backend/README.md`

**Interfaces:**
- Consumes: `LoadConfig`, `api.Routes`, `identify.GoogleBooks`, `identify.OpenLibrary`, the store adapters.

- [ ] **Step 1: Wire `main.go`**: `LoadConfig`; pool from `DATABASE_URL_POOLED` (fall back to `DATABASE_URL`); `Pipeline{Stored: storeAdapter{pool}, Sources: [GoogleBooks{Key: cfg.GoogleBooksKey}, OpenLibrary{}]}`; `http.ListenAndServe(":"+port, api.Routes(...))`.

- [ ] **Step 2: Run** `cd backend && go vet ./... && go test ./...`. Expected: all PASS (database tests run, since `.env` supplies `DATABASE_URL`).

- [ ] **Step 3: Smoke test locally**: `go run ./cmd/migrate` (applies `001_init.sql` to the owner's database: tell the owner before running it, since it changes their database), then `go run .` and `curl -s localhost:8080/health` → `{"ok":true}`; `POST /v1/devices` with a fresh 43-char secret → a `userId`.

- [ ] **Step 4: Write `backend/README.md`**: run locally, migrate, test, and the Vercel steps the owner performs (new project, Root Directory `backend`, framework preset Go, the env variables from `.env.example`, deploy). Add one line to the root README's table pointing to it.

- [ ] **Step 5: Commit** `feat(backend): wire the server; backend README`.
