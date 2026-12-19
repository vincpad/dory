package notify

import (
	"encoding/json"
	"fmt"
	"net/http"
	"os"

	"github.com/pocketbase/dbx"
	validation "github.com/pocketbase/ozzo-validation/v4"
	"github.com/pocketbase/pocketbase/apis"
	"github.com/pocketbase/pocketbase/core"

	"github.com/todo-kickoff/server/clock"
)

// Register wires the reminder scheduler (every minute), the sharing
// notification hooks and GET /api/push/config.
func Register(app core.App, clk clock.Clock, d *Dispatcher) {
	s := &Scheduler{App: app, Clock: clk, Dispatcher: d}
	app.Cron().MustAdd("reminders", "* * * * *", func() {
		if n, err := s.Run(); err != nil {
			app.Logger().Warn("reminders", "error", err)
		} else if n > 0 {
			app.Logger().Info("reminders sent", "count", n)
		}
	})

	app.OnServe().BindFunc(func(e *core.ServeEvent) error {
		e.Router.GET("/api/push/config", func(re *core.RequestEvent) error {
			key := ""
			if d.Push != nil {
				key = d.Push.PublicKey()
			}
			return re.JSON(http.StatusOK, map[string]any{"public_key": key, "enabled": key != ""})
		}).Bind(apis.RequireAuth("users"))
		return e.Next()
	})

	registerSharingHooks(app, d)

	// Every save of a device (API or sync replay) checks its push endpoint.
	app.OnRecordValidate("devices").BindFunc(func(e *core.RecordEvent) error {
		var sub Subscription
		raw := e.Record.GetString("web_push")
		if raw == "" || raw == "null" {
			return e.Next()
		}
		if err := json.Unmarshal([]byte(raw), &sub); err != nil {
			return validation.Errors{"web_push": validation.NewError("validation_invalid_push", "invalid push subscription")}
		}
		if err := ValidEndpoint(sub.Endpoint, os.Getenv("NTFY_BASE_URL")); err != nil {
			return validation.Errors{"web_push": validation.NewError("validation_invalid_push", err.Error())}
		}
		return e.Next()
	})
}

// registerSharingHooks notifies the other members of a shared project. The
// author of the change is never notified.
func registerSharingHooks(app core.App, d *Dispatcher) {
	// A project shared with someone (invitation): only the owner invites.
	app.OnRecordAfterCreateSuccess("project_members").BindFunc(func(e *core.RecordEvent) error {
		m := e.Record
		if m.GetString("role") != "member" {
			return e.Next()
		}
		project, err := e.App.FindRecordById("projects", m.GetString("project_id"))
		if err == nil {
			owner := project.GetString("owner_id")
			d.Send(Notification{
				UserID: m.GetString("user_id"), Kind: KindSharedAdded,
				Title: fmt.Sprintf("%s a partagé un projet avec vous", displayName(e.App, owner)),
				Body:  fmt.Sprintf("« %s »", project.GetString("name")),
				URL:   "/project/" + project.Id,
				Tag:   "project-" + project.Id,
			})
		}
		return e.Next()
	})

	// Task created through the API: assignment, or "added to a shared project".
	app.OnRecordCreateRequest("tasks").BindFunc(func(e *core.RecordRequestEvent) error {
		if err := e.Next(); err != nil {
			return err
		}
		task, actor := e.Record, authID(e.Auth)
		if task.GetString("parent_id") != "" || task.GetString("status") == "to_parse" {
			return nil // subtasks and unparsed text would be noise
		}
		assignee := task.GetString("assignee_id")
		if assignee != "" && assignee != actor {
			d.Send(assigned(e.App, task, actor, assignee))
		}
		for _, member := range otherMembers(e.App, task.GetString("project_id"), actor, assignee) {
			d.Send(Notification{
				UserID: member, Kind: KindSharedAdded,
				Title: fmt.Sprintf("%s a ajouté une tâche", displayName(e.App, actor)),
				Body:  fmt.Sprintf("« %s » dans %s", task.GetString("title"), projectName(e.App, task.GetString("project_id"))),
				URL:   "/project/" + task.GetString("project_id"), Tag: "task-" + task.Id,
			})
		}
		return nil
	})

	// Assignment changed through the API.
	app.OnRecordUpdateRequest("tasks").BindFunc(func(e *core.RecordRequestEvent) error {
		before := e.Record.Original().GetString("assignee_id")
		if err := e.Next(); err != nil {
			return err
		}
		after, actor := e.Record.GetString("assignee_id"), authID(e.Auth)
		if after != "" && after != before && after != actor {
			d.Send(assigned(e.App, e.Record, actor, after))
		}
		return nil
	})

	// Completion of a shared task: from the completion endpoint, the API or a
	// synced device, hence a model hook (fired after the transaction commits).
	app.OnRecordAfterCreateSuccess("completions").BindFunc(func(e *core.RecordEvent) error {
		completion := e.Record
		task, err := e.App.FindRecordById("tasks", completion.GetString("task_id"))
		if err != nil || task.GetString("parent_id") != "" {
			return e.Next()
		}
		actor := completion.GetString("completed_by")
		for _, member := range otherMembers(e.App, task.GetString("project_id"), actor, "") {
			d.Send(Notification{
				UserID: member, Kind: KindSharedCompleted,
				Title: fmt.Sprintf("%s a terminé une tâche", displayName(e.App, actor)),
				Body:  fmt.Sprintf("« %s » dans %s", task.GetString("title"), projectName(e.App, task.GetString("project_id"))),
				URL:   "/project/" + task.GetString("project_id"), Tag: "task-" + task.Id,
			})
		}
		return e.Next()
	})
}

func assigned(app core.App, task *core.Record, actor, assignee string) Notification {
	return Notification{
		UserID: assignee, Kind: KindAssigned,
		Title: fmt.Sprintf("%s vous a assigné une tâche", displayName(app, actor)),
		Body:  fmt.Sprintf("« %s » dans %s", task.GetString("title"), projectName(app, task.GetString("project_id"))),
		URL:   "/project/" + task.GetString("project_id"), Tag: "task-" + task.Id,
	}
}

// otherMembers of a project, except the given users.
func otherMembers(app core.App, projectID string, except ...string) []string {
	members, err := app.FindRecordsByFilter("project_members", "project_id = {:p} && deleted_at = ''",
		"", 0, 0, dbx.Params{"p": projectID})
	if err != nil {
		return nil
	}
	var out []string
	for _, m := range members {
		id := m.GetString("user_id")
		skip := false
		for _, e := range except {
			if id == e {
				skip = true
			}
		}
		if !skip {
			out = append(out, id)
		}
	}
	return out
}

func authID(auth *core.Record) string {
	if auth == nil {
		return ""
	}
	return auth.Id
}

func displayName(app core.App, userID string) string {
	u, err := app.FindRecordById("users", userID)
	if err != nil {
		return "Quelqu'un"
	}
	if name := u.GetString("name"); name != "" {
		return name
	}
	return "Quelqu'un"
}

func projectName(app core.App, projectID string) string {
	p, err := app.FindRecordById("projects", projectID)
	if err != nil {
		return "un projet"
	}
	return p.GetString("name")
}
