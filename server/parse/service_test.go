package parse_test

import (
	"errors"
	"fmt"
	"net/http"
	"os"
	"strings"
	"testing"
	"time"

	"github.com/pocketbase/dbx"
	"github.com/pocketbase/pocketbase/core"
	"github.com/pocketbase/pocketbase/tests"

	"github.com/todo-kickoff/server/clock"
	"github.com/todo-kickoff/server/domain"
	_ "github.com/todo-kickoff/server/migrations"
	"github.com/todo-kickoff/server/parse"
)

// Frozen now: 2026-12-19T10:00 Europe/Paris.
var testNow = time.Date(2026, 12, 19, 9, 0, 0, 0, time.UTC)

const userID = "parseuser000001"

var fx struct {
	dataDir, token, persoInbox, proInbox, maisonID string
}

func TestMain(m *testing.M) {
	code, err := run(m)
	if err != nil {
		fmt.Fprintln(os.Stderr, "fixture:", err)
		os.Exit(1)
	}
	os.Exit(code)
}

func run(m *testing.M) (int, error) {
	empty, err := os.MkdirTemp("", "todo_parse_")
	if err != nil {
		return 0, err
	}
	defer os.RemoveAll(empty)
	app, err := tests.NewTestApp(empty)
	if err != nil {
		return 0, err
	}
	fx.dataDir = app.DataDir()
	defer os.RemoveAll(fx.dataDir)
	domain.Register(app, clock.Fixed(testNow))

	users, _ := app.FindCollectionByNameOrId("users")
	u := core.NewRecord(users)
	u.Id = userID
	u.SetEmail("parse@example.com")
	u.SetPassword("password123")
	if err := app.Save(u); err != nil {
		return 0, err
	}
	if fx.token, err = u.NewAuthToken(); err != nil {
		return 0, err
	}
	for name, dst := range map[string]*string{"Perso": &fx.persoInbox, "Pro": &fx.proInbox} {
		m, err := app.FindFirstRecordByFilter("project_members",
			"user_id = {:u} && project_id.is_inbox = true && space_id.name = {:s}", dbx.Params{"u": userID, "s": name})
		if err != nil {
			return 0, err
		}
		*dst = m.GetString("project_id")
	}
	projects, _ := app.FindCollectionByNameOrId("projects")
	p := core.NewRecord(projects)
	p.Set("owner_id", userID)
	p.Set("name", "Maison")
	if err := app.Save(p); err != nil {
		return 0, err
	}
	fx.maisonID = p.Id

	if err := app.ClearBootstrap(); err != nil {
		return 0, err
	}
	return m.Run(), nil
}

func newApp(t testing.TB) *tests.TestApp {
	app, err := tests.NewTestApp(fx.dataDir)
	if err != nil {
		t.Fatal(err)
	}
	clk := clock.Fixed(testNow)
	domain.Register(app, clk)
	(&parse.Service{Provider: parse.Fake{}, Clock: clk}).Register(app)
	return app
}

func scenario(name, token, body string, status int, expected ...string) tests.ApiScenario {
	s := tests.ApiScenario{
		Name: name, Method: http.MethodPost, URL: "/api/parse",
		Body:           strings.NewReader(body),
		Headers:        map[string]string{"Content-Type": "application/json"},
		ExpectedStatus: status, ExpectedContent: expected, TestAppFactory: newApp,
	}
	if token != "" {
		s.Headers["Authorization"] = token
	}
	return s
}

func TestParseEndpoint(t *testing.T) {
	for _, s := range []tests.ApiScenario{
		scenario("requires authentication", "", `{"text":"x"}`, http.StatusUnauthorized, `"status":401`),
		scenario("empty text", fx.token, `{"text":"  "}`, http.StatusBadRequest, `"status":400`),
		scenario("too long", fx.token, `{"text":"`+strings.Repeat("a", 2001)+`"}`, http.StatusBadRequest, `"status":400`),
		scenario("unknown timezone", fx.token, `{"text":"x","timezone":"Mars/Base"}`, http.StatusBadRequest, `"status":400`),
		scenario("bad now", fx.token, `{"text":"x","now":"tomorrow"}`, http.StatusBadRequest, `"status":400`),
		scenario("parses with the user's context and the server clock", fx.token,
			`{"text":"appeler le plombier demain 9h urgent"}`, http.StatusOK,
			`"status":"ok"`, `"provider":"fake"`, `"title":"Appeler le plombier"`, `"due_date":"2026-12-20"`,
			`"due_time":"09:00"`, `"priority":1`, `"project_id":"`+fx.persoInbox+`"`,
			// default reminder (15 min) added to the timed task
			`"reminders":[{"offset_minutes":-15}]`),
		scenario("client-provided now and timezone", fx.token,
			`{"text":"demain","now":"2027-03-28T23:30:00Z","timezone":"Europe/Paris"}`, http.StatusOK,
			// 23:30 UTC is already the 29th in Paris (summer time): tomorrow is the 30th.
			`"due_date":"2027-03-30"`),
		scenario("resolves a project of the user", fx.token, `{"text":"ranger #maison"}`, http.StatusOK,
			`"project_id":"`+fx.maisonID+`"`),
		func() tests.ApiScenario {
			s := scenario("provider unavailable -> to_parse, without leaking the provider error", fx.token,
				`{"text":"__fail__ acheter du pain"}`, http.StatusOK, `"status":"to_parse"`, `"error":"unavailable"`)
			s.NotExpectedContent = []string{"llm unavailable", "detail"}
			return s
		}(),
		scenario("quota exceeded -> to_parse", fx.token, `{"text":"__quota__ x"}`, http.StatusOK,
			`"status":"to_parse"`, `"error":"quota"`),
		scenario("multiple tasks from one dictation", fx.token,
			`{"text":"acheter du pain demain. ranger #maison puis appeler maman à 18h","multiple":true}`, http.StatusOK,
			`"status":"ok"`, `"items":[{"draft":{"title":"Acheter du pain"`, `"due_date":"2026-12-20"`,
			`"title":"Ranger"`, `"project_id":"`+fx.maisonID+`"`, `"title":"Appeler maman"`, `"due_time":"18:00"`),
		scenario("dictation without any task", fx.token, `{"text":"euh non rien","multiple":true}`, http.StatusOK,
			`"status":"ok"`, `"items":[]`),
		scenario("multiple: provider failure -> to_parse", fx.token, `{"text":"__fail__ x. y","multiple":true}`,
			http.StatusOK, `"status":"to_parse"`, `"items":[]`, `"error":"unavailable"`),
	} {
		s.Test(t)
	}
}

func newTask(t *testing.T, app core.App, title, raw string) *core.Record {
	t.Helper()
	c, _ := app.FindCollectionByNameOrId("tasks")
	r := core.NewRecord(c)
	r.Set("project_id", fx.persoInbox)
	r.Set("title", title)
	r.Set("raw_input", raw)
	r.Set("status", "to_parse")
	if err := app.Save(r); err != nil {
		t.Fatal(err)
	}
	return r
}

func TestRetryPendingAppliesDrafts(t *testing.T) {
	app := newApp(t)
	defer app.Cleanup()
	svc := &parse.Service{Provider: parse.Fake{}, Clock: clock.Fixed(testNow)}

	task := newTask(t, app, "acheter pain demain 9h : baguette, croissants", "acheter pain demain 9h : baguette, croissants")
	moved := newTask(t, app, "ranger #maison", "")
	failing := newTask(t, app, "__fail__ plus tard", "__fail__ plus tard")

	n, err := svc.RetryPending(app)
	if err != nil || n != 2 {
		t.Fatalf("parsed %d, err %v", n, err)
	}

	got, _ := app.FindRecordById("tasks", task.Id)
	created := got.GetDateTime("created_at").Time().In(mustLoc(t))
	wantDate := created.AddDate(0, 0, 1).Format(time.DateOnly)
	if got.GetString("status") != "open" || got.GetString("title") != "Acheter pain" ||
		got.GetString("due_date") != wantDate || got.GetString("due_time") != "09:00" {
		t.Fatalf("task not applied (relative to its creation date %s): %v", wantDate, got.PublicExport())
	}
	subs, _ := app.FindRecordsByFilter("tasks", "parent_id = {:p}", "position", 0, 0, dbx.Params{"p": task.Id})
	if len(subs) != 2 || subs[0].GetString("title") != "Baguette" || subs[1].GetString("title") != "Croissants" {
		t.Fatalf("subtasks: %d", len(subs))
	}
	rems, _ := app.FindRecordsByFilter("reminders", "task_id = {:t}", "", 0, 0, dbx.Params{"t": task.Id})
	if len(rems) != 1 || rems[0].GetInt("offset_minutes") != -15 || rems[0].GetString("user_id") != userID {
		t.Fatalf("default reminder for the owner: %d", len(rems))
	}

	got, _ = app.FindRecordById("tasks", moved.Id)
	if got.GetString("project_id") != fx.maisonID || got.GetString("title") != "Ranger" {
		t.Fatalf("project not applied: %v", got.PublicExport())
	}
	got, _ = app.FindRecordById("tasks", failing.Id)
	if got.GetString("status") != "to_parse" {
		t.Fatal("a failing task must stay to_parse")
	}
}

func TestRetryPendingStopsOnQuota(t *testing.T) {
	app := newApp(t)
	defer app.Cleanup()
	svc := &parse.Service{Provider: parse.Fake{}, Clock: clock.Fixed(testNow)}
	newTask(t, app, "__quota__", "__quota__")
	later := newTask(t, app, "lire", "lire")

	n, err := svc.RetryPending(app)
	if !errors.Is(err, parse.ErrQuota) || n != 0 {
		t.Fatalf("want quota error before any parse, got %d %v", n, err)
	}
	got, _ := app.FindRecordById("tasks", later.Id)
	if got.GetString("status") != "to_parse" {
		t.Fatal("tasks after a quota error must wait for the next run")
	}
}

func mustLoc(t *testing.T) *time.Location {
	loc, err := time.LoadLocation(clock.DefaultTimezone)
	if err != nil {
		t.Fatal(err)
	}
	return loc
}
