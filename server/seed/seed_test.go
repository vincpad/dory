package seed_test

import (
	"bytes"
	"strings"
	"testing"
	"time"

	"github.com/pocketbase/pocketbase/tests"

	"github.com/todo-kickoff/server/clock"
	"github.com/todo-kickoff/server/domain"
	_ "github.com/todo-kickoff/server/migrations"
	"github.com/todo-kickoff/server/seed"
)

func TestSeedIsCompleteAndIdempotent(t *testing.T) {
	app, err := tests.NewTestApp(t.TempDir())
	if err != nil {
		t.Fatal(err)
	}
	defer app.Cleanup()
	domain.Register(app, clock.System)

	loc, _ := time.LoadLocation(clock.DefaultTimezone)
	now := time.Date(2026, 12, 19, 10, 0, 0, 0, loc)

	var out bytes.Buffer
	if err := seed.Run(app, now, seed.DefaultPassword, &out); err != nil {
		t.Fatal(err)
	}

	counts := map[string]int64{"users": 2, "spaces": 4, "tasks": 18, "project_members": 7, "completions": 1}
	for collection, want := range counts {
		got, err := app.CountRecords(collection)
		if err != nil {
			t.Fatal(err)
		}
		if got != want {
			t.Errorf("%s: got %d, want %d", collection, got, want)
		}
	}

	if n, _ := app.FindRecordsByFilter("tasks", "due_date < '2026-12-19' && due_date != ''", "", 0, 0); len(n) == 0 {
		t.Error("expected overdue tasks")
	}
	if n, _ := app.FindRecordsByFilter("tasks", "rrule != ''", "", 0, 0); len(n) < 3 {
		t.Error("expected recurring tasks")
	}
	if n, _ := app.FindRecordsByFilter("tasks", "parent_id != ''", "", 0, 0); len(n) < 3 {
		t.Error("expected subtasks")
	}

	// Positions must be valid fractional index keys: "a" + one base-62 digit
	// (shared/fixtures/fractional_index.json rejects e.g. "a10").
	tasks, _ := app.FindRecordsByFilter("tasks", "", "", 0, 0)
	for _, task := range tasks {
		p := task.GetString("position")
		if len(p) != 2 || p[0] != 'a' {
			t.Errorf("invalid position key %q", p)
		}
	}

	out.Reset()
	if err := seed.Run(app, now, seed.DefaultPassword, &out); err != nil {
		t.Fatal(err)
	}
	if !strings.Contains(out.String(), "already done") {
		t.Fatalf("second run should be a no-op, got %q", out.String())
	}
	if n, _ := app.CountRecords("tasks"); n != counts["tasks"] {
		t.Fatalf("second run created tasks: %d", n)
	}
}
