package main

import (
	"net/http"
	"os"
	"path/filepath"
	"testing"

	"github.com/pocketbase/pocketbase/core"
	"github.com/pocketbase/pocketbase/tests"

	"github.com/todo-kickoff/server/clock"
	"github.com/todo-kickoff/server/notify"
	"github.com/todo-kickoff/server/parse"
)

func newTestAppFactory(publicDir string) func(t testing.TB) *tests.TestApp {
	return func(t testing.TB) *tests.TestApp {
		app, err := tests.NewTestApp(t.TempDir())
		if err != nil {
			t.Fatal(err)
		}
		configure(app, &publicDir, clock.System, parse.Fake{}, &notify.Dispatcher{App: app})
		return app
	}
}

func TestRoutes(t *testing.T) {
	publicDir := t.TempDir()
	if err := os.WriteFile(filepath.Join(publicDir, "index.html"), []byte("<p>todo-index</p>"), 0o644); err != nil {
		t.Fatal(err)
	}
	factory := newTestAppFactory(publicDir)

	scenarios := []tests.ApiScenario{
		{
			Name:            "health endpoint responds",
			Method:          http.MethodGet,
			URL:             "/api/health",
			ExpectedStatus:  http.StatusOK,
			ExpectedContent: []string{`"code":200`},
			TestAppFactory:  factory,
		},
		{
			Name:            "public dir index is served",
			Method:          http.MethodGet,
			URL:             "/",
			ExpectedStatus:  http.StatusOK,
			ExpectedContent: []string{"todo-index"},
			TestAppFactory:  factory,
		},
		{
			Name:            "unknown path falls back to SPA index",
			Method:          http.MethodGet,
			URL:             "/today",
			ExpectedStatus:  http.StatusOK,
			ExpectedContent: []string{"todo-index"},
			TestAppFactory:  factory,
		},
	}

	for _, s := range scenarios {
		s.Test(t)
	}
}

func TestEnsureSuperuser(t *testing.T) {
	app, err := tests.NewTestApp(t.TempDir())
	if err != nil {
		t.Fatal(err)
	}
	defer app.Cleanup()

	const email = "bootstrap@example.com"

	if err := ensureSuperuser(app, "", ""); err != nil {
		t.Fatalf("empty credentials should be a no-op, got %v", err)
	}
	if err := ensureSuperuser(app, email, "secret-password-123"); err != nil {
		t.Fatal(err)
	}
	// Second call must be idempotent and must not reset the password.
	if err := ensureSuperuser(app, email, "another-password-456"); err != nil {
		t.Fatal(err)
	}
	record, err := app.FindAuthRecordByEmail(core.CollectionNameSuperusers, email)
	if err != nil {
		t.Fatalf("superuser not created: %v", err)
	}
	if !record.ValidatePassword("secret-password-123") {
		t.Fatal("existing superuser password must not be overwritten")
	}
}
