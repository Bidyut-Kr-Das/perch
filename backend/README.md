# Perch backend

One Go server (standard library plus the pgx Postgres driver and go-oidc for Google sign-in) for the Library. It never sees anything from Vault.

## Run it

Copy `.env.example` to `.env` and fill it in, then, from this folder:

```bash
go run ./cmd/migrate   # create or update the tables (uses DATABASE_URL)
go run .               # http://localhost:8080/health
go test ./...          # database tests run in their own throwaway schema and skip without DATABASE_URL
```

Database changes are numbered SQL files in `internal/store/migrations`. Add a new one; never edit one that has been applied.

## Deploy to Vercel

1. New project from this repository, Root Directory `backend`, Framework Preset Go.
2. Add the variables from `.env.example` under Settings > Environment Variables.
3. Run `go run ./cmd/migrate` once from this folder, and again whenever a migration is added.
4. Deploy, then open `/health`.

## API

JSON in and out. Everything except `/health` needs `X-Perch-Code: <access code>`, one of those in `ACCESS_CODES`; without it the answer is 403.
Everything except `/health` and `POST /v1/devices` needs `Authorization: Bearer <device secret>`.

| Route | What |
|---|---|
| `GET /health` | `{"ok":true}` |
| `POST /v1/devices` | `{secret}`, 32 random bytes in base64url. Registers the phone; repeating it is safe. |
| `POST /v1/google` | `{idToken}` from Sign in with Google, its nonce the hex SHA-256 of the device secret. Answers `{email}`. Ties the Library to the account, or joins the one the account already has. 400 for a bad token, 409 when it is tied to another account. |
| `POST /v1/identify` | `{barcode?, blocks:[{text, top, left, height}]}`. Answers `{stage, candidates, series?, seriesNumber?}`, each candidate with a `bookId`; stage -1 is nothing found. |
| `POST /v1/identify/photo` | A JPEG of the cover, up to 2 MB, when `identify` answered `photo: true`. Gemini reads it. Same answer as `identify`. |
| `GET /v1/books/{id}/covers` | Addresses of every cover the book databases and Amazon have for this book, its own first. Some Amazon ones are a single blank pixel. |
| `GET /v1/books/{id}/amazon` | `{url}`: the amazon.in page of an edition that is sold, or empty. `identify` gives the same for its best match, as `amazon`. |
| `GET /v1/library` | The caller's books, newest first. |
| `POST /v1/library` | `{bookId, status?, series?, seriesNumber?}`. 201 when added, 200 when it was already there. |
| `PATCH` or `POST /v1/library/{id}` | Any of `status`, `currentPage`, `rating`, `startedOn`, `finishedOn`, `series`, `seriesNumber`, `cover` (one of the addresses above). Rating 0 or an empty text clears it. |
| `DELETE /v1/library/{id}` | 204 |

Statuses: `want`, `reading`, `read`, `on_hold`, `dropped`.
