package domain_test

import (
	"errors"
	"testing"

	"github.com/pocketbase/dbx"
	"github.com/pocketbase/pocketbase/core"

	"github.com/todo-kickoff/server/domain"
)

func TestSignupCreatesDefaults(t *testing.T) {
	app := newApp(t)
	defer app.Cleanup()

	u := core.NewRecord(mustCollection(app, "users"))
	u.SetEmail("dave@example.com")
	u.SetPassword("password123")
	if err := app.Save(u); err != nil {
		t.Fatal(err)
	}

	spaces, err := spacesByName(app, u.Id)
	if err != nil {
		t.Fatal(err)
	}
	if len(spaces) != 2 || spaces[domain.SpaceProName] == "" || spaces[domain.SpacePersoName] == "" {
		t.Fatalf("want Pro and Perso spaces, got %v", spaces)
	}
	inboxes, err := inboxesBySpace(app, u.Id, spaces)
	if err != nil {
		t.Fatal(err)
	}
	if inboxes[domain.SpaceProName] == inboxes[domain.SpacePersoName] {
		t.Fatal("each space needs its own inbox")
	}
	for _, id := range inboxes {
		p, err := app.FindRecordById("projects", id)
		if err != nil {
			t.Fatal(err)
		}
		if !p.GetBool("is_inbox") || p.GetString("name") != domain.InboxName || p.GetString("owner_id") != u.Id {
			t.Fatalf("bad inbox: %v", p.PublicExport())
		}
	}
	settings, err := app.FindFirstRecordByData("settings", "user_id", u.Id)
	if err != nil {
		t.Fatal(err)
	}
	if settings.GetString("default_space_id") != spaces[domain.SpacePersoName] {
		t.Fatal("default space should be Perso")
	}
}

func TestSignupIsAtomic(t *testing.T) {
	app := newApp(t)
	defer app.Cleanup()

	// Make the follow-up writes fail: spaces can no longer be saved.
	app.OnRecordValidate("spaces").BindFunc(func(e *core.RecordEvent) error {
		return errors.New("boom")
	})
	u := core.NewRecord(mustCollection(app, "users"))
	u.SetEmail("erin@example.com")
	u.SetPassword("password123")
	if err := app.Save(u); err == nil {
		t.Fatal("expected signup to fail")
	}
	if _, err := app.FindAuthRecordByEmail("users", "erin@example.com"); err == nil {
		t.Fatal("user must not exist when its defaults could not be created")
	}
}

func TestNewProjectIsFiledInDefaultSpace(t *testing.T) {
	app := newApp(t)
	defer app.Cleanup()

	p := core.NewRecord(mustCollection(app, "projects"))
	p.Set("owner_id", bobID)
	p.Set("name", "Vélo")
	if err := app.Save(p); err != nil {
		t.Fatal(err)
	}
	m, err := app.FindFirstRecordByFilter("project_members", "project_id = {:p}", dbx.Params{"p": p.Id})
	if err != nil {
		t.Fatal(err)
	}
	if m.GetString("user_id") != bobID || m.GetString("role") != "owner" ||
		m.GetString("space_id") != fx.bobSpaces[domain.SpacePersoName] {
		t.Fatalf("bad owner membership: %v", m.PublicExport())
	}
}

func TestMovingParentMovesSubtasks(t *testing.T) {
	app := newApp(t)
	defer app.Cleanup()

	parent, err := app.FindRecordById("tasks", sharedTaskID)
	if err != nil {
		t.Fatal(err)
	}
	target := fx.aliceInboxes[domain.SpaceProName]
	parent.Set("project_id", target)
	if err := app.Save(parent); err != nil {
		t.Fatal(err)
	}
	child, err := app.FindRecordById("tasks", sharedSubtaskID)
	if err != nil {
		t.Fatal(err)
	}
	if child.GetString("project_id") != target {
		t.Fatalf("subtask stayed in %s", child.GetString("project_id"))
	}
}
