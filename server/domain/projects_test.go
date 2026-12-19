package domain_test

import (
	"net/http"
	"strings"
	"testing"

	"github.com/pocketbase/dbx"
	"github.com/pocketbase/pocketbase/core"
	"github.com/pocketbase/pocketbase/tests"

	"github.com/todo-kickoff/server/domain"
)

// after adds a check of the database once the request is done.
func after(s tests.ApiScenario, check func(t testing.TB, app *tests.TestApp)) tests.ApiScenario {
	s.AfterTestFunc = func(t testing.TB, app *tests.TestApp, _ *http.Response) { check(t, app) }
	return s
}

func TestProjectManagement(t *testing.T) {
	projects := api + "projects/records"
	shared := projects + "/" + sharedProjectID
	alicePro := fx.aliceSpaces[domain.SpaceProName]
	newProject := "00000000-0000-4000-8000-0000000000c1"

	runAll(t, []tests.ApiScenario{
		after(sc("create files the project in the chosen space", http.MethodPost, projects, fx.aliceToken,
			`{"id":"`+newProject+`","owner_id":"`+aliceID+`","name":"Client X","space_id":"`+alicePro+`"}`, http.StatusOK),
			func(t testing.TB, app *tests.TestApp) {
				m, err := app.FindFirstRecordByFilter("project_members", "project_id = {:p} && user_id = {:u}",
					dbx.Params{"p": newProject, "u": aliceID})
				if err != nil || m.GetString("space_id") != alicePro || m.GetString("role") != "owner" {
					t.Fatalf("owner membership: %v %v", m, err)
				}
			}),
		sc("create in someone else's space is refused", http.MethodPost, projects, fx.aliceToken,
			`{"owner_id":"`+aliceID+`","name":"x","space_id":"`+fx.bobSpaces[domain.SpaceProName]+`"}`, http.StatusBadRequest),
		sc("a member renames the shared project", http.MethodPatch, shared, fx.bobToken, `{"name":"Maison & jardin"}`,
			http.StatusOK, `"name":"Maison & jardin"`),
		sc("a member cannot archive it", http.MethodPatch, shared, fx.bobToken, `{"archived":true}`, http.StatusNotFound),
		sc("a member cannot delete it", http.MethodPatch, shared, fx.bobToken, `{"deleted_at":"2026-12-19 10:00:00.000Z"}`,
			http.StatusNotFound),
		sc("the owner archives it", http.MethodPatch, shared, fx.aliceToken, `{"archived":true}`, http.StatusOK, `"archived":true`),
		sc("an inbox cannot be archived", http.MethodPatch, projects+"/"+fx.aliceInboxes[domain.SpacePersoName], fx.aliceToken,
			`{"archived":true}`, http.StatusNotFound),
		after(sc("the owner deletes it: its tasks go too", http.MethodPatch, shared, fx.aliceToken,
			`{"deleted_at":"2026-12-19 10:00:00.000Z"}`, http.StatusOK),
			func(t testing.TB, app *tests.TestApp) {
				n, _ := app.CountRecords("tasks", dbx.HashExp{"project_id": sharedProjectID, "deleted_at": ""})
				if n != 0 {
					t.Fatalf("%d tasks left in the deleted project", n)
				}
			}),
		sc("a member leaves", http.MethodDelete, api+"project_members/records/"+fx.bobSharedMemberID, fx.bobToken, "",
			http.StatusNoContent),
		sc("the owner removes a member", http.MethodDelete, api+"project_members/records/"+fx.bobSharedMemberID, fx.aliceToken, "",
			http.StatusNoContent),
	})
}

func TestInvitation(t *testing.T) {
	invite := "/api/projects/" + sharedProjectID + "/members"
	aliceProject := "00000000-0000-4000-8000-0000000000c2"
	withAliceProject := func(t testing.TB) *tests.TestApp {
		app := newApp(t)
		r := core.NewRecord(mustCollection(app, "projects"))
		r.Load(map[string]any{"id": aliceProject, "owner_id": aliceID, "name": "Vacances"})
		if err := app.Save(r); err != nil {
			t.Fatal(err)
		}
		return app
	}
	inviteCarol := tests.ApiScenario{
		Name: "the owner invites by e-mail (case and spaces ignored)", Method: http.MethodPost,
		URL:            "/api/projects/" + aliceProject + "/members",
		Body:           strings.NewReader(`{"email":"  Carol@Example.com "}`),
		Headers:        map[string]string{"Authorization": fx.aliceToken, "Content-Type": "application/json"},
		ExpectedStatus: http.StatusOK, ExpectedContent: []string{`"user_id":"` + carolID + `"`},
		TestAppFactory: withAliceProject,
		AfterTestFunc: func(t testing.TB, app *tests.TestApp, _ *http.Response) {
			m, err := app.FindFirstRecordByFilter("project_members", "project_id = {:p} && user_id = {:u}",
				dbx.Params{"p": aliceProject, "u": carolID})
			if err != nil || m.GetString("role") != "member" || m.GetString("space_id") == "" {
				t.Fatalf("carol's membership: %v %v", m, err)
			}
		},
	}
	runAll(t, []tests.ApiScenario{
		inviteCarol,
		sc("unknown address: generic refusal", http.MethodPost, invite, fx.aliceToken, `{"email":"nobody@example.com"}`,
			http.StatusBadRequest, domain.InviteRefused),
		sc("already a member: same refusal", http.MethodPost, invite, fx.aliceToken, `{"email":"bob@example.com"}`,
			http.StatusBadRequest, domain.InviteRefused),
		sc("oneself: same refusal", http.MethodPost, invite, fx.aliceToken, `{"email":"alice@example.com"}`,
			http.StatusBadRequest, domain.InviteRefused),
		sc("a member cannot invite", http.MethodPost, invite, fx.bobToken, `{"email":"carol@example.com"}`, http.StatusForbidden),
		sc("an outsider does not see the project", http.MethodPost, invite, fx.carolToken, `{"email":"bob@example.com"}`,
			http.StatusNotFound),
		sc("an inbox is not shared", http.MethodPost, "/api/projects/"+fx.aliceInboxes[domain.SpacePersoName]+"/members",
			fx.aliceToken, `{"email":"carol@example.com"}`, http.StatusBadRequest),
		sc("anonymous is refused", http.MethodPost, invite, "", `{"email":"carol@example.com"}`, http.StatusUnauthorized),
	})
}
