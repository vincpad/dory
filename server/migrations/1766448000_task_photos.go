package migrations

import (
	"github.com/pocketbase/pocketbase/core"
	m "github.com/pocketbase/pocketbase/migrations"
)

// Photos attached to a task (camera or picked image). Protected: reading a
// file needs a file token of a user who can view the task, so the task's
// access rules apply to its photos too. Stored in pb_data/storage.
func init() {
	m.Register(func(app core.App) error {
		c, err := app.FindCollectionByNameOrId(TasksID)
		if err != nil {
			return err
		}
		c.Fields.Add(&core.FileField{
			Name:      "photos",
			MaxSelect: 20,
			MaxSize:   15 << 20, // phones resize before upload; the web may not
			MimeTypes: []string{"image/jpeg", "image/png", "image/webp", "image/heic", "image/heif"},
			Thumbs:    []string{"240x240"},
			Protected: true,
		})
		return app.Save(c)
	}, func(app core.App) error {
		c, err := app.FindCollectionByNameOrId(TasksID)
		if err != nil {
			return err
		}
		c.Fields.RemoveByName("photos")
		return app.Save(c)
	})
}
