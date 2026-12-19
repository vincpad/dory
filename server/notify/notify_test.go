package notify_test

import (
	"context"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"net/http/httptest"
	"os"
	"sort"
	"strings"
	"sync"
	"testing"
	"time"

	"github.com/pocketbase/dbx"
	"github.com/pocketbase/pocketbase/core"
	"github.com/pocketbase/pocketbase/tests"
	"github.com/pocketbase/pocketbase/tools/types"

	"github.com/todo-kickoff/server/clock"
	"github.com/todo-kickoff/server/domain"
	_ "github.com/todo-kickoff/server/migrations"
	"github.com/todo-kickoff/server/notify"
)

var paris, _ = time.LoadLocation("Europe/Paris")

const (
	aliceID    = "aliceuser000001"
	bobID      = "bobuser00000001"
	sharedID   = "00000000-0000-4000-8000-0000000000b1"
	webDevice  = "00000000-0000-4000-8000-0000000000b2"
	sharedTask = "00000000-0000-4000-8000-0000000000b3"
)

var fx struct {
	dataDir, aliceToken, bobToken, aliceInbox string
}

// ---------------------------------------------------------------------------
// Fakes

type sent struct {
	user, kind, title, body, channel, endpoint string
}

type recorder struct {
	mu    sync.Mutex
	items []sent
	gone  map[string]bool
}

func (r *recorder) add(s sent) {
	r.mu.Lock()
	defer r.mu.Unlock()
	r.items = append(r.items, s)
}

func (r *recorder) all() []sent {
	r.mu.Lock()
	defer r.mu.Unlock()
	return append([]sent(nil), r.items...)
}

func (r *recorder) PublicKey() string { return "test-public-key" }

func (r *recorder) Push(_ context.Context, sub notify.Subscription, payload []byte) (bool, error) {
	var p map[string]string
	_ = json.Unmarshal(payload, &p)
	r.add(sent{kind: p["kind"], title: p["title"], body: p["body"], channel: "webpush", endpoint: sub.Endpoint})
	return r.gone[sub.Endpoint], nil
}

// ntfyServer records publications (topic, auth) like the real ntfy JSON API.
func ntfyServer(t testing.TB, rec *recorder) *httptest.Server {
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.Header.Get("Authorization") != "Bearer tk_test" {
			w.WriteHeader(http.StatusForbidden)
			return
		}
		body, _ := io.ReadAll(r.Body)
		var msg map[string]any
		_ = json.Unmarshal(body, &msg)
		tags, _ := msg["tags"].([]any)
		kind := ""
		if len(tags) > 0 {
			kind, _ = tags[0].(string)
		}
		rec.add(sent{user: strings.TrimPrefix(msg["topic"].(string), "todo-"), kind: kind,
			title: fmt.Sprint(msg["title"]), body: fmt.Sprint(msg["message"]), channel: "ntfy"})
	}))
	t.Cleanup(srv.Close)
	return srv
}

// ---------------------------------------------------------------------------
// Fixture: alice and bob share a project; alice has a web device.

func TestMain(m *testing.M) {
	code, err := run(m)
	if err != nil {
		fmt.Fprintln(os.Stderr, "fixture:", err)
		os.Exit(1)
	}
	os.Exit(code)
}

func run(m *testing.M) (int, error) {
	empty, _ := os.MkdirTemp("", "todo_notify_")
	defer os.RemoveAll(empty)
	app, err := tests.NewTestApp(empty)
	if err != nil {
		return 0, err
	}
	fx.dataDir = app.DataDir()
	defer os.RemoveAll(fx.dataDir)
	domain.Register(app, clock.System)

	users, _ := app.FindCollectionByNameOrId("users")
	for id, name := range map[string]string{aliceID: "Alice", bobID: "Bob"} {
		u := core.NewRecord(users)
		u.Id = id
		u.SetEmail(strings.ToLower(name) + "@example.com")
		u.SetPassword("password123")
		u.Set("name", name)
		if err := app.Save(u); err != nil {
			return 0, err
		}
		token, _ := u.NewAuthToken()
		if id == aliceID {
			fx.aliceToken = token
		} else {
			fx.bobToken = token
		}
	}
	m0, err := app.FindFirstRecordByFilter("project_members",
		"user_id = {:u} && project_id.is_inbox = true && space_id.name = 'Perso'", dbx.Params{"u": aliceID})
	if err != nil {
		return 0, err
	}
	fx.aliceInbox = m0.GetString("project_id")

	for _, step := range []struct {
		c    string
		data map[string]any
	}{
		{"projects", map[string]any{"id": sharedID, "owner_id": aliceID, "name": "Maison"}},
		{"project_members", map[string]any{"project_id": sharedID, "user_id": bobID, "role": "member"}},
		{"tasks", map[string]any{"id": sharedTask, "project_id": sharedID, "title": "Courses"}},
		{"devices", map[string]any{"id": webDevice, "user_id": aliceID, "platform": "web",
			"web_push": map[string]any{"endpoint": "https://push.example/alice", "keys": map[string]string{"auth": "a", "p256dh": "b"}}}},
		{"devices", map[string]any{"user_id": bobID, "platform": "web",
			"web_push": map[string]any{"endpoint": "https://push.example/bob", "keys": map[string]string{"auth": "a", "p256dh": "b"}}}},
	} {
		c, _ := app.FindCollectionByNameOrId(step.c)
		r := core.NewRecord(c)
		r.Load(step.data)
		if err := app.Save(r); err != nil {
			return 0, fmt.Errorf("%s: %w", step.c, err)
		}
	}
	if err := app.ClearBootstrap(); err != nil {
		return 0, err
	}
	return m.Run(), nil
}

type env struct {
	app        *tests.TestApp
	rec        *recorder
	dispatcher *notify.Dispatcher
}

func newEnv(t testing.TB, now time.Time) *env {
	app, err := tests.NewTestApp(fx.dataDir)
	if err != nil {
		t.Fatal(err)
	}
	rec := &recorder{gone: map[string]bool{}}
	d := &notify.Dispatcher{App: app, Push: rec, Ntfy: notify.NewNtfy(ntfyServer(t, rec).URL, "tk_test")}
	clk := clock.Fixed(now)
	domain.Register(app, clk)
	notify.Register(app, clk, d)
	return &env{app: app, rec: rec, dispatcher: d}
}

func save(t testing.TB, app core.App, collection string, data map[string]any) *core.Record {
	t.Helper()
	c, _ := app.FindCachedCollectionByNameOrId(collection)
	r := core.NewRecord(c)
	r.Load(data)
	if err := app.Save(r); err != nil {
		t.Fatalf("%s: %v", collection, err)
	}
	return r
}

// ---------------------------------------------------------------------------
// Reminders

func TestFireTime(t *testing.T) {
	e := newEnv(t, time.Now())
	defer e.app.Cleanup()
	task := save(t, e.app, "tasks", map[string]any{"project_id": fx.aliceInbox, "title": "x", "due_date": "2026-03-29", "due_time": "09:00"})
	r := save(t, e.app, "reminders", map[string]any{"task_id": task.Id, "user_id": aliceID, "type": "offset", "offset_minutes": -15})
	// 29 March 2026 is the spring DST change: 08:45 Paris is already UTC+2.
	at, ok := notify.FireTime(r, task)
	if !ok || !at.Equal(time.Date(2026, 3, 29, 6, 45, 0, 0, time.UTC)) {
		t.Fatalf("fire time %v", at.UTC())
	}
	dateOnly := save(t, e.app, "tasks", map[string]any{"project_id": fx.aliceInbox, "title": "y", "due_date": "2026-12-20"})
	r2 := save(t, e.app, "reminders", map[string]any{"task_id": dateOnly.Id, "user_id": aliceID, "type": "offset", "offset_minutes": 0})
	if at, _ := notify.FireTime(r2, dateOnly); !at.Equal(time.Date(2026, 12, 20, 9, 0, 0, 0, paris)) {
		t.Fatalf("date-only task rings at 09:00 local: %v", at.In(paris))
	}
}

func reminderSetup(t testing.TB, e *env, extra map[string]any) (*core.Record, *core.Record) {
	data := map[string]any{"project_id": fx.aliceInbox, "title": "Appeler le plombier", "due_date": "2026-12-19", "due_time": "14:00"}
	for k, v := range extra {
		data[k] = v
	}
	task := save(t, e.app, "tasks", data)
	r := save(t, e.app, "reminders", map[string]any{"task_id": task.Id, "user_id": aliceID, "type": "offset", "offset_minutes": -15})
	return task, r
}

func runAt(t testing.TB, e *env, at time.Time) int {
	t.Helper()
	s := &notify.Scheduler{App: e.app, Clock: clock.Fixed(at), Dispatcher: e.dispatcher}
	n, err := s.Run()
	if err != nil {
		t.Fatal(err)
	}
	return n
}

func TestSchedulerSendsOnceWithinTheWindow(t *testing.T) {
	e := newEnv(t, time.Now())
	defer e.app.Cleanup()
	task, _ := reminderSetup(t, e, nil)
	fire := time.Date(2026, 12, 19, 13, 45, 0, 0, paris)

	if n := runAt(t, e, fire.Add(-time.Minute)); n != 0 {
		t.Fatalf("sent %d before time", n)
	}
	if n := runAt(t, e, fire); n != 1 {
		t.Fatalf("sent %d at fire time", n)
	}
	if n := runAt(t, e, fire.Add(time.Minute)); n != 0 {
		t.Fatalf("sent again: %d", n)
	}
	got := e.rec.all()
	if len(got) != 1 || got[0].channel != "webpush" || got[0].endpoint != "https://push.example/alice" ||
		got[0].title != "Appeler le plombier" || got[0].body != "Aujourd'hui à 14:00" {
		t.Fatalf("reminders go by Web Push only (not ntfy): %+v", got)
	}

	// The next occurrence of a recurring task rings again.
	task.Set("due_date", "2026-12-20")
	if err := e.app.Save(task); err != nil {
		t.Fatal(err)
	}
	if n := runAt(t, e, fire.AddDate(0, 0, 1)); n != 1 {
		t.Fatalf("next occurrence: sent %d", n)
	}
}

func TestSchedulerSkipsOldDoneAndDeleted(t *testing.T) {
	e := newEnv(t, time.Now())
	defer e.app.Cleanup()
	fire := time.Date(2026, 12, 19, 13, 45, 0, 0, paris)
	reminderSetup(t, e, nil)
	if n := runAt(t, e, fire.Add(20*time.Minute)); n != 0 {
		t.Fatalf("a reminder older than the catch-up window must be skipped, sent %d", n)
	}
	reminderSetup(t, e, map[string]any{"status": "done"})
	reminderSetup(t, e, map[string]any{"deleted_at": time.Now()})
	if n := runAt(t, e, fire.Add(5*time.Minute)); n != 1 {
		t.Fatalf("only the open task within the window: sent %d", n)
	}
}

func TestReminderPreferencesAndAndroid(t *testing.T) {
	e := newEnv(t, time.Now())
	defer e.app.Cleanup()
	fire := time.Date(2026, 12, 19, 13, 45, 0, 0, paris)

	settings, _ := e.app.FindFirstRecordByData("settings", "user_id", aliceID)
	settings.Set("notification_prefs", map[string]bool{"reminders": false})
	if err := e.app.Save(settings); err != nil {
		t.Fatal(err)
	}
	reminderSetup(t, e, nil)
	runAt(t, e, fire)
	if got := e.rec.all(); len(got) != 0 {
		t.Fatalf("reminders turned off: %+v", got)
	}

	settings.Set("notification_prefs", map[string]bool{"reminders": true})
	_ = e.app.Save(settings)
	// A phone not seen for more than a week no longer takes the reminders.
	phone := save(t, e.app, "devices", map[string]any{"user_id": aliceID, "platform": "android", "handles_reminders": true,
		"last_seen_at": types.NowDateTime().Add(-notify.AndroidSeenWithin - time.Hour)})
	reminderSetup(t, e, map[string]any{"title": "téléphone perdu"})
	runAt(t, e, fire.Add(time.Minute))
	if got := e.rec.all(); len(got) != 1 || got[0].endpoint != "https://push.example/alice" {
		t.Fatalf("stale Android device: the browser must ring, got %+v", got)
	}

	phone.Set("last_seen_at", types.NowDateTime())
	phone.Set("web_push", map[string]any{"endpoint": "https://ntfy.example/upAlicePhone01", "keys": map[string]string{"auth": "a", "p256dh": "b"}})
	if err := e.app.Save(phone); err != nil {
		t.Fatal(err)
	}
	reminderSetup(t, e, map[string]any{"title": "autre"})
	runAt(t, e, fire.Add(2*time.Minute))
	if got := e.rec.all(); len(got) != 1 {
		t.Fatalf("an Android device rings reminders locally: no Web Push, not even to the phone, got %+v", got)
	}
}

func TestSharingReachesAndroidThroughUnifiedPush(t *testing.T) {
	e := newEnv(t, time.Date(2026, 12, 19, 10, 0, 0, 0, paris))
	defer e.app.Cleanup()
	save(t, e.app, "devices", map[string]any{"user_id": bobID, "platform": "android", "handles_reminders": true,
		"last_seen_at": types.NowDateTime(),
		"web_push":     map[string]any{"endpoint": "https://ntfy.example/upBobPhone0001", "keys": map[string]string{"auth": "a", "p256dh": "b"}}})
	e.dispatcher.Send(notify.Notification{UserID: bobID, Kind: notify.KindAssigned, Title: "t", Body: "b"})
	var endpoints []string
	for _, s := range e.rec.all() {
		if s.channel == "webpush" {
			endpoints = append(endpoints, s.endpoint)
		}
	}
	sort.Strings(endpoints)
	if strings.Join(endpoints, ",") != "https://ntfy.example/upBobPhone0001,https://push.example/bob" {
		t.Fatalf("sharing notification must reach the browser and the phone, got %v", endpoints)
	}
}

func TestOwnNtfyEndpointIsReachedInternally(t *testing.T) {
	e := newEnv(t, time.Date(2026, 12, 19, 10, 0, 0, 0, paris))
	defer e.app.Cleanup()
	e.dispatcher.NtfyPublicURL = "https://ntfy.example"
	save(t, e.app, "devices", map[string]any{"user_id": bobID, "platform": "android",
		"web_push": map[string]any{"endpoint": "https://ntfy.example/upBobPhone0002", "keys": map[string]string{"auth": "a", "p256dh": "b"}}})
	e.dispatcher.Send(notify.Notification{UserID: bobID, Kind: notify.KindAssigned, Title: "t", Body: "b"})
	want := e.dispatcher.Ntfy.URL + "/upBobPhone0002"
	for _, s := range e.rec.all() {
		if s.channel == "webpush" && strings.Contains(s.endpoint, "upBobPhone0002") {
			if s.endpoint != want {
				t.Fatalf("got %s, want %s", s.endpoint, want)
			}
			return
		}
	}
	t.Fatalf("phone not notified: %+v", e.rec.all())
}

func TestPushEndpointIsValidated(t *testing.T) {
	t.Setenv("NTFY_BASE_URL", "http://192.168.1.20:8091")
	e := newEnv(t, time.Now())
	defer e.app.Cleanup()
	c, _ := e.app.FindCachedCollectionByNameOrId("devices")
	for endpoint, ok := range map[string]bool{
		"https://fcm.googleapis.com/fcm/send/abc":    true,
		"http://192.168.1.20:8091/upPhone123456":     true,  // self-hosted ntfy over the LAN
		"http://192.168.1.20:8091.evil.example/up12": false, // prefix trick
		"http://pocketbase:8090/api/admins":          false,
		"http://127.0.0.1:8090/x":                    false,
		"https://user:pw@push.example/x":             false,
		"not a url":                                  false,
	} {
		r := core.NewRecord(c)
		r.Load(map[string]any{"user_id": aliceID, "platform": "android",
			"web_push": map[string]any{"endpoint": endpoint, "keys": map[string]string{"auth": "a", "p256dh": "b"}}})
		err := e.app.Save(r)
		if ok != (err == nil) {
			t.Errorf("%s: accepted=%v, err=%v", endpoint, err == nil, err)
		}
	}
}

func TestExpiredSubscriptionIsForgotten(t *testing.T) {
	e := newEnv(t, time.Now())
	defer e.app.Cleanup()
	e.rec.gone["https://push.example/alice"] = true
	reminderSetup(t, e, nil)
	runAt(t, e, time.Date(2026, 12, 19, 13, 45, 0, 0, paris))
	device, _ := e.app.FindRecordById("devices", webDevice)
	if raw := device.GetString("web_push"); raw != "" && raw != "null" {
		t.Fatalf("subscription kept: %s", raw)
	}
}

// ---------------------------------------------------------------------------
// Sharing notifications (through the API, as the clients do)

type check func(t testing.TB, got []sent)

func sharing(name, method, url, token, body string, status int, want check, setup func(testing.TB, *env)) tests.ApiScenario {
	var e *env
	return tests.ApiScenario{
		Name: name, Method: method, URL: url, Body: strings.NewReader(body),
		Headers:         map[string]string{"Authorization": token, "Content-Type": "application/json"},
		ExpectedStatus:  status,
		ExpectedContent: []string{"{"},
		TestAppFactory: func(t testing.TB) *tests.TestApp {
			e = newEnv(t, time.Date(2026, 12, 19, 10, 0, 0, 0, paris))
			if setup != nil {
				setup(t, e)
			}
			return e.app
		},
		AfterTestFunc: func(t testing.TB, _ *tests.TestApp, _ *http.Response) { want(t, e.rec.all()) },
	}
}

func only(user string, kinds ...string) check {
	return func(t testing.TB, got []sent) {
		t.Helper()
		var gotKinds []string
		for _, s := range got {
			if s.user != "" && s.user != user || s.endpoint != "" && s.endpoint != "https://push.example/"+strings.ToLower(map[string]string{aliceID: "alice", bobID: "bob"}[user]) {
				t.Fatalf("notification for the wrong user: %+v", s)
			}
			gotKinds = append(gotKinds, s.channel+":"+s.kind)
		}
		var want []string
		for _, k := range kinds {
			want = append(want, "webpush:"+k, "ntfy:"+k)
		}
		if strings.Join(gotKinds, ",") != strings.Join(want, ",") {
			t.Fatalf("got %v, want %v", gotKinds, want)
		}
	}
}

func none(t testing.TB, got []sent) {
	t.Helper()
	if len(got) != 0 {
		t.Fatalf("unexpected notifications: %+v", got)
	}
}

func TestSharingNotifications(t *testing.T) {
	tasks := "/api/collections/tasks/records"
	scenarios := []tests.ApiScenario{
		sharing("task added to a shared project notifies the other member", http.MethodPost, tasks, fx.aliceToken,
			`{"project_id":"`+sharedID+`","title":"Vaisselle"}`, http.StatusOK, only(bobID, notify.KindSharedAdded), nil),
		sharing("assignment on creation: only the assignment notification", http.MethodPost, tasks, fx.aliceToken,
			`{"project_id":"`+sharedID+`","title":"Vaisselle","assignee_id":"`+bobID+`"}`, http.StatusOK,
			only(bobID, notify.KindAssigned), nil),
		sharing("assignment change notifies the assignee", http.MethodPatch, tasks+"/"+sharedTask, fx.aliceToken,
			`{"assignee_id":"`+bobID+`"}`, http.StatusOK, only(bobID, notify.KindAssigned), nil),
		sharing("self-assignment is silent", http.MethodPatch, tasks+"/"+sharedTask, fx.bobToken,
			`{"assignee_id":"`+bobID+`"}`, http.StatusOK, none, nil),
		sharing("private task: nobody to notify", http.MethodPost, tasks, fx.aliceToken,
			`{"project_id":"`+fx.aliceInbox+`","title":"Privé"}`, http.StatusOK, none, nil),
		sharing("subtasks are not announced", http.MethodPost, tasks, fx.aliceToken,
			`{"project_id":"`+sharedID+`","parent_id":"`+sharedTask+`","title":"Pain"}`, http.StatusOK, none, nil),
		sharing("completion notifies the other member", http.MethodPost, "/api/tasks/"+sharedTask+"/complete", fx.bobToken,
			`{}`, http.StatusOK, only(aliceID, notify.KindSharedCompleted), nil),
		sharing("a disabled kind is not sent", http.MethodPost, tasks, fx.aliceToken,
			`{"project_id":"`+sharedID+`","title":"Vaisselle"}`, http.StatusOK, none,
			func(t testing.TB, e *env) {
				s, _ := e.app.FindFirstRecordByData("settings", "user_id", bobID)
				s.Set("notification_prefs", map[string]bool{notify.KindSharedAdded: false})
				if err := e.app.Save(s); err != nil {
					t.Fatal(err)
				}
			}),
	}
	for _, s := range scenarios {
		s.Test(t)
	}
}

func TestSharingNotificationContent(t *testing.T) {
	e := newEnv(t, time.Now())
	defer e.app.Cleanup()
	task, _ := e.app.FindRecordById("tasks", sharedTask)
	if _, err := domain.CompleteTask(e.app, clock.Fixed(time.Now()), task, bobID, "", ""); err != nil {
		t.Fatal(err)
	}
	got := e.rec.all()
	if len(got) != 2 || got[0].title != "Bob a terminé une tâche" || got[0].body != "« Courses » dans Maison" {
		t.Fatalf("content: %+v", got)
	}
}

func TestPushConfig(t *testing.T) {
	s := tests.ApiScenario{
		Name: "public VAPID key for subscribed clients", Method: http.MethodGet, URL: "/api/push/config",
		Headers:         map[string]string{"Authorization": fx.aliceToken},
		ExpectedStatus:  http.StatusOK,
		ExpectedContent: []string{`"public_key":"test-public-key"`, `"enabled":true`},
		TestAppFactory:  func(t testing.TB) *tests.TestApp { return newEnv(t, time.Now()).app },
	}
	s.Test(t)
	anon := s
	anon.Name, anon.Headers, anon.ExpectedStatus, anon.ExpectedContent = "requires auth", nil, http.StatusUnauthorized, []string{`"status":401`}
	anon.Test(t)
}

func TestVAPIDKeysArePersisted(t *testing.T) {
	t.Setenv("VAPID_PUBLIC_KEY", "")
	t.Setenv("VAPID_PRIVATE_KEY", "")
	dir := t.TempDir()
	pub1, priv1, err := notify.VAPIDKeys(dir)
	if err != nil || pub1 == "" || priv1 == "" {
		t.Fatalf("generate: %v", err)
	}
	pub2, priv2, _ := notify.VAPIDKeys(dir)
	if pub1 != pub2 || priv1 != priv2 {
		t.Fatal("keys must be stable across restarts")
	}
	// Valid environment keys take precedence.
	other := t.TempDir()
	envPub, envPriv, _ := notify.VAPIDKeys(other)
	t.Setenv("VAPID_PUBLIC_KEY", envPub)
	t.Setenv("VAPID_PRIVATE_KEY", envPriv)
	if pub, priv, _ := notify.VAPIDKeys(dir); pub != envPub || priv != envPriv {
		t.Fatal("environment keys take precedence")
	}
	// Placeholders (copied from .env.example) are ignored.
	t.Setenv("VAPID_PUBLIC_KEY", "your-vapid-public-key")
	t.Setenv("VAPID_PRIVATE_KEY", "your-vapid-private-key")
	if pub, _, _ := notify.VAPIDKeys(dir); pub != pub1 {
		t.Fatalf("invalid environment keys must fall back to the stored pair, got %q", pub)
	}
	if err := notify.ValidVAPIDKeys(pub1, priv1); err != nil {
		t.Fatalf("generated keys must be valid: %v", err)
	}
}

// The real Web Push sender reaches the endpoint with VAPID authentication and
// reports 410 as a gone subscription.
func TestWebPusherAgainstAFakePushService(t *testing.T) {
	var auth string
	status := http.StatusCreated
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		auth = r.Header.Get("Authorization")
		w.WriteHeader(status)
	}))
	defer srv.Close()
	pub, priv, err := notify.VAPIDKeys(t.TempDir())
	if err != nil {
		t.Fatal(err)
	}
	// A real browser key pair is needed to encrypt: use a fixed test key.
	sub := notify.Subscription{Endpoint: srv.URL + "/push/abc"}
	sub.Keys.P256dh = "BNNL5ZaTfK81qhXOx23-wewhigUeFb632jN6LvRWCFH1ubQr77FE_9qV1FuojuRmHP42zmf34rXgW80OvUVDgTk"
	sub.Keys.Auth = "zqbxT6JKstKSY9JKibZLSQ"
	p := notify.NewWebPusher(pub, priv, "mailto:test@example.com")
	gone, err := p.Push(context.Background(), sub, []byte(`{"title":"x"}`))
	if err != nil || gone || !strings.HasPrefix(auth, "vapid t=") {
		t.Fatalf("push: gone=%v err=%v auth=%q", gone, err, auth)
	}
	status = http.StatusGone
	if gone, err := p.Push(context.Background(), sub, []byte(`{}`)); err != nil || !gone {
		t.Fatalf("410 must report a gone subscription: %v %v", gone, err)
	}
}
