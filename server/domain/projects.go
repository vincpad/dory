package domain

import (
	"net/http"
	"strings"

	"github.com/pocketbase/dbx"
	"github.com/pocketbase/pocketbase/apis"
	"github.com/pocketbase/pocketbase/core"
)

// InviteRefused is the only answer to an invitation that cannot be made:
// unknown address, the inviter's own, or already a member. A single message
// keeps the route from revealing who has an account.
const InviteRefused = "Impossible d'inviter cette adresse."

func registerProjects(app core.App) {
	// POST /api/collections/projects/records accepts an extra "space_id": the
	// creator's space where the project is filed (default space otherwise).
	app.OnRecordCreateRequest("projects").BindFunc(func(e *core.RecordRequestEvent) error {
		info, err := e.RequestInfo()
		if err != nil {
			return err
		}
		spaceID, _ := info.Body["space_id"].(string)
		if spaceID != "" && e.Auth != nil {
			space, err := e.App.FindRecordById("spaces", spaceID)
			if err != nil || space.GetString("user_id") != e.Auth.Id {
				return e.BadRequestError("Espace inconnu.", nil)
			}
		}
		if err := e.Next(); err != nil {
			return err
		}
		if spaceID == "" {
			return nil
		}
		member, err := findMember(e.App, e.Record.Id, e.Record.GetString("owner_id"))
		if err != nil {
			return err
		}
		member.Set("space_id", spaceID)
		return e.App.Save(member)
	})

	// Deleting a project (deleted_at, owner only) deletes its tasks the same
	// way, so every client's sync sees them go.
	app.OnRecordUpdate("projects").BindFunc(func(e *core.RecordEvent) error {
		deletedAt := e.Record.GetString("deleted_at")
		if deletedAt == "" || e.Record.Original().GetString("deleted_at") != "" {
			return e.Next()
		}
		original := e.App
		defer func() { e.App = original }()
		return original.RunInTransaction(func(tx core.App) error {
			e.App = tx
			if err := e.Next(); err != nil {
				return err
			}
			tasks, err := tx.FindRecordsByFilter("tasks", "project_id = {:p} && deleted_at = ''", "", 0, 0,
				dbx.Params{"p": e.Record.Id})
			if err != nil {
				return err
			}
			for _, t := range tasks {
				t.Set("deleted_at", deletedAt)
				if err := tx.Save(t); err != nil {
					return err
				}
			}
			return nil
		})
	})

	app.OnServe().BindFunc(func(e *core.ServeEvent) error {
		e.Router.POST("/api/projects/{id}/members", inviteHandler).Bind(apis.RequireAuth("users"))
		return e.Next()
	})
}

type inviteInput struct {
	Email string `json:"email"`
}

// inviteHandler: the owner of a (non-inbox) project shares it with another
// account, by e-mail. The new member files it in their default space.
func inviteHandler(e *core.RequestEvent) error {
	var in inviteInput
	if err := e.BindBody(&in); err != nil {
		return e.BadRequestError("Corps de requête invalide.", err)
	}
	project, err := e.App.FindRecordById("projects", e.Request.PathValue("id"))
	if err != nil || project.GetString("deleted_at") != "" {
		return e.NotFoundError("", nil)
	}
	if project.GetString("owner_id") != e.Auth.Id {
		// Members see the project but cannot share it; others do not see it.
		if _, err := findMember(e.App, project.Id, e.Auth.Id); err != nil {
			return e.NotFoundError("", nil)
		}
		return e.ForbiddenError("Seul le propriétaire partage le projet.", nil)
	}
	if project.GetBool("is_inbox") {
		return e.BadRequestError("La boîte de réception ne se partage pas.", nil)
	}
	email := strings.ToLower(strings.TrimSpace(in.Email))
	invitee, err := e.App.FindAuthRecordByEmail("users", email)
	if err != nil || invitee.Id == e.Auth.Id {
		return e.BadRequestError(InviteRefused, nil)
	}
	if _, err := findMember(e.App, project.Id, invitee.Id); err == nil {
		return e.BadRequestError(InviteRefused, nil)
	}
	if err := saveMember(e.App, project.Id, invitee.Id, "", "member"); err != nil {
		return e.BadRequestError(InviteRefused, err)
	}
	return e.JSON(http.StatusOK, map[string]any{
		"user_id": invitee.Id, "name": invitee.GetString("name"), "email": invitee.Email(),
	})
}
