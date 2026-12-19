package domain_test

import (
	"encoding/json"
	"net/http"
	"strings"
	"testing"
	"time"

	"github.com/pocketbase/dbx"
	"github.com/pocketbase/pocketbase/core"
	"github.com/pocketbase/pocketbase/tests"

	"github.com/todo-kickoff/server/clock"
	"github.com/todo-kickoff/server/domain"
)

const recurringID = "00000000-0000-4000-8000-0000000000a1"

// newRecurring creates a recurring task in the shared project, with one done
// and one open subtask, an absolute and an offset reminder.
func newRecurring(t testing.TB, app core.App, rule, due string, extra map[string]any) *core.Record {
	t.Helper()
	data := map[string]any{"id": recurringID, "project_id": sharedProjectID, "title": "Récurrente",
		"rrule": rule, "due_date": due, "due_time": "08:00"}
	for k, v := range extra {
		data[k] = v
	}
	task := save(t, app, "tasks", data)
	save(t, app, "tasks", map[string]any{"project_id": sharedProjectID, "parent_id": task.Id, "title": "fait", "status": "done"})
	save(t, app, "tasks", map[string]any{"project_id": sharedProjectID, "parent_id": task.Id, "title": "à faire"})
	return task
}

func save(t testing.TB, app core.App, collection string, data map[string]any) *core.Record {
	t.Helper()
	r := core.NewRecord(mustCollection(app, collection))
	r.Load(data)
	if err := app.Save(r); err != nil {
		t.Fatalf("%s %v: %v", collection, data, err)
	}
	return r
}

func completionCount(t testing.TB, app core.App, taskID string) int {
	n, err := app.CountRecords("completions", dbx.HashExp{"task_id": taskID})
	if err != nil {
		t.Fatal(err)
	}
	return int(n)
}

func completeScenario(name, token, taskID, body string, status int, expected ...string) tests.ApiScenario {
	s := sc(name, http.MethodPost, "/api/tasks/"+taskID+"/complete", token, body, status, expected...)
	if body == "" {
		s.Body = strings.NewReader("{}")
		s.Headers["Content-Type"] = "application/json"
	}
	return s
}

func TestCompleteEndpoint(t *testing.T) {
	recurringFactory := func(t testing.TB) *tests.TestApp {
		app := newApp(t)
		newRecurring(t, app, "FREQ=MONTHLY;BYMONTHDAY=-1", "2026-12-31", nil)
		return app
	}
	withRecurring := func(s tests.ApiScenario) tests.ApiScenario {
		s.TestAppFactory = recurringFactory
		return s
	}

	scenarios := []tests.ApiScenario{
		completeScenario("anonymous", "", sharedTaskID, "{}", http.StatusUnauthorized),
		completeScenario("outsider cannot complete a shared task", fx.carolToken, sharedTaskID, "", http.StatusNotFound),
		completeScenario("other user cannot complete a private task", fx.bobToken, aliceTaskID, "", http.StatusNotFound),
		completeScenario("invalid occurrence date", fx.aliceToken, sharedTaskID, `{"occurrence_date":"31/12"}`, http.StatusBadRequest),
		func() tests.ApiScenario {
			s := completeScenario("member completes a one-off task", fx.bobToken, sharedTaskID, "", http.StatusOK,
				`"done":true`, `"advanced":false`, `"status":"done"`)
			s.AfterTestFunc = func(t testing.TB, app *tests.TestApp, res *http.Response) {
				// The fixture already holds the 2026-12-18 completion; today's is added.
				if n := completionCount(t, app, sharedTaskID); n != 2 {
					t.Fatalf("completions: %d", n)
				}
				c, err := app.FindFirstRecordByFilter("completions", "task_id = {:t} && occurrence_date = '2026-12-19'",
					dbx.Params{"t": sharedTaskID})
				if err != nil || c.GetString("completed_by") != bobID {
					t.Fatalf("completion of today by bob: %v", err)
				}
			}
			return s
		}(),
		func() tests.ApiScenario {
			s := withRecurring(completeScenario("recurring task advances", fx.aliceToken, recurringID,
				`{"device_id":"web-1"}`, http.StatusOK, `"advanced":true`, `"done":false`, `"due_date":"2027-01-31"`, `"status":"open"`))
			s.AfterTestFunc = func(t testing.TB, app *tests.TestApp, res *http.Response) {
				subs, _ := app.FindRecordsByFilter("tasks", "parent_id = {:p}", "", 0, 0, dbx.Params{"p": recurringID})
				for _, sub := range subs {
					if sub.GetString("status") != "open" {
						t.Fatalf("subtask %q not unchecked", sub.GetString("title"))
					}
				}
				c, err := app.FindFirstRecordByData("completions", "task_id", recurringID)
				if err != nil || c.GetString("occurrence_date") != "2026-12-31" || c.GetString("device_id") != "web-1" {
					t.Fatalf("completion row: %v", err)
				}
			}
			return s
		}(),
		withRecurring(completeScenario("a stale occurrence is recorded without advancing", fx.aliceToken, recurringID,
			`{"occurrence_date":"2026-11-30"}`, http.StatusOK, `"advanced":false`, `"due_date":"2026-12-31"`)),
	}
	for _, s := range scenarios {
		s.Test(t)
	}
}

func TestCompleteIsIdempotent(t *testing.T) {
	app := newApp(t)
	defer app.Cleanup()
	clk := clock.Fixed(testNow)
	task := newRecurring(t, app, "FREQ=WEEKLY;BYDAY=MO", "2026-12-21", nil)

	// Two devices complete the same occurrence (offline, then sync).
	first, err := domain.CompleteTask(app, clk, task, aliceID, "2026-12-21", "phone")
	if err != nil || !first.Advanced {
		t.Fatalf("first: %+v %v", first, err)
	}
	second, err := domain.CompleteTask(app, clk, task, bobID, "2026-12-21", "laptop")
	if err != nil || !second.Duplicate || second.Advanced {
		t.Fatalf("second must be a no-op: %+v %v", second, err)
	}
	got, _ := app.FindRecordById("tasks", task.Id)
	if got.GetString("due_date") != "2026-12-28" {
		t.Fatalf("an occurrence was skipped: %s", got.GetString("due_date"))
	}
	if n := completionCount(t, app, task.Id); n != 1 {
		t.Fatalf("completions: %d", n)
	}

	// The unique constraint is the last line of defence.
	dup := core.NewRecord(mustCollection(app, "completions"))
	dup.Load(map[string]any{"task_id": task.Id, "occurrence_date": "2026-12-21", "completed_by": aliceID})
	if err := app.Save(dup); err == nil {
		t.Fatal("duplicate completion row accepted")
	}
}

func TestCompleteEndsSeries(t *testing.T) {
	app := newApp(t)
	defer app.Cleanup()
	task := newRecurring(t, app, "FREQ=WEEKLY;BYDAY=MO;COUNT=2", "2026-12-21", nil)
	clk := clock.Fixed(testNow)

	r, err := domain.CompleteTask(app, clk, task, aliceID, "", "")
	if err != nil || !r.Advanced {
		t.Fatalf("first of two: %+v %v", r, err)
	}
	got, _ := app.FindRecordById("tasks", task.Id)
	if got.GetString("rrule") != "FREQ=WEEKLY;BYDAY=MO;COUNT=1" || got.GetString("due_date") != "2026-12-28" {
		t.Fatalf("after first: %s %s", got.GetString("rrule"), got.GetString("due_date"))
	}
	r, err = domain.CompleteTask(app, clk, got, aliceID, "", "")
	if err != nil || !r.Done {
		t.Fatalf("last occurrence must end the series: %+v %v", r, err)
	}
	got, _ = app.FindRecordById("tasks", task.Id)
	if got.GetString("status") != "done" || got.GetDateTime("completed_at").IsZero() {
		t.Fatalf("task not done: %v", got.PublicExport())
	}
	if n := completionCount(t, app, task.Id); n != 2 {
		t.Fatalf("completions: %d", n)
	}
}

// A fixed-time reminder keeps its local wall time when the occurrence moves
// across the spring DST change (29 March 2026 in Paris).
func TestCompleteShiftsAbsoluteRemindersAcrossDST(t *testing.T) {
	app := newApp(t)
	defer app.Cleanup()
	paris, _ := time.LoadLocation("Europe/Paris")
	task := newRecurring(t, app, "FREQ=WEEKLY;BYDAY=SU", "2026-03-22", nil)
	// 08:00 in Paris on 22 March (winter time, UTC+1).
	save(t, app, "reminders", map[string]any{"task_id": task.Id, "user_id": aliceID, "type": "absolute",
		"remind_at": time.Date(2026, 3, 22, 8, 0, 0, 0, paris)})
	save(t, app, "reminders", map[string]any{"task_id": task.Id, "user_id": aliceID, "type": "offset", "offset_minutes": -30})

	clk := clock.Fixed(time.Date(2026, 3, 22, 9, 0, 0, 0, paris))
	if _, err := domain.CompleteTask(app, clk, task, aliceID, "", ""); err != nil {
		t.Fatal(err)
	}
	got, _ := app.FindRecordById("tasks", task.Id)
	if got.GetString("due_date") != "2026-03-29" || got.GetString("due_time") != "08:00" {
		t.Fatalf("next occurrence: %s %s", got.GetString("due_date"), got.GetString("due_time"))
	}
	abs, err := app.FindFirstRecordByFilter("reminders", "task_id = {:t} && type = 'absolute'", dbx.Params{"t": task.Id})
	if err != nil {
		t.Fatal(err)
	}
	at := abs.GetDateTime("remind_at").Time().In(paris)
	if at.Format("2006-01-02 15:04") != "2026-03-29 08:00" {
		t.Fatalf("absolute reminder moved to %s, want 2026-03-29 08:00 local", at.Format("2006-01-02 15:04 MST"))
	}
	off, _ := app.FindFirstRecordByFilter("reminders", "task_id = {:t} && type = 'offset'", dbx.Params{"t": task.Id})
	if off.GetInt("offset_minutes") != -30 {
		t.Fatal("offset reminders follow the due date and are left untouched")
	}
}

func TestCompleteLateRespectsCatchUp(t *testing.T) {
	clk := clock.Fixed(testNow) // Saturday 19 December
	for catchUp, want := range map[bool]string{false: "2026-12-21", true: "2026-12-07"} {
		app := newApp(t)
		task := newRecurring(t, app, "FREQ=WEEKLY;BYDAY=MO", "2026-11-30", map[string]any{"catch_up": catchUp})
		if _, err := domain.CompleteTask(app, clk, task, aliceID, "", ""); err != nil {
			t.Fatal(err)
		}
		got, _ := app.FindRecordById("tasks", task.Id)
		if got.GetString("due_date") != want {
			t.Errorf("catch_up=%v: next %s, want %s", catchUp, got.GetString("due_date"), want)
		}
		// Only the occurrence actually done is recorded.
		if n := completionCount(t, app, task.Id); n != 1 {
			t.Errorf("catch_up=%v: %d completions", catchUp, n)
		}
		app.Cleanup()
	}
}

func TestCompleteResponseShape(t *testing.T) {
	app := newApp(t)
	defer app.Cleanup()
	task := newRecurring(t, app, "FREQ=DAILY", "2026-12-19", nil)
	r, err := domain.CompleteTask(app, clock.Fixed(testNow), task, aliceID, "", "")
	if err != nil {
		t.Fatal(err)
	}
	raw, _ := json.Marshal(r)
	for _, want := range []string{`"advanced":true`, `"duplicate":false`, `"done":false`, `"due_date":"2026-12-20"`} {
		if !strings.Contains(string(raw), want) {
			t.Errorf("response lacks %s: %s", want, raw)
		}
	}
}
