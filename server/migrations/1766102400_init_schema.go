// Package migrations holds the Go migrations of the application schema.
// Importing it registers them in core.AppMigrations.
package migrations

import (
	"fmt"

	"github.com/pocketbase/pocketbase/core"
	m "github.com/pocketbase/pocketbase/migrations"
	"github.com/pocketbase/pocketbase/tools/types"
)

// Stable collection ids, so relations can be declared before collections exist.
const (
	SpacesID         = "pbc_spaces"
	ProjectsID       = "pbc_projects"
	ProjectMembersID = "pbc_project_members"
	TasksID          = "pbc_tasks"
	LabelsID         = "pbc_labels"
	TaskLabelsID     = "pbc_task_labels"
	RemindersID      = "pbc_reminders"
	CompletionsID    = "pbc_completions"
	DevicesID        = "pbc_devices"
	SettingsID       = "pbc_settings"
)

const (
	// UUIDPattern validates client-generated ids (lowercase, any version).
	UUIDPattern = `^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$`
	// uuidV4Generator is used when the client does not provide an id.
	uuidV4Generator = `[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}`

	// LocalDatePattern is a calendar date without time zone (YYYY-MM-DD).
	LocalDatePattern = `^\d{4}-\d{2}-\d{2}$`
	// LocalTimePattern is a wall-clock time (HH:MM).
	LocalTimePattern = `^\d{2}:\d{2}$`
)

// Access rule fragments.
const (
	isAuth = `@request.auth.id != ""`
	// The authenticated user is a member of the project referenced by `p`.
	memberOf = `%s.project_members_via_project_id.user_id ?= @request.auth.id`
)

func init() {
	m.Register(up, down)
}

func up(app core.App) error {
	users, err := app.FindCollectionByNameOrId("users")
	if err != nil {
		return err
	}

	collections := []*core.Collection{
		spaces(users.Id),
		projects(users.Id),
		projectMembers(users.Id),
		tasks(users.Id),
		labels(users.Id),
		taskLabels(users.Id),
		reminders(users.Id),
		completions(users.Id),
		devices(users.Id),
		settings(users.Id),
	}

	// First pass without rules: rules may reference back-relations of
	// collections that do not exist yet.
	// Self-relations (tasks.parent_id) and indexes are added in the second
	// pass too.
	rules := make([]accessRules, len(collections))
	selfRels := make([][]core.Field, len(collections))
	indexes := make([]types.JSONArray[string], len(collections))
	for i, c := range collections {
		rules[i] = takeRules(c)
		indexes[i], c.Indexes = c.Indexes, nil
		for _, field := range c.Fields {
			if rel, ok := field.(*core.RelationField); ok && rel.CollectionId == c.Id {
				selfRels[i] = append(selfRels[i], rel)
			}
		}
		for _, rel := range selfRels[i] {
			c.Fields.RemoveByName(rel.GetName())
		}
		if err := app.Save(c); err != nil {
			return err
		}
	}
	for i, c := range collections {
		c.Fields.Add(selfRels[i]...)
		c.Indexes = indexes[i]
		rules[i].apply(c)
		if err := app.Save(c); err != nil {
			return err
		}
	}

	// Users: signup is closed (accounts are created by a superuser or the seed
	// command); co-members of a project can see each other (email stays hidden).
	coMember := `id = @request.auth.id || (` +
		`@collection.project_members.user_id ?= id && ` +
		`@collection.project_members.project_id.project_members_via_project_id.user_id ?= @request.auth.id)`
	users.ListRule = types.Pointer(coMember)
	users.ViewRule = types.Pointer(coMember)
	users.CreateRule = nil
	users.UpdateRule = types.Pointer(`id = @request.auth.id`)
	users.DeleteRule = nil
	return app.Save(users)
}

func down(app core.App) error {
	ids := []string{
		SettingsID, DevicesID, CompletionsID, RemindersID, TaskLabelsID,
		LabelsID, TasksID, ProjectMembersID, ProjectsID, SpacesID,
	}
	for _, id := range ids {
		c, err := app.FindCollectionByNameOrId(id)
		if err != nil {
			continue
		}
		if err := app.Delete(c); err != nil {
			return err
		}
	}
	return nil
}

// ---------------------------------------------------------------------------
// Collections

func spaces(usersID string) *core.Collection {
	c := newSynced("spaces", SpacesID)
	c.Fields.Add(
		ownerRel("user_id", usersID),
		&core.TextField{Name: "name", Required: true, Max: 100},
		&core.TextField{Name: "color", Max: 20},
		&core.JSONField{Name: "quiet_hours", MaxSize: 10_000},
		&core.TextField{Name: "position", Max: 100},
	)
	addTimestamps(c)
	c.AddIndex("idx_spaces_user", false, "user_id", "")
	setRules(c, accessRules{
		list:   `user_id = @request.auth.id`,
		view:   `user_id = @request.auth.id`,
		create: isAuth + ` && user_id = @request.auth.id`,
		update: `user_id = @request.auth.id && ` + unchanged("user_id"),
		delete: `user_id = @request.auth.id`,
	})
	return c
}

func projects(usersID string) *core.Collection {
	c := newSynced("projects", ProjectsID)
	c.Fields.Add(
		ownerRel("owner_id", usersID),
		&core.TextField{Name: "name", Required: true, Max: 200},
		&core.TextField{Name: "color", Max: 20},
		&core.BoolField{Name: "is_inbox"},
		&core.TextField{Name: "position", Max: 100},
		&core.BoolField{Name: "archived"},
	)
	addTimestamps(c)
	visible := `(owner_id = @request.auth.id || project_members_via_project_id.user_id ?= @request.auth.id)`
	setRules(c, accessRules{
		list: visible,
		view: visible,
		// Inboxes are only created by the signup hook.
		create: isAuth + ` && owner_id = @request.auth.id && is_inbox = false`,
		update: visible + ` && ` + unchanged("owner_id") + ` && ` + unchanged("is_inbox"),
		delete: `owner_id = @request.auth.id && is_inbox = false`,
	})
	return c
}

func projectMembers(usersID string) *core.Collection {
	c := newSynced("project_members", ProjectMembersID)
	c.Fields.Add(
		&core.RelationField{Name: "project_id", CollectionId: ProjectsID, Required: true, CascadeDelete: true, MaxSelect: 1},
		ownerRel("user_id", usersID),
		// The space where this member files the project. Filled with the
		// member's default space by a hook when empty.
		&core.RelationField{Name: "space_id", CollectionId: SpacesID, Required: true, MaxSelect: 1},
		&core.SelectField{Name: "role", Required: true, MaxSelect: 1, Values: []string{"owner", "member"}},
		&core.TextField{Name: "position", Max: 100},
	)
	addTimestamps(c)
	c.AddIndex("idx_project_members_unique", true, "project_id, user_id", "")
	c.AddIndex("idx_project_members_user", false, "user_id", "")
	setRules(c, accessRules{
		list: f(memberOf, "project_id"),
		view: f(memberOf, "project_id"),
		// Only the owner shares a (non-inbox) project; the owner row is
		// created by a hook.
		create: `project_id.owner_id = @request.auth.id && project_id.is_inbox = false && role = "member"`,
		// A member only edits their own row (space, position).
		update: `user_id = @request.auth.id && ` + unchanged("user_id") + ` && ` +
			unchanged("project_id") + ` && ` + unchanged("role"),
		// The owner removes a member, or a member leaves.
		delete: `role = "member" && (user_id = @request.auth.id || project_id.owner_id = @request.auth.id)`,
	})
	return c
}

func tasks(usersID string) *core.Collection {
	c := newSynced("tasks", TasksID)
	minP, maxP := 1.0, 4.0
	c.Fields.Add(
		&core.RelationField{Name: "project_id", CollectionId: ProjectsID, Required: true, CascadeDelete: true, MaxSelect: 1},
		&core.RelationField{Name: "assignee_id", CollectionId: usersID, MaxSelect: 1},
		&core.RelationField{Name: "parent_id", CollectionId: TasksID, CascadeDelete: true, MaxSelect: 1},
		&core.TextField{Name: "title", Required: true, Max: 500},
		&core.TextField{Name: "description", Max: 10_000},
		&core.NumberField{Name: "priority", Required: true, OnlyInt: true, Min: &minP, Max: &maxP},
		&core.TextField{Name: "due_date", Pattern: LocalDatePattern},
		&core.TextField{Name: "due_time", Pattern: LocalTimePattern},
		&core.TextField{Name: "timezone", Required: true, Max: 64},
		&core.TextField{Name: "rrule", Max: 500},
		&core.SelectField{Name: "recurrence_mode", Required: true, MaxSelect: 1, Values: []string{"fixed", "after_completion"}},
		&core.SelectField{Name: "status", Required: true, MaxSelect: 1, Values: []string{"open", "done", "to_parse"}},
		&core.TextField{Name: "raw_input", Max: 2000},
		&core.TextField{Name: "position", Max: 100},
		&core.DateField{Name: "completed_at"},
		&core.BoolField{Name: "catch_up"},
	)
	addTimestamps(c)
	c.AddIndex("idx_tasks_project", false, "project_id", "")
	c.AddIndex("idx_tasks_parent", false, "parent_id", "")
	c.AddIndex("idx_tasks_due", false, "due_date", "")
	c.AddIndex("idx_tasks_updated", false, "updated_at", "")
	member := f(memberOf, "project_id")
	setRules(c, accessRules{
		list:   member,
		view:   member,
		create: member,
		// Moving a task requires membership of the target project too.
		update: member + ` && (@request.body.project_id:isset = false || ` +
			f(memberOf, "@request.body.project_id") + `)`,
		delete: member,
	})
	return c
}

func labels(usersID string) *core.Collection {
	c := newSynced("labels", LabelsID)
	c.Fields.Add(
		ownerRel("user_id", usersID),
		&core.TextField{Name: "name", Required: true, Max: 100},
		&core.TextField{Name: "color", Max: 20},
	)
	addTimestamps(c)
	c.AddIndex("idx_labels_user", false, "user_id", "")
	own := `user_id = @request.auth.id`
	setRules(c, accessRules{
		list: own, view: own, delete: own,
		create: isAuth + ` && ` + own,
		update: own + ` && ` + unchanged("user_id"),
	})
	return c
}

func taskLabels(usersID string) *core.Collection {
	c := newSynced("task_labels", TaskLabelsID)
	c.Fields.Add(
		&core.RelationField{Name: "task_id", CollectionId: TasksID, Required: true, CascadeDelete: true, MaxSelect: 1},
		&core.RelationField{Name: "label_id", CollectionId: LabelsID, Required: true, CascadeDelete: true, MaxSelect: 1},
		ownerRel("user_id", usersID),
	)
	addTimestamps(c)
	c.AddIndex("idx_task_labels_unique", true, "task_id, label_id, user_id", "")
	visible := `user_id = @request.auth.id && ` + f(memberOf, "task_id.project_id")
	setRules(c, accessRules{
		list: visible, view: visible, delete: visible,
		create: visible + ` && label_id.user_id = @request.auth.id`,
		// Links are immutable: delete and recreate.
		update: "",
	})
	c.UpdateRule = nil
	return c
}

func reminders(usersID string) *core.Collection {
	c := newSynced("reminders", RemindersID)
	c.Fields.Add(
		&core.RelationField{Name: "task_id", CollectionId: TasksID, Required: true, CascadeDelete: true, MaxSelect: 1},
		ownerRel("user_id", usersID),
		&core.SelectField{Name: "type", Required: true, MaxSelect: 1, Values: []string{"offset", "absolute"}},
		&core.NumberField{Name: "offset_minutes", OnlyInt: true},
		&core.DateField{Name: "remind_at"},
	)
	addTimestamps(c)
	c.AddIndex("idx_reminders_task", false, "task_id", "")
	visible := `user_id = @request.auth.id && ` + f(memberOf, "task_id.project_id")
	setRules(c, accessRules{
		list: visible, view: visible, delete: visible, create: visible,
		update: visible + ` && ` + unchanged("user_id") + ` && ` + unchanged("task_id"),
	})
	return c
}

func completions(usersID string) *core.Collection {
	c := newSynced("completions", CompletionsID)
	c.Fields.Add(
		&core.RelationField{Name: "task_id", CollectionId: TasksID, Required: true, CascadeDelete: true, MaxSelect: 1},
		&core.TextField{Name: "occurrence_date", Required: true, Pattern: LocalDatePattern},
		&core.DateField{Name: "completed_at", Required: true},
		&core.RelationField{Name: "completed_by", CollectionId: usersID, MaxSelect: 1},
		&core.TextField{Name: "device_id", Max: 100},
	)
	addTimestamps(c)
	// Idempotent completion: one row per occurrence.
	c.AddIndex("idx_completions_unique", true, "task_id, occurrence_date", "")
	member := f(memberOf, "task_id.project_id")
	setRules(c, accessRules{
		list: member, view: member, delete: member,
		create: member + ` && completed_by = @request.auth.id`,
		update: "",
	})
	c.UpdateRule = nil
	return c
}

func devices(usersID string) *core.Collection {
	c := newSynced("devices", DevicesID)
	c.Fields.Add(
		ownerRel("user_id", usersID),
		&core.TextField{Name: "name", Max: 100},
		&core.SelectField{Name: "platform", Required: true, MaxSelect: 1, Values: []string{"android", "web"}},
		&core.JSONField{Name: "web_push", MaxSize: 10_000},
		// When true, the server does not send reminder Web Push to this user.
		&core.BoolField{Name: "handles_reminders"},
		&core.DateField{Name: "last_seen_at"},
	)
	addTimestamps(c)
	own := `user_id = @request.auth.id`
	setRules(c, accessRules{
		list: own, view: own, delete: own,
		create: isAuth + ` && ` + own,
		update: own + ` && ` + unchanged("user_id"),
	})
	return c
}

func settings(usersID string) *core.Collection {
	c := newSynced("settings", SettingsID)
	c.Fields.Add(
		ownerRel("user_id", usersID),
		&core.RelationField{Name: "default_space_id", CollectionId: SpacesID, MaxSelect: 1},
		&core.BoolField{Name: "default_reminder_enabled"},
		&core.NumberField{Name: "default_reminder_minutes", OnlyInt: true},
		&core.TextField{Name: "llm_provider", Max: 50},
		// Sort/group options per view (docs/SPECS.md § Tri).
		&core.JSONField{Name: "view_prefs", MaxSize: 50_000},
		// Per-type notification toggles (docs/SPECS.md § Rappels).
		&core.JSONField{Name: "notification_prefs", MaxSize: 10_000},
	)
	addTimestamps(c)
	c.AddIndex("idx_settings_user", true, "user_id", "")
	own := `user_id = @request.auth.id`
	setRules(c, accessRules{
		list: own, view: own,
		update: own + ` && ` + unchanged("user_id"),
	})
	// Created by the signup hook, never deleted by clients.
	c.CreateRule = nil
	c.DeleteRule = nil
	return c
}

// ---------------------------------------------------------------------------
// Helpers

// newSynced creates a base collection whose id is a UUID that clients may
// generate themselves (offline-first sync).
func newSynced(name, id string) *core.Collection {
	c := core.NewBaseCollection(name, id)
	idField := c.Fields.GetByName("id").(*core.TextField)
	idField.Min = 36
	idField.Max = 36
	idField.Pattern = UUIDPattern
	idField.AutogeneratePattern = uuidV4Generator
	return c
}

func addTimestamps(c *core.Collection) {
	c.Fields.Add(
		&core.AutodateField{Name: "created_at", OnCreate: true},
		&core.AutodateField{Name: "updated_at", OnCreate: true, OnUpdate: true},
		// Soft delete for sync.
		&core.DateField{Name: "deleted_at"},
	)
}

func ownerRel(name, usersID string) *core.RelationField {
	return &core.RelationField{Name: name, CollectionId: usersID, Required: true, CascadeDelete: true, MaxSelect: 1}
}

// unchanged forbids changing a field through an update request.
func unchanged(field string) string {
	return `(@request.body.` + field + `:isset = false || @request.body.` + field + ` = ` + field + `)`
}

func f(format, arg string) string { return fmt.Sprintf(format, arg) }

type accessRules struct {
	list, view, create, update, delete string
	nilUpdate, nilCreate, nilDelete    bool
}

func setRules(c *core.Collection, r accessRules) {
	c.ListRule = types.Pointer(r.list)
	c.ViewRule = types.Pointer(r.view)
	c.CreateRule = types.Pointer(r.create)
	c.UpdateRule = types.Pointer(r.update)
	c.DeleteRule = types.Pointer(r.delete)
}

// takeRules removes the rules from c (locking it to superusers) and returns
// them for a second pass.
func takeRules(c *core.Collection) accessRules {
	r := accessRules{
		nilCreate: c.CreateRule == nil,
		nilUpdate: c.UpdateRule == nil,
		nilDelete: c.DeleteRule == nil,
	}
	deref := func(p *string) string {
		if p == nil {
			return ""
		}
		return *p
	}
	r.list, r.view = deref(c.ListRule), deref(c.ViewRule)
	r.create, r.update, r.delete = deref(c.CreateRule), deref(c.UpdateRule), deref(c.DeleteRule)
	c.ListRule, c.ViewRule, c.CreateRule, c.UpdateRule, c.DeleteRule = nil, nil, nil, nil, nil
	return r
}

func (r accessRules) apply(c *core.Collection) {
	setRules(c, r)
	if r.nilCreate {
		c.CreateRule = nil
	}
	if r.nilUpdate {
		c.UpdateRule = nil
	}
	if r.nilDelete {
		c.DeleteRule = nil
	}
}
