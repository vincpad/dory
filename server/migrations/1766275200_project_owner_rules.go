package migrations

import (
	"github.com/pocketbase/pocketbase/core"
	m "github.com/pocketbase/pocketbase/migrations"
	"github.com/pocketbase/pocketbase/tools/types"
)

// Project management (web and Android): every member may rename a shared
// project, but only its owner archives or deletes it (deleted_at), and never
// an inbox.
const (
	projectVisible       = `(owner_id = @request.auth.id || project_members_via_project_id.user_id ?= @request.auth.id)`
	projectUpdateBefore  = projectVisible + ` && (@request.body.owner_id:isset = false || @request.body.owner_id = owner_id) && (@request.body.is_inbox:isset = false || @request.body.is_inbox = is_inbox)`
	projectOwnerOnlyEdit = ` && (((@request.body.archived:isset = false || @request.body.archived = archived) && ` +
		`(@request.body.deleted_at:isset = false || @request.body.deleted_at = deleted_at)) || ` +
		`(owner_id = @request.auth.id && is_inbox = false))`
)

func init() {
	m.Register(func(app core.App) error {
		c, err := app.FindCollectionByNameOrId(ProjectsID)
		if err != nil {
			return err
		}
		c.UpdateRule = types.Pointer(projectUpdateBefore + projectOwnerOnlyEdit)
		return app.Save(c)
	}, func(app core.App) error {
		c, err := app.FindCollectionByNameOrId(ProjectsID)
		if err != nil {
			return err
		}
		c.UpdateRule = types.Pointer(projectUpdateBefore)
		return app.Save(c)
	})
}
