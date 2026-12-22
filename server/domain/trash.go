package domain

import (
	"encoding/json"
	"net/http"

	"github.com/pocketbase/dbx"
	"github.com/pocketbase/pocketbase/apis"
	"github.com/pocketbase/pocketbase/core"
)

// Trash: tasks deleted by a client (deleted_at set) stay in the database
// until the user empties the trash. No automatic purge.
func registerTrash(app core.App) {
	app.OnServe().BindFunc(func(e *core.ServeEvent) error {
		e.Router.GET("/api/trash", trashStats).Bind(apis.RequireAuth("users"))
		e.Router.POST("/api/trash/empty", trashEmpty).Bind(apis.RequireAuth("users"))
		return e.Next()
	})
}

// trashed: deleted tasks (subtasks included) of the projects the user is a
// member of, the same visibility as the tasks' access rules.
func trashed(app core.App, userID string) ([]*core.Record, error) {
	return app.FindRecordsByFilter("tasks",
		"deleted_at != '' && project_id.project_members_via_project_id.user_id ?= {:u}",
		"", 0, 0, dbx.Params{"u": userID})
}

// trashStats: number of tasks in the trash and the space they take (records
// and their photos, thumbnails included).
func trashStats(e *core.RequestEvent) error {
	tasks, err := trashed(e.App, e.Auth.Id)
	if err != nil {
		return e.InternalServerError("", err)
	}
	fsys, err := e.App.NewFilesystem()
	if err != nil {
		return e.InternalServerError("", err)
	}
	defer fsys.Close()
	var size int64
	for _, t := range tasks {
		if raw, err := json.Marshal(t); err == nil {
			size += int64(len(raw))
		}
		if len(t.GetStringSlice("photos")) == 0 {
			continue
		}
		files, err := fsys.List(t.BaseFilesPath() + "/")
		if err != nil {
			continue
		}
		for _, f := range files {
			size += f.Size
		}
	}
	return e.JSON(http.StatusOK, map[string]any{"count": len(tasks), "bytes": size})
}

// trashEmpty deletes the trashed tasks for good (photos, reminders and
// completions go with them).
func trashEmpty(e *core.RequestEvent) error {
	tasks, err := trashed(e.App, e.Auth.Id)
	if err != nil {
		return e.InternalServerError("", err)
	}
	deleted := 0
	err = e.App.RunInTransaction(func(tx core.App) error {
		// Subtasks first: a parent's cascade would otherwise delete them
		// before their turn.
		for _, pass := range []bool{true, false} {
			for _, t := range tasks {
				if (t.GetString("parent_id") != "") != pass {
					continue
				}
				fresh, err := tx.FindRecordById("tasks", t.Id)
				if err != nil {
					continue // already gone with its parent
				}
				if err := tx.Delete(fresh); err != nil {
					return err
				}
				deleted++
			}
		}
		return nil
	})
	if err != nil {
		return e.BadRequestError("Impossible de vider la corbeille.", err)
	}
	return e.JSON(http.StatusOK, map[string]any{"deleted": deleted})
}
