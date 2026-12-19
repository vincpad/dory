package main

import (
	"net/http"
	"os"

	"github.com/pocketbase/pocketbase/apis"
	"github.com/pocketbase/pocketbase/core"
	"github.com/pocketbase/pocketbase/tools/hook"

	"github.com/todo-kickoff/server/clock"
	"github.com/todo-kickoff/server/domain"
	"github.com/todo-kickoff/server/parse"
	// Register the application migrations.
	_ "github.com/todo-kickoff/server/migrations"
)

// configure registers every hook and route of the application.
// publicDir is a pointer because flags are parsed after registration.
func configure(app core.App, publicDir *string, clk clock.Clock, llm parse.LlmProvider) {
	domain.Register(app, clk)
	(&parse.Service{Provider: llm, Clock: clk}).Register(app)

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
