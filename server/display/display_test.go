package display_test

import (
	"bytes"
	"fmt"
	"io"
	"mime/multipart"
	"net/http"
	"os"
	"strings"
	"testing"
	"time"

	"github.com/pocketbase/dbx"
	"github.com/pocketbase/pocketbase/core"
	"github.com/pocketbase/pocketbase/tests"

	"github.com/todo-kickoff/server/clock"
	"github.com/todo-kickoff/server/display"
	"github.com/todo-kickoff/server/domain"
	_ "github.com/todo-kickoff/server/migrations"
	"github.com/todo-kickoff/server/parse"
)

// Frozen "now" (CLAUDE.md): Saturday 2026-12-19 10:00 Europe/Paris.
var testNow = func() time.Time {
	loc, _ := time.LoadLocation(clock.DefaultTimezone)
	return time.Date(2026, 12, 19, 10, 0, 0, 0, loc)
}()

const (
	aliceID = "aliceuser000001"
	bobID   = "bobuser00000001"
	carolID = "caroluser000001"

	sharedProjectID = "00000000-0000-4000-8000-000000000101"
	overdueID       = "00000000-0000-4000-8000-000000000102"
	todayID         = "00000000-0000-4000-8000-000000000103"
	sharedTodayID   = "00000000-0000-4000-8000-000000000104"
	bobTaskID       = "00000000-0000-4000-8000-000000000105"
	subtaskID       = "00000000-0000-4000-8000-000000000106"

	aliceDisplayToken = "alice-display-token-for-tests-only"
	bobDisplayToken   = "bob-display-token-for-tests-only"
	aliceDisplayID    = "alicedisplay001"

	pairingID     = "pairingpending1"
	pairingSecret = "pairing-secret"
	pairingCode   = "K7P4QX"
)

var fx struct {
	dataDir    string
	aliceToken string
	aliceInbox string // Perso inbox
	bobInbox   string
	carolToken string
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
	empty, err := os.MkdirTemp("", "display_empty_")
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
	if err := build(app); err != nil {
		return 0, err
	}
	if err := app.ClearBootstrap(); err != nil {
		return 0, err
	}
	return m.Run(), nil
}

func save(app core.App, collection string, data map[string]any) (*core.Record, error) {
	c, err := app.FindCachedCollectionByNameOrId(collection)
	if err != nil {
		return nil, err
	}
	r := core.NewRecord(c)
	r.Load(data)
	if err := app.Save(r); err != nil {
		return nil, fmt.Errorf("%s %v: %w", collection, data, err)
	}
	return r, nil
}

func inbox(app core.App, userID string) (string, error) {
	m, err := app.FindFirstRecordByFilter("project_members",
		"user_id = {:u} && project_id.is_inbox = true && space_id.name = 'Perso'", dbx.Params{"u": userID})
	if err != nil {
		return "", err
	}
	return m.GetString("project_id"), nil
}

func build(app core.App) error {
	users := map[string]*core.Record{}
	for id, email := range map[string]string{aliceID: "alice@example.com", bobID: "bob@example.com", carolID: "carol@example.com"} {
		c, _ := app.FindCachedCollectionByNameOrId("users")
		u := core.NewRecord(c)
		u.Id = id
		u.SetEmail(email)
		u.SetPassword("password123")
		if err := app.Save(u); err != nil {
			return err
		}
		users[id] = u
	}
	var err error
	if fx.aliceToken, err = users[aliceID].NewAuthToken(); err != nil {
		return err
	}
	if fx.carolToken, err = users[carolID].NewAuthToken(); err != nil {
		return err
	}
	if fx.aliceInbox, err = inbox(app, aliceID); err != nil {
		return err
	}
	if fx.bobInbox, err = inbox(app, bobID); err != nil {
		return err
	}
	steps := []struct {
		c string
		d map[string]any
	}{
		{"projects", map[string]any{"id": sharedProjectID, "owner_id": aliceID, "name": "Maison"}},
		{"project_members", map[string]any{"project_id": sharedProjectID, "user_id": bobID, "role": "member"}},
		{"tasks", map[string]any{"id": overdueID, "project_id": fx.aliceInbox, "title": "Payer le loyer", "due_date": "2026-12-17"}},
		{"tasks", map[string]any{"id": todayID, "project_id": fx.aliceInbox, "title": "Vider la machine", "due_date": "2026-12-19", "due_time": "09:00", "position": "a1"}},
		{"tasks", map[string]any{"id": subtaskID, "project_id": fx.aliceInbox, "parent_id": todayID, "title": "Étendre le linge"}},
		{"tasks", map[string]any{"project_id": fx.aliceInbox, "title": "Réserver le resto", "due_date": "2026-12-22"}},
		{"tasks", map[string]any{"project_id": fx.aliceInbox, "title": "Bien plus tard", "due_date": "2027-01-30"}},
		{"tasks", map[string]any{"project_id": fx.aliceInbox, "title": "Sans date"}},
		{"tasks", map[string]any{"project_id": fx.aliceInbox, "title": "Déjà fait", "due_date": "2026-12-19", "status": "done"}},
		{"tasks", map[string]any{"id": sharedTodayID, "project_id": sharedProjectID, "title": "Courses", "due_date": "2026-12-19"}},
		{"tasks", map[string]any{"id": bobTaskID, "project_id": fx.bobInbox, "title": "Secret de Bob", "due_date": "2026-12-19"}},
		{"displays", map[string]any{"id": aliceDisplayID, "user_id": aliceID, "name": "Bureau", "token_hash": display.Hash(aliceDisplayToken)}},
		{"displays", map[string]any{"user_id": bobID, "name": "Cuisine", "token_hash": display.Hash(bobDisplayToken)}},
	}
	for _, s := range steps {
		if _, err := save(app, s.c, s.d); err != nil {
			return err
		}
	}
	return nil
}

func register(app core.App) {
	clk := clock.Fixed(testNow)
	domain.Register(app, clk)
	(&display.Service{Clock: clk, Parse: &parse.Service{Provider: parse.Fake{}, Clock: clk}}).Register(app)
}

func newApp(t testing.TB) *tests.TestApp {
	app, err := tests.NewTestApp(fx.dataDir)
	if err != nil {
		t.Fatal(err)
	}
	register(app)
	return app
}

func as(token string) map[string]string {
	return map[string]string{"Authorization": "Display " + token}
}

func task(t testing.TB, app core.App, id string) *core.Record {
	r, err := app.FindRecordById("tasks", id)
	if err != nil {
		t.Fatal(err)
	}
	return r
}

func TestToday(t *testing.T) {
	scenarios := []tests.ApiScenario{
		{
			Name: "no token", Method: http.MethodGet, URL: "/api/display/today",
			ExpectedStatus: 401, ExpectedContent: []string{`"data":{}`}, TestAppFactory: newApp,
		},
		{
			Name: "a user session token is not a display token", Method: http.MethodGet, URL: "/api/display/today",
			Headers: map[string]string{"Authorization": fx.aliceToken}, ExpectedStatus: 401,
			ExpectedContent: []string{`"data":{}`}, TestAppFactory: newApp,
		},
		{
			Name:   "alice: overdue, today (timed first, shared project included) and upcoming",
			Method: http.MethodGet, URL: "/api/display/today", Headers: as(aliceDisplayToken),
			ExpectedStatus: 200,
			ExpectedContent: []string{
				`"date":"2026-12-19"`, `"overdue":[{"id":"` + overdueID + `","title":"Payer le loyer"`,
				`"today":[{"id":"` + todayID + `","title":"Vider la machine","due_date":"2026-12-19","due_time":"09:00"`,
				`"title":"Courses"`, `"project":"Maison"`, `"title":"Réserver le resto"`, `"name":"Perso"`,
				`"projects":[`, `"name":"Boîte de réception"`,
			},
			NotExpectedContent: []string{"Secret de Bob", "Bien plus tard", "Sans date", "Déjà fait"},
			TestAppFactory:     newApp,
		},
		{
			Name:   "bob sees the shared task and his own, not alice's private ones",
			Method: http.MethodGet, URL: "/api/display/today", Headers: as(bobDisplayToken),
			ExpectedStatus: 200, ExpectedContent: []string{"Courses", "Secret de Bob"},
			NotExpectedContent: []string{"Payer le loyer", "Vider la machine"},
			TestAppFactory:     newApp,
		},
		{
			Name: "a revoked (deleted) display is refused", Method: http.MethodGet, URL: "/api/display/today",
			Headers: as(aliceDisplayToken), ExpectedStatus: 401, ExpectedContent: []string{`"data":{}`},
			TestAppFactory: func(t testing.TB) *tests.TestApp {
				app := newApp(t)
				d, _ := app.FindRecordById("displays", aliceDisplayID)
				if err := app.Delete(d); err != nil {
					t.Fatal(err)
				}
				return app
			},
		},
	}
	for _, s := range scenarios {
		s.Test(t)
	}
}

func TestTaskActions(t *testing.T) {
	scenarios := []tests.ApiScenario{
		{
			Name: "alice completes her task", Method: http.MethodPost, URL: "/api/display/tasks/" + overdueID + "/complete",
			Headers: as(aliceDisplayToken), ExpectedStatus: 200, ExpectedContent: []string{`"done":true`},
			TestAppFactory: newApp,
			AfterTestFunc: func(t testing.TB, app *tests.TestApp, res *http.Response) {
				if got := task(t, app, overdueID).GetString("status"); got != "done" {
					t.Errorf("status %q, want done", got)
				}
			},
		},
		{
			Name: "bob cannot complete alice's private task", Method: http.MethodPost,
			URL: "/api/display/tasks/" + overdueID + "/complete", Headers: as(bobDisplayToken),
			ExpectedStatus: 404, ExpectedContent: []string{`"data":{}`}, TestAppFactory: newApp,
		},
		{
			Name: "bob completes the shared task", Method: http.MethodPost,
			URL: "/api/display/tasks/" + sharedTodayID + "/complete", Headers: as(bobDisplayToken),
			ExpectedStatus: 200, ExpectedContent: []string{`"done":true`}, TestAppFactory: newApp,
		},
		{
			Name: "postpone to tomorrow", Method: http.MethodPatch, URL: "/api/display/tasks/" + overdueID,
			Headers: as(aliceDisplayToken), Body: strings.NewReader(`{"due_date":"2026-12-20"}`),
			ExpectedStatus: 200, ExpectedContent: []string{`"due_date":"2026-12-20"`}, TestAppFactory: newApp,
		},
		{
			Name: "bad priority", Method: http.MethodPatch, URL: "/api/display/tasks/" + overdueID,
			Headers: as(aliceDisplayToken), Body: strings.NewReader(`{"priority":7}`),
			ExpectedStatus: 400, ExpectedContent: []string{"Priorité"}, TestAppFactory: newApp,
		},
		{
			Name: "delete moves the task and its subtask to the trash", Method: http.MethodPatch,
			URL: "/api/display/tasks/" + todayID, Headers: as(aliceDisplayToken), Body: strings.NewReader(`{"delete":true}`),
			ExpectedStatus: 200, ExpectedContent: []string{`"deleted":true`}, TestAppFactory: newApp,
			AfterTestFunc: func(t testing.TB, app *tests.TestApp, res *http.Response) {
				p, s := task(t, app, todayID).GetString("deleted_at"), task(t, app, subtaskID).GetString("deleted_at")
				if p == "" || p != s {
					t.Errorf("deleted_at parent %q, subtask %q", p, s)
				}
			},
		},
		{
			Name: "bob cannot delete alice's task", Method: http.MethodPatch, URL: "/api/display/tasks/" + todayID,
			Headers: as(bobDisplayToken), Body: strings.NewReader(`{"delete":true}`),
			ExpectedStatus: 404, ExpectedContent: []string{`"data":{}`}, TestAppFactory: newApp,
		},
	}
	for _, s := range scenarios {
		s.Test(t)
	}
}

func voiceBody(t testing.TB, audio []byte) (io.Reader, string) {
	var buf bytes.Buffer
	w := multipart.NewWriter(&buf)
	f, err := w.CreateFormFile("audio", "dictee.wav")
	if err != nil {
		t.Fatal(err)
	}
	_, _ = f.Write(audio)
	_ = w.WriteField("timezone", "Europe/Paris")
	_ = w.Close()
	return &buf, w.FormDataContentType()
}

func TestVoiceAndCreate(t *testing.T) {
	okBody, okType := voiceBody(t, []byte("RIFF....WAVEdata"+parse.FakeAudioMarker+"Acheter du pain demain. Appeler maman.\x00"))
	quotaBody, quotaType := voiceBody(t, []byte("RIFF....WAVEdata"+parse.FakeAudioMarker+"__quota__"))
	mp3Body, mp3Type := voiceBody(t, []byte("ID3 not a wav"))
	scenarios := []tests.ApiScenario{
		{
			Name: "dictation: transcript and drafts, nothing created", Method: http.MethodPost, URL: "/api/display/voice",
			Headers: map[string]string{"Authorization": "Display " + aliceDisplayToken, "Content-Type": okType},
			Body:    okBody, ExpectedStatus: 200,
			ExpectedContent: []string{`"status":"ok"`, `"transcript":"Acheter du pain demain. Appeler maman."`,
				`"title":"Acheter du pain"`, `"due_date":"2026-12-20"`, `"title":"Appeler maman"`},
			TestAppFactory: newApp,
			AfterTestFunc: func(t testing.TB, app *tests.TestApp, res *http.Response) {
				if n, _ := app.CountRecords("tasks", dbx.HashExp{"title": "Acheter du pain"}); n != 0 {
					t.Errorf("voice created %d tasks, want 0", n)
				}
			},
		},
		{
			Name: "quota: the device keeps the recording", Method: http.MethodPost, URL: "/api/display/voice",
			Headers: map[string]string{"Authorization": "Display " + aliceDisplayToken, "Content-Type": quotaType},
			Body:    quotaBody, ExpectedStatus: 200, ExpectedContent: []string{`"status":"to_parse"`, `"error":"quota"`},
			TestAppFactory: newApp,
		},
		{
			Name: "not a WAV", Method: http.MethodPost, URL: "/api/display/voice",
			Headers: map[string]string{"Authorization": "Display " + aliceDisplayToken, "Content-Type": mp3Type},
			Body:    mp3Body, ExpectedStatus: 400, ExpectedContent: []string{"WAV"}, TestAppFactory: newApp,
		},
		{
			Name: "create the kept tasks at the end of the inbox", Method: http.MethodPost, URL: "/api/display/tasks",
			Headers: as(aliceDisplayToken),
			Body: strings.NewReader(`{"timezone":"Europe/Paris","transcript":"Acheter du pain demain.","tasks":[` +
				`{"title":"Acheter du pain","due_date":"2026-12-20","priority":4,"project_id":"` + fx.aliceInbox + `"}]}`),
			ExpectedStatus: 200, ExpectedContent: []string{`"created":["`}, TestAppFactory: newApp,
			AfterTestFunc: func(t testing.TB, app *tests.TestApp, res *http.Response) {
				r, err := app.FindFirstRecordByData("tasks", "title", "Acheter du pain")
				if err != nil {
					t.Fatal(err)
				}
				if r.GetString("due_date") != "2026-12-20" || r.GetString("position") != "a2" ||
					r.GetString("raw_input") != "Acheter du pain demain." || r.GetString("status") != "open" {
					t.Errorf("created task %v", r.PublicExport())
				}
			},
		},
		{
			Name: "cannot create in another user's project", Method: http.MethodPost, URL: "/api/display/tasks",
			Headers:        as(aliceDisplayToken),
			Body:           strings.NewReader(`{"tasks":[{"title":"Intrus","priority":4,"project_id":"` + fx.bobInbox + `"}]}`),
			ExpectedStatus: 400, ExpectedContent: []string{"inaccessible"}, TestAppFactory: newApp,
		},
	}
	for _, s := range scenarios {
		s.Test(t)
	}
}

// withPairing adds a pending pairing request (code K7P4QX, known secret).
func withPairing(expires time.Time, claimed bool) func(testing.TB) *tests.TestApp {
	return func(t testing.TB) *tests.TestApp {
		app := newApp(t)
		data := map[string]any{"id": pairingID, "code": pairingCode, "secret_hash": display.Hash(pairingSecret),
			"name": "Écran e-ink", "expires_at": expires}
		if claimed {
			data["display_id"] = aliceDisplayID
			data["token"] = "fresh-token"
		}
		if _, err := save(app, "display_pairings", data); err != nil {
			t.Fatal(err)
		}
		return app
	}
}

func TestPairing(t *testing.T) {
	soon, past := testNow.Add(5*time.Minute), testNow.Add(-time.Minute)
	poll := func(secret string) io.Reader {
		return strings.NewReader(`{"pairing_id":"` + pairingID + `","secret":"` + secret + `"}`)
	}
	scenarios := []tests.ApiScenario{
		{
			Name: "the device asks for a code", Method: http.MethodPost, URL: "/api/display/pair",
			Body: strings.NewReader(`{"name":"Bureau"}`), ExpectedStatus: 200,
			ExpectedContent: []string{`"code":"`, `"secret":"`, `"pairing_id":"`}, TestAppFactory: newApp,
		},
		{
			Name: "pending until claimed", Method: http.MethodPost, URL: "/api/display/pair/poll", Body: poll(pairingSecret),
			ExpectedStatus: 200, ExpectedContent: []string{`"status":"pending"`}, TestAppFactory: withPairing(soon, false),
		},
		{
			Name: "wrong secret", Method: http.MethodPost, URL: "/api/display/pair/poll", Body: poll("nope"),
			ExpectedStatus: 404, ExpectedContent: []string{`"data":{}`}, TestAppFactory: withPairing(soon, true),
		},
		{
			Name: "claimed: the token is given once", Method: http.MethodPost, URL: "/api/display/pair/poll",
			Body: poll(pairingSecret), ExpectedStatus: 200,
			ExpectedContent: []string{`"status":"paired"`, `"token":"fresh-token"`}, TestAppFactory: withPairing(soon, true),
			AfterTestFunc: func(t testing.TB, app *tests.TestApp, res *http.Response) {
				if _, err := app.FindRecordById("display_pairings", pairingID); err == nil {
					t.Error("pairing request still there after the token was fetched")
				}
			},
		},
		{
			Name: "a user claims the code (dashes and case ignored)", Method: http.MethodPost, URL: "/api/displays/claim",
			Headers: map[string]string{"Authorization": fx.carolToken}, Body: strings.NewReader(`{"code":"k7p-4qx"}`),
			ExpectedStatus: 200, ExpectedContent: []string{`"name":"Écran e-ink"`}, TestAppFactory: withPairing(soon, false),
			AfterTestFunc: func(t testing.TB, app *tests.TestApp, res *http.Response) {
				p, err := app.FindRecordById("display_pairings", pairingID)
				if err != nil || p.GetString("token") == "" {
					t.Fatalf("pairing not claimed: %v", err)
				}
				d, err := app.FindRecordById("displays", p.GetString("display_id"))
				if err != nil || d.GetString("user_id") != carolID || d.GetString("token_hash") != display.Hash(p.GetString("token")) {
					t.Errorf("display not bound to carol with the token hash: %v", err)
				}
			},
		},
		{
			Name: "claiming needs a user session", Method: http.MethodPost, URL: "/api/displays/claim",
			Body: strings.NewReader(`{"code":"K7P4QX"}`), ExpectedStatus: 401, ExpectedContent: []string{`"data":{}`},
			TestAppFactory: withPairing(soon, false),
		},
		{
			Name: "an expired code is unknown", Method: http.MethodPost, URL: "/api/displays/claim",
			Headers: map[string]string{"Authorization": fx.carolToken}, Body: strings.NewReader(`{"code":"K7P4QX"}`),
			ExpectedStatus: 404, ExpectedContent: []string{"expiré"}, TestAppFactory: withPairing(past, false),
		},
		{
			Name: "a claimed code cannot be claimed again", Method: http.MethodPost, URL: "/api/displays/claim",
			Headers: map[string]string{"Authorization": fx.carolToken}, Body: strings.NewReader(`{"code":"K7P4QX"}`),
			ExpectedStatus: 404, ExpectedContent: []string{"expiré"}, TestAppFactory: withPairing(soon, true),
		},
		{
			Name: "the display list is private to its owner", Method: http.MethodGet,
			URL: "/api/collections/displays/records", Headers: map[string]string{"Authorization": fx.carolToken},
			ExpectedStatus: 200, ExpectedContent: []string{`"totalItems":0`}, TestAppFactory: newApp,
		},
		{
			Name: "the token hash is never exposed", Method: http.MethodGet,
			URL: "/api/collections/displays/records", Headers: map[string]string{"Authorization": fx.aliceToken},
			ExpectedStatus: 200, ExpectedContent: []string{`"name":"Bureau"`}, NotExpectedContent: []string{"token_hash"},
			TestAppFactory: newApp,
		},
	}
	for _, s := range scenarios {
		s.Test(t)
	}
}
