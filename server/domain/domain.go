// Package domain registers the business hooks of the application:
// default data at signup, ownership bootstrapping and record validation.
// Access control itself lives in the collection API rules (see migrations).
package domain

import (
	"errors"
	"strings"
	"time"
	// Embed the IANA database so timezone validation works on any image.
	_ "time/tzdata"

	"github.com/pocketbase/dbx"
	validation "github.com/pocketbase/ozzo-validation/v4"
	"github.com/pocketbase/pocketbase/core"

	"github.com/todo-kickoff/server/clock"
	"github.com/todo-kickoff/server/recurrence"
)

// Default data created for every new user.
const (
	SpaceProName   = "Pro"
	SpacePersoName = "Perso"
	InboxName      = "Boîte de réception"
)

// Register binds every domain hook to app.
func Register(app core.App, clk clock.Clock) {
	h := &hooks{clock: clk}

	app.OnRecordCreate("users").BindFunc(h.inTransaction(createUserDefaults))
	app.OnRecordCreate("projects").BindFunc(h.inTransaction(createOwnerMembership))
	app.OnRecordUpdate("tasks").BindFunc(h.inTransaction(propagateProjectToSubtasks))

	registerCompletionRoute(app, clk)
	registerProjects(app)
	registerTrash(app)

	app.OnRecordValidate("project_members").BindFunc(h.validateProjectMember)
	app.OnRecordValidate("tasks").BindFunc(h.validateTask)
	app.OnRecordValidate("reminders").BindFunc(h.validateReminder)
	app.OnRecordValidate("completions").BindFunc(h.validateCompletion)
	app.OnRecordValidate("settings").BindFunc(h.validateSettings)
}

type hooks struct {
	clock clock.Clock
}

// inTransaction runs the model write and the follow-up writes atomically.
func (h *hooks) inTransaction(after func(app core.App, record *core.Record, old *core.Record) error) func(e *core.RecordEvent) error {
	return func(e *core.RecordEvent) error {
		var old *core.Record
		if !e.Record.IsNew() {
			old = e.Record.Original()
		}
		original := e.App
		defer func() { e.App = original }()
		return original.RunInTransaction(func(txApp core.App) error {
			e.App = txApp
			if err := e.Next(); err != nil {
				return err
			}
			return after(txApp, e.Record, old)
		})
	}
}

// createUserDefaults creates the Pro and Perso spaces, an inbox in each and
// the user's settings.
func createUserDefaults(app core.App, user *core.Record, _ *core.Record) error {
	spaces := []struct{ name, color, position string }{
		{SpaceProName, "#2563eb", "a0"},
		{SpacePersoName, "#16a34a", "a1"},
	}
	spaceIDs := make([]string, len(spaces))
	for i, s := range spaces {
		rec, err := newRecord(app, "spaces")
		if err != nil {
			return err
		}
		rec.Set("user_id", user.Id)
		rec.Set("name", s.name)
		rec.Set("color", s.color)
		rec.Set("position", s.position)
		if err := app.Save(rec); err != nil {
			return err
		}
		spaceIDs[i] = rec.Id
	}

	settings, err := newRecord(app, "settings")
	if err != nil {
		return err
	}
	settings.Set("user_id", user.Id)
	settings.Set("default_space_id", spaceIDs[1]) // Perso
	settings.Set("default_reminder_enabled", true)
	settings.Set("default_reminder_minutes", 15)
	if err := app.Save(settings); err != nil {
		return err
	}

	for _, spaceID := range spaceIDs {
		inbox, err := newRecord(app, "projects")
		if err != nil {
			return err
		}
		inbox.Set("owner_id", user.Id)
		inbox.Set("name", InboxName)
		inbox.Set("is_inbox", true)
		inbox.Set("position", "a0")
		if err := app.Save(inbox); err != nil {
			return err
		}
		if err := saveMember(app, inbox.Id, user.Id, spaceID, "owner"); err != nil {
			return err
		}
	}
	return nil
}

// createOwnerMembership files a new project in the owner's default space.
// Inboxes are handled by createUserDefaults.
func createOwnerMembership(app core.App, project *core.Record, _ *core.Record) error {
	if project.GetBool("is_inbox") {
		return nil
	}
	owner := project.GetString("owner_id")
	if _, err := findMember(app, project.Id, owner); err == nil {
		return nil
	}
	return saveMember(app, project.Id, owner, "", "owner")
}

// propagateProjectToSubtasks keeps subtasks in their parent's project.
func propagateProjectToSubtasks(app core.App, task *core.Record, old *core.Record) error {
	if old == nil || old.GetString("project_id") == task.GetString("project_id") {
		return nil
	}
	children, err := app.FindRecordsByFilter("tasks", "parent_id = {:id}", "", 0, 0, dbx.Params{"id": task.Id})
	if err != nil {
		return err
	}
	for _, child := range children {
		child.Set("project_id", task.GetString("project_id"))
		if err := app.Save(child); err != nil {
			return err
		}
	}
	return nil
}

// ---------------------------------------------------------------------------
// Validation

func (h *hooks) validateProjectMember(e *core.RecordEvent) error {
	r := e.Record
	userID := r.GetString("user_id")
	if r.GetString("space_id") == "" && userID != "" {
		spaceID, err := DefaultSpaceID(e.App, userID)
		if err != nil {
			return validation.Errors{"space_id": validation.NewError("no_space", "Le membre n'a aucun espace.")}
		}
		r.Set("space_id", spaceID)
	}
	if spaceID := r.GetString("space_id"); spaceID != "" {
		space, err := e.App.FindRecordById("spaces", spaceID)
		if err != nil || space.GetString("user_id") != userID {
			return validation.Errors{"space_id": validation.NewError("foreign_space", "L'espace doit appartenir au membre.")}
		}
	}
	return e.Next()
}

func (h *hooks) validateTask(e *core.RecordEvent) error {
	r := e.Record
	if r.GetInt("priority") == 0 {
		r.Set("priority", 4)
	}
	if r.GetString("status") == "" {
		r.Set("status", "open")
	}
	if r.GetString("timezone") == "" {
		r.Set("timezone", clock.DefaultTimezone)
	}
	if r.GetString("recurrence_mode") == "" {
		r.Set("recurrence_mode", "fixed")
	}

	errs := validation.Errors{}
	if _, err := time.LoadLocation(r.GetString("timezone")); err != nil {
		errs["timezone"] = validation.NewError("invalid_timezone", "Fuseau horaire IANA inconnu.")
	}
	dueDate, dueTime := r.GetString("due_date"), r.GetString("due_time")
	if dueDate != "" {
		if _, err := time.Parse(time.DateOnly, dueDate); err != nil {
			errs["due_date"] = validation.NewError("invalid_date", "Date invalide.")
		}
	}
	if dueTime != "" {
		if _, err := time.Parse("15:04", dueTime); err != nil {
			errs["due_time"] = validation.NewError("invalid_time", "Heure invalide.")
		} else if dueDate == "" {
			errs["due_time"] = validation.NewError("time_without_date", "Une heure demande une date.")
		}
	}
	if rule := strings.ToUpper(strings.TrimSpace(r.GetString("rrule"))); rule != "" {
		r.Set("rrule", rule)
		if err := recurrence.CheckSyntax(rule); err != nil {
			errs["rrule"] = validation.NewError("invalid_rrule", "Règle de récurrence invalide.")
		} else if r.GetString("due_date") == "" {
			// A series needs an anchor: its first occurrence from today.
			if loc, err := time.LoadLocation(r.GetString("timezone")); err == nil {
				first, _ := recurrence.FirstOccurrence(rule, h.clock.Now().In(loc).Format(time.DateOnly))
				r.Set("due_date", first)
			}
		}
	}
	if err := validateParent(e.App, r); err != nil {
		errs["parent_id"] = err
	}
	if assignee := r.GetString("assignee_id"); assignee != "" {
		if _, err := findMember(e.App, r.GetString("project_id"), assignee); err != nil {
			errs["assignee_id"] = validation.NewError("not_member", "L'assigné doit être membre du projet.")
		}
	}
	if len(errs) > 0 {
		return errs
	}
	return e.Next()
}

// validateParent enforces two levels (task → subtask) within one project.
func validateParent(app core.App, r *core.Record) error {
	parentID := r.GetString("parent_id")
	if parentID == "" {
		return nil
	}
	if parentID == r.Id {
		return validation.NewError("self_parent", "Une tâche ne peut pas être sa propre parente.")
	}
	parent, err := app.FindRecordById("tasks", parentID)
	if err != nil {
		return validation.NewError("missing_parent", "Tâche parente introuvable.")
	}
	if parent.GetString("parent_id") != "" {
		return validation.NewError("too_deep", "Les sous-tâches sont limitées à 2 niveaux.")
	}
	if parent.GetString("project_id") != r.GetString("project_id") {
		return validation.NewError("project_mismatch", "Une sous-tâche appartient au projet de sa parente.")
	}
	if !r.IsNew() {
		n, err := app.CountRecords("tasks", dbx.HashExp{"parent_id": r.Id})
		if err != nil {
			return err
		}
		if n > 0 {
			return validation.NewError("too_deep", "Une tâche qui a des sous-tâches ne peut pas devenir sous-tâche.")
		}
	}
	return nil
}

func (h *hooks) validateReminder(e *core.RecordEvent) error {
	r := e.Record
	if r.GetString("type") == "absolute" && r.GetDateTime("remind_at").IsZero() {
		return validation.Errors{"remind_at": validation.NewError("required", "Heure du rappel requise.")}
	}
	return e.Next()
}

func (h *hooks) validateCompletion(e *core.RecordEvent) error {
	r := e.Record
	if r.GetDateTime("completed_at").IsZero() {
		r.Set("completed_at", h.clock.Now())
	}
	if d := r.GetString("occurrence_date"); d != "" {
		if _, err := time.Parse(time.DateOnly, d); err != nil {
			return validation.Errors{"occurrence_date": validation.NewError("invalid_date", "Date invalide.")}
		}
	}
	return e.Next()
}

func (h *hooks) validateSettings(e *core.RecordEvent) error {
	r := e.Record
	if spaceID := r.GetString("default_space_id"); spaceID != "" {
		space, err := e.App.FindRecordById("spaces", spaceID)
		if err != nil || space.GetString("user_id") != r.GetString("user_id") {
			return validation.Errors{"default_space_id": validation.NewError("foreign_space", "L'espace doit vous appartenir.")}
		}
	}
	return e.Next()
}

// ---------------------------------------------------------------------------
// Helpers

// DefaultSpaceID returns the user's default space: the one in settings,
// otherwise the first space by position.
func DefaultSpaceID(app core.App, userID string) (string, error) {
	if s, err := app.FindFirstRecordByData("settings", "user_id", userID); err == nil {
		if id := s.GetString("default_space_id"); id != "" {
			return id, nil
		}
	}
	spaces, err := app.FindRecordsByFilter("spaces", "user_id = {:u}", "position", 1, 0, dbx.Params{"u": userID})
	if err != nil {
		return "", err
	}
	if len(spaces) == 0 {
		return "", errors.New("user has no space")
	}
	return spaces[0].Id, nil
}

func findMember(app core.App, projectID, userID string) (*core.Record, error) {
	return app.FindFirstRecordByFilter("project_members", "project_id = {:p} && user_id = {:u}",
		dbx.Params{"p": projectID, "u": userID})
}

func saveMember(app core.App, projectID, userID, spaceID, role string) error {
	m, err := newRecord(app, "project_members")
	if err != nil {
		return err
	}
	m.Set("project_id", projectID)
	m.Set("user_id", userID)
	m.Set("space_id", spaceID)
	m.Set("role", role)
	m.Set("position", "a0")
	return app.Save(m)
}

func newRecord(app core.App, collection string) (*core.Record, error) {
	c, err := app.FindCachedCollectionByNameOrId(collection)
	if err != nil {
		return nil, err
	}
	return core.NewRecord(c), nil
}
