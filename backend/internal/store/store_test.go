package store_test

import (
	"context"
	"testing"

	"perch/backend/internal/store"
	"perch/backend/internal/testdb"
)

func TestMigrateTwice(t *testing.T) {
	ctx := context.Background()
	db := testdb.Pool(t)
	applied, err := store.Migrate(ctx, db)
	if err != nil || len(applied) != 0 {
		t.Fatalf("second run: applied %v, err %v", applied, err)
	}
	var n int
	if err := db.QueryRow(ctx, "select count(*) from schema_migrations").Scan(&n); err != nil || n != 1 {
		t.Fatalf("schema_migrations: %d, %v", n, err)
	}
	var user, book int64
	if err := db.QueryRow(ctx, "insert into users default values returning id").Scan(&user); err != nil {
		t.Fatal(err)
	}
	if err := db.QueryRow(ctx, "insert into books (title) values ('x') returning id").Scan(&book); err != nil {
		t.Fatal(err)
	}
	if _, err := db.Exec(ctx, "insert into user_books (user_id, book_id, status) values ($1, $2, 'finished')", user, book); err == nil {
		t.Fatal("status 'finished' was accepted")
	}
}
