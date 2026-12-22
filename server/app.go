package main

import (
	"net/http"
	"os"

	"github.com/pocketbase/pocketbase/apis"
	"github.com/pocketbase/pocketbase/core"
	"github.com/pocketbase/pocketbase/tools/hook"

	"github.com/todo-kickoff/server/clock"
	"github.com/todo-kickoff/server/display"
	"github.com/todo-kickoff/server/domain"
	"github.com/todo-kickoff/server/notify"
	"github.com/todo-kickoff/server/parse"
	// Register the application migrations.
	_ "github.com/todo-kickoff/server/migrations"
)

// configure registers every hook and route of the application.
// publicDir is a pointer because flags are parsed after registration.
func configure(app core.App, publicDir *string, clk clock.Clock, llm parse.LlmProvider, dispatcher *notify.Dispatcher) {
	domain.Register(app, clk)
	parser := &parse.Service{Provider: llm, Clock: clk}
	parser.Register(app)
	(&display.Service{Clock: clk, Parse: parser}).Register(app)
	notify.Register(app, clk, dispatcher)

	app.OnServe().BindFunc(func(e *core.ServeEvent) error {
		if err := ensureSuperuser(e.App, os.Getenv("PB_SUPERUSER_EMAIL"), os.Getenv("PB_SUPERUSER_PASSWORD")); err != nil {
			return err
		}
		return e.Next()
	})

	// Serve the SPA build last, so that API routes take precedence.
	// indexFallback=true lets the client-side router handle unknown paths.
	app.OnServe().Bind(&hook.Handler[*core.ServeEvent]{
		Func: func(e *core.ServeEvent) error {
			if !e.Router.HasRoute(http.MethodGet, "/{path...}") {
				e.Router.GET("/{path...}", apis.Static(os.DirFS(*publicDir), true))
			}
			return e.Next()
		},
		Priority: 999,
	})
}

// ensureSuperuser creates the bootstrap superuser if credentials are provided
// and no superuser with that email exists yet. Existing accounts are never modified.
func ensureSuperuser(app core.App, email, password string) error {
	if email == "" || password == "" {
		return nil
	}
	if _, err := app.FindAuthRecordByEmail(core.CollectionNameSuperusers, email); err == nil {
		return nil
	}
	collection, err := app.FindCollectionByNameOrId(core.CollectionNameSuperusers)
	if err != nil {
		return err
	}
	record := core.NewRecord(collection)
	record.SetEmail(email)
	record.SetPassword(password)
	return app.Save(record)
}

// newDispatcher configures the notification channels from the environment:
// Web Push with VAPID keys (env or generated in the data dir), ntfy when
// NTFY_URL is set.
func newDispatcher(app core.App) *notify.Dispatcher {
	d := &notify.Dispatcher{App: app, Async: true}
	app.OnBootstrap().BindFunc(func(e *core.BootstrapEvent) error {
		if err := e.Next(); err != nil {
			return err
		}
		pub, priv, err := notify.VAPIDKeys(e.App.DataDir())
		if err != nil {
			e.App.Logger().Error("web push disabled: VAPID keys", "error", err)
		} else {
			subject := os.Getenv("VAPID_SUBJECT")
			if subject == "" {
				subject = "mailto:admin@example.com"
			}
			d.Push = notify.NewWebPusher(pub, priv, subject)
		}
		if url := os.Getenv("NTFY_URL"); url != "" {
			d.Ntfy = notify.NewNtfy(url, os.Getenv("NTFY_TOKEN"))
			d.NtfyPublicURL = os.Getenv("NTFY_BASE_URL")
		}
		return nil
	})
	return d
}
