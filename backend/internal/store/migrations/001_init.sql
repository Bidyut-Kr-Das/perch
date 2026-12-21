create table users (
    id         bigserial primary key,
    google_sub text unique,
    email      text,
    created_at timestamptz not null default now()
);

-- One row per install. Only the hash of the device secret is kept.
create table devices (
    id            bigserial primary key,
    user_id       bigint not null references users on delete cascade,
    secret_sha256 bytea  not null unique,
    created_at    timestamptz not null default now(),
    last_seen_at  timestamptz not null default now()
);

-- Shared by everyone: details of a book, stored once.
create table books (
    id              bigserial primary key,
    title           text not null,
    subtitle        text,
    description     text,
    pages           int,
    published       text, -- YYYY, YYYY-MM or YYYY-MM-DD: as precise as the source
    genres          text[] not null default '{}',
    cover_url       text,
    isbns           text[] not null default '{}',
    google_books_id text,
    open_library_id text,
    average_rating  real,
    created_at      timestamptz not null default now(),
    updated_at      timestamptz not null default now()
);
create index books_isbns on books using gin (isbns);
create index books_title on books (lower(replace(title, '’', '''')));

create table authors (
    id   bigserial primary key,
    name text not null
);
create unique index authors_name on authors (lower(name));

create table book_authors (
    book_id   bigint not null references books on delete cascade,
    author_id bigint not null references authors on delete cascade,
    position  int    not null,
    primary key (book_id, author_id)
);

create table series (
    id   bigserial primary key,
    name text not null
);
create unique index series_name on series (lower(name));

create table book_series (
    book_id   bigint not null references books on delete cascade,
    series_id bigint not null references series on delete cascade,
    number    text,
    primary key (book_id, series_id)
);

-- One person's copy of a book.
create table user_books (
    id           bigserial primary key,
    user_id      bigint not null references users on delete cascade,
    book_id      bigint not null references books,
    status       text   not null check (status in ('want', 'reading', 'read', 'on_hold', 'dropped')),
    current_page int check (current_page >= 0),
    rating       smallint check (rating between 1 and 5),
    started_on   date,
    finished_on  date,
    cover_key    text,
    created_at   timestamptz not null default now(),
    updated_at   timestamptz not null default now(),
    unique (user_id, book_id)
);
