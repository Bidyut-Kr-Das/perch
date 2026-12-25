-- Owned, or else on the wishlist.
alter table user_books add column owned boolean not null default false;
