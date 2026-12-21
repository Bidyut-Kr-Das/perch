package store

import "testing"

func TestApplyStatus(t *testing.T) {
	d := func(s string) *string { return &s }
	show := func(s *string) string {
		if s == nil {
			return "-"
		}
		return *s
	}
	for name, c := range map[string]struct {
		in                Shelf
		status            string
		started, finished string
	}{
		"start":               {Shelf{Status: "want"}, "reading", "2026-12-21", "-"},
		"finish":              {Shelf{Status: "reading", StartedOn: d("2026-12-01")}, "read", "2026-12-01", "2026-12-21"},
		"still reading":       {Shelf{Status: "reading", StartedOn: d("2026-12-01")}, "reading", "2026-12-01", "-"},
		"read again":          {Shelf{Status: "read", FinishedOn: d("2026-12-05")}, "read", "-", "2026-12-05"},
		"finished by mistake": {Shelf{Status: "read", StartedOn: d("2026-12-01"), FinishedOn: d("2026-12-05")}, "reading", "2026-12-01", "-"},
		"on hold":             {Shelf{Status: "reading", StartedOn: d("2026-12-01")}, "on_hold", "2026-12-01", "-"},
	} {
		got := ApplyStatus(c.in, c.status, "2026-12-21")
		if got.Status != c.status || show(got.StartedOn) != c.started || show(got.FinishedOn) != c.finished {
			t.Errorf("%s: %s started %s finished %s", name, got.Status, show(got.StartedOn), show(got.FinishedOn))
		}
	}
}
