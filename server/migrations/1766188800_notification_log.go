package migrations

import (
	"github.com/pocketbase/pocketbase/core"
	m "github.com/pocketbase/pocketbase/migrations"
)

// NotificationLogID is a server-only collection (no API rule: superusers
// only) recording sent scheduled notifications, so a reminder is never sent
// twice for the same occurrence.
const NotificationLogID = "pbc_notification_log"

func init() {
	m.Register(func(app core.App) error {
		users, err := app.FindCollectionByNameOrId("users")
		if err != nil {
			return err
		}
		c := core.NewBaseCollection("notification_log", NotificationLogID)
		c.Fields.Add(
			// e.g. "reminder:<reminder id>:<occurrence date>"
			&core.TextField{Name: "key", Required: true, Max: 200},
			ownerRel("user_id", users.Id),
			&core.TextField{Name: "kind", Max: 50},
			&core.AutodateField{Name: "created_at", OnCreate: true},
		)
		c.AddIndex("idx_notification_log_key", true, "key", "")
		c.AddIndex("idx_notification_log_created", false, "created_at", "")
		return app.Save(c)
	}, func(app core.App) error {
		c, err := app.FindCollectionByNameOrId(NotificationLogID)
		if err != nil {
			return nil
		}
		return app.Delete(c)
	})
}
