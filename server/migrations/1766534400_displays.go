package migrations

import (
	"github.com/pocketbase/pocketbase/core"
	m "github.com/pocketbase/pocketbase/migrations"
	"github.com/pocketbase/pocketbase/tools/types"
)

const (
	DisplaysID        = "pbc_displays"
	DisplayPairingsID = "pbc_display_pairings"
)

// E-ink devices (docs/decisions/0011-appareil-eink.md). `displays`: a paired
// device, authenticated by a token of which only the SHA-256 is stored. The
// owner lists and deletes (revokes) them; only pairing creates them.
// `display_pairings`: short-lived pairing requests, server-only (no rules).
func init() {
	m.Register(func(app core.App) error {
		users, err := app.FindCollectionByNameOrId("users")
		if err != nil {
			return err
		}

		displays := core.NewBaseCollection("displays", DisplaysID)
		displays.Fields.Add(
			&core.RelationField{Name: "user_id", CollectionId: users.Id, Required: true, CascadeDelete: true, MaxSelect: 1},
			&core.TextField{Name: "name", Required: true, Max: 60},
			&core.TextField{Name: "token_hash", Required: true, Hidden: true, Max: 64},
			&core.DateField{Name: "last_seen_at"},
			&core.AutodateField{Name: "created_at", OnCreate: true},
		)
		displays.AddIndex("idx_displays_token", true, "token_hash", "")
		own := `user_id = @request.auth.id`
		displays.ListRule = types.Pointer(own)
		displays.ViewRule = types.Pointer(own)
		displays.DeleteRule = types.Pointer(own)
		if err := app.Save(displays); err != nil {
			return err
		}

		pairings := core.NewBaseCollection("display_pairings", DisplayPairingsID)
		pairings.Fields.Add(
			&core.TextField{Name: "code", Required: true, Max: 6},
			&core.TextField{Name: "secret_hash", Required: true, Max: 64},
			&core.TextField{Name: "name", Max: 60},
			&core.DateField{Name: "expires_at", Required: true},
			// Set when a user claims the code; the device fetches the token once.
			&core.TextField{Name: "display_id", Max: 32},
			&core.TextField{Name: "token", Hidden: true, Max: 128},
		)
		pairings.AddIndex("idx_display_pairings_code", true, "code", "")
		return app.Save(pairings)
	}, func(app core.App) error {
		for _, id := range []string{DisplayPairingsID, DisplaysID} {
			c, err := app.FindCollectionByNameOrId(id)
			if err != nil {
				return err
			}
			if err := app.Delete(c); err != nil {
				return err
			}
		}
		return nil
	})
}
