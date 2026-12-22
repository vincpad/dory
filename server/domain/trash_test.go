package domain_test

import (
	"net/http"
	"testing"
	"time"

	"github.com/pocketbase/pocketbase/core"
	"github.com/pocketbase/pocketbase/tests"
	"github.com/pocketbase/pocketbase/tools/filesystem"
)

const liveTaskID = "00000000-0000-4000-8000-0000000000d1"

// withTrash: alice's private task (with a photo) and the shared task (with
// its subtask) are in the trash; another task of alice's is not.
func withTrash(t testing.TB) *tests.TestApp {
	app := newApp(t)
	live := core.NewRecord(mustCollection(app, "tasks"))
	live.Load(map[string]any{"id": liveTaskID, "project_id": fx.aliceInboxes["Perso"], "title": "Encore là"})
	if err := app.Save(live); err != nil {
		t.Fatal(err)
	}
	for _, id := range []string{aliceTaskID, sharedTaskID, sharedSubtaskID} {
		task, err := app.FindRecordById("tasks", id)
		if err != nil {
			t.Fatal(err)
		}
		if id == aliceTaskID {
			f, _ := filesystem.NewFileFromBytes(tinyPNG, "photo.png")
			task.Set("photos+", f)
		}
		task.Set("deleted_at", "2026-12-19 10:00:00.000Z")
		if err := app.Save(task); err != nil {
			t.Fatal(err)
		}
	}
	return app
}

func TestTrash(t *testing.T) {
	exists := func(app core.App, id string) bool {
		_, err := app.FindRecordById("tasks", id)
		return err == nil
	}
	scenarios := []tests.ApiScenario{
		{
			Name: "alice sees her trash: 3 tasks, photo size counted", Method: http.MethodGet, URL: "/api/trash",
			Headers:        map[string]string{"Authorization": fx.aliceToken},
			ExpectedStatus: http.StatusOK, ExpectedContent: []string{`"count":3`},
			TestAppFactory: withTrash,
		},
		{
			Name: "bob only sees the shared project's deleted tasks", Method: http.MethodGet, URL: "/api/trash",
			Headers:        map[string]string{"Authorization": fx.bobToken},
			ExpectedStatus: http.StatusOK, ExpectedContent: []string{`"count":2`},
			TestAppFactory: withTrash,
		},
		{
			Name: "carol has an empty trash", Method: http.MethodGet, URL: "/api/trash",
			Headers:        map[string]string{"Authorization": fx.carolToken},
			ExpectedStatus: http.StatusOK, ExpectedContent: []string{`"count":0`, `"bytes":0`},
			TestAppFactory: withTrash,
		},
		{
			Name: "anonymous is refused", Method: http.MethodGet, URL: "/api/trash",
			ExpectedStatus: http.StatusUnauthorized, ExpectedContent: []string{`"status":401`},
			TestAppFactory: withTrash,
		},
		{
			Name: "bob empties: the shared tasks go, alice's private task stays", Method: http.MethodPost, URL: "/api/trash/empty",
			Headers:        map[string]string{"Authorization": fx.bobToken},
			ExpectedStatus: http.StatusOK, ExpectedContent: []string{`"deleted":2`},
			TestAppFactory: withTrash,
			AfterTestFunc: func(t testing.TB, app *tests.TestApp, _ *http.Response) {
				if exists(app, sharedTaskID) || exists(app, sharedSubtaskID) {
					t.Fatal("shared tasks still there")
				}
				if !exists(app, aliceTaskID) {
					t.Fatal("bob deleted alice's private task")
				}
			},
		},
		{
			Name: "alice empties hers: tasks and photo files are gone, live tasks stay", Method: http.MethodPost, URL: "/api/trash/empty",
			Headers:        map[string]string{"Authorization": fx.aliceToken},
			ExpectedStatus: http.StatusOK, ExpectedContent: []string{`"deleted":3`},
			TestAppFactory: withTrash,
			AfterTestFunc: func(t testing.TB, app *tests.TestApp, _ *http.Response) {
				if exists(app, aliceTaskID) {
					t.Fatal("trashed task still there")
				}
				// PocketBase removes a deleted record's files in the background.
				fsys, _ := app.NewFilesystem()
				defer fsys.Close()
				left := -1
				for i := 0; i < 40 && left != 0; i++ {
					files, _ := fsys.List("pbc_tasks/" + aliceTaskID + "/")
					if left = len(files); left != 0 {
						time.Sleep(50 * time.Millisecond)
					}
				}
				if left != 0 {
					t.Fatalf("photo files left: %d", left)
				}
				if !exists(app, liveTaskID) {
					t.Fatal("a live task was deleted too")
				}
			},
		},
	}
	for _, s := range scenarios {
		s.Test(t)
	}
}
