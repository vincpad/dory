package parse

import (
	"context"
	"errors"
	"fmt"
	"net/http"
	"os"
	"strings"
	"time"

	"github.com/pocketbase/dbx"
	"github.com/pocketbase/pocketbase/apis"
	"github.com/pocketbase/pocketbase/core"

	"github.com/todo-kickoff/server/clock"
)

const (
	maxInput = 2000
	// Tasks retried per scheduler run, to spare the provider quota.
	retryBatch = 10
)

// Service wires a provider into the application.
type Service struct {
	Provider LlmProvider
	Clock    clock.Clock
}

// Register adds POST /api/parse and the `to_parse` retry job.
func (s *Service) Register(app core.App) {
	app.OnServe().BindFunc(func(e *core.ServeEvent) error {
		e.Router.POST("/api/parse", s.handle).Bind(apis.RequireAuth("users"))
		return e.Next()
	})
	schedule := os.Getenv("PARSE_RETRY_SCHEDULE")
	if schedule == "" {
		schedule = "*/5 * * * *"
	}
	app.Cron().MustAdd("parse_retry", schedule, func() {
		if n, err := s.RetryPending(app); err != nil {
			app.Logger().Warn("parse retry", "error", err, "parsed", n)
		} else if n > 0 {
			app.Logger().Info("parse retry", "parsed", n)
		}
	})
}

type parseInput struct {
	Text     string `json:"text"`
	Now      string `json:"now"`
	Timezone string `json:"timezone"`
	// Every task of a dictation (voice session) instead of one.
	Multiple bool `json:"multiple"`
}

// maxTasks bounds a multi-task answer.
const maxTasks = 20

func (s *Service) handle(e *core.RequestEvent) error {
	var in parseInput
	if err := e.BindBody(&in); err != nil {
		return e.BadRequestError("Corps de requête invalide.", err)
	}
	in.Text = strings.TrimSpace(in.Text)
	if in.Text == "" || len([]rune(in.Text)) > maxInput {
		return e.BadRequestError(fmt.Sprintf("Le texte doit faire entre 1 et %d caractères.", maxInput), nil)
	}
	if in.Timezone == "" {
		in.Timezone = clock.DefaultTimezone
	}
	loc, err := time.LoadLocation(in.Timezone)
	if err != nil {
		return e.BadRequestError("Fuseau horaire inconnu.", err)
	}
	now := s.Clock.Now()
	if in.Now != "" {
		if now, err = parseNow(in.Now, loc); err != nil {
			return e.BadRequestError("Champ now invalide (RFC 3339 attendu).", err)
		}
	}

	userCtx, err := BuildContext(e.App, e.Auth.Id)
	if err != nil {
		return e.InternalServerError("", err)
	}
	req := Request{Text: in.Text, Now: now, Location: loc, Context: userCtx}
	if in.Multiple {
		many := s.RunMany(e.Request.Context(), req)
		if many.Error != "" {
			e.App.Logger().Warn("parse fallback", "provider", many.Provider, "error", many.Error, "detail", many.Detail)
		}
		return e.JSON(http.StatusOK, many)
	}
	resp := s.Run(e.Request.Context(), req)
	if resp.Error != "" {
		e.App.Logger().Warn("parse fallback", "provider", resp.Provider, "error", resp.Error, "detail", resp.Detail)
	}
	return e.JSON(http.StatusOK, resp)
}

// Run calls the provider and validates its output. Provider failures yield a
// `to_parse` response rather than an error.
func (s *Service) Run(ctx context.Context, req Request) Response {
	ctx, cancel := context.WithTimeout(ctx, Timeout)
	defer cancel()
	resp := Response{Provider: s.Provider.Name(), Warnings: []string{}}
	res, err := s.Provider.Parse(ctx, req)
	if err != nil {
		resp.Status = "to_parse"
		resp.Error = "unavailable"
		resp.Detail = err.Error()
		if errors.Is(err, ErrQuota) {
			resp.Error = "quota"
		}
		return resp
	}
	resp.Status = "ok"
	resp.Raw = res
	resp.Draft, resp.Warnings = Validate(res, req)
	return resp
}

// RunMany extracts every task of a dictation. On provider failure the client
// saves the raw text as one to_parse task.
func (s *Service) RunMany(ctx context.Context, req Request) ManyResponse {
	ctx, cancel := context.WithTimeout(ctx, Timeout)
	defer cancel()
	req.Multiple = true
	resp := ManyResponse{Provider: s.Provider.Name(), Items: []Item{}}
	results, err := s.Provider.ParseMany(ctx, req)
	if err != nil {
		resp.Status = "to_parse"
		resp.Error = "unavailable"
		resp.Detail = err.Error()
		if errors.Is(err, ErrQuota) {
			resp.Error = "quota"
		}
		return resp
	}
	resp.Status = "ok"
	for i, res := range results {
		if i >= maxTasks || res == nil {
			break
		}
		draft, warnings := Validate(res, req)
		resp.Items = append(resp.Items, Item{Draft: draft, Warnings: warnings, Raw: res})
	}
	return resp
}

// RunAudio transcribes and parses a recording. On provider failure the
// response says so ("to_parse"): the device keeps the audio and retries.
func (s *Service) RunAudio(ctx context.Context, req Request) AudioResponse {
	ctx, cancel := context.WithTimeout(ctx, AudioTimeout)
	defer cancel()
	req.Multiple = true
	resp := AudioResponse{Provider: s.Provider.Name(), Items: []Item{}}
	out, err := s.Provider.ParseAudio(ctx, req)
	if err != nil {
		resp.Status = "to_parse"
		resp.Error = "unavailable"
		resp.Detail = err.Error()
		if errors.Is(err, ErrQuota) {
			resp.Error = "quota"
		}
		return resp
	}
	resp.Status = "ok"
	resp.Transcript = strings.TrimSpace(out.Transcript)
	for i, res := range out.Tasks {
		if i >= maxTasks || res == nil {
			break
		}
		draft, warnings := Validate(res, req)
		resp.Items = append(resp.Items, Item{Draft: draft, Warnings: warnings, Raw: res})
	}
	return resp
}

// parseNow accepts RFC 3339, or a local "2006-01-02T15:04:05" in loc.
func parseNow(s string, loc *time.Location) (time.Time, error) {
	if t, err := time.Parse(time.RFC3339, s); err == nil {
		return t, nil
	}
	return time.ParseInLocation("2006-01-02T15:04:05", s, loc)
}

// BuildContext lists the spaces, projects and labels of a user.
func BuildContext(app core.App, userID string) (UserContext, error) {
	var ctx UserContext
	spaces, err := app.FindRecordsByFilter("spaces", "user_id = {:u} && deleted_at = ''", "position", 0, 0, dbx.Params{"u": userID})
	if err != nil {
		return ctx, err
	}
	for _, r := range spaces {
		ctx.Spaces = append(ctx.Spaces, SpaceRef{ID: r.Id, Name: r.GetString("name")})
	}
	members, err := app.FindRecordsByFilter("project_members",
		"user_id = {:u} && deleted_at = '' && project_id.deleted_at = '' && project_id.archived = false",
		"position", 0, 0, dbx.Params{"u": userID})
	if err != nil {
		return ctx, err
	}
	if errs := app.ExpandRecords(members, []string{"project_id"}, nil); len(errs) > 0 {
		return ctx, fmt.Errorf("expand projects: %v", errs)
	}
	for _, m := range members {
		p := m.ExpandedOne("project_id")
		if p == nil {
			continue
		}
		ctx.Projects = append(ctx.Projects, ProjectRef{
			ID: p.Id, Name: p.GetString("name"), SpaceID: m.GetString("space_id"), IsInbox: p.GetBool("is_inbox"),
		})
	}
	labels, err := app.FindRecordsByFilter("labels", "user_id = {:u} && deleted_at = ''", "name", 0, 0, dbx.Params{"u": userID})
	if err != nil {
		return ctx, err
	}
	for _, r := range labels {
		ctx.Labels = append(ctx.Labels, LabelRef{ID: r.Id, Name: r.GetString("name")})
	}
	if settings, err := app.FindFirstRecordByData("settings", "user_id", userID); err == nil {
		ctx.DefaultSpaceID = settings.GetString("default_space_id")
		if settings.GetBool("default_reminder_enabled") {
			offset := -settings.GetInt("default_reminder_minutes")
			ctx.DefaultReminder = &offset
		}
	}
	return ctx, nil
}

// RetryPending parses `to_parse` tasks again (oldest first). It stops at the
// first quota error. Relative dates are resolved against the task's creation
// time, so "demain" keeps its meaning.
func (s *Service) RetryPending(app core.App) (int, error) {
	pending, err := app.FindRecordsByFilter("tasks", "status = 'to_parse' && deleted_at = ''", "created_at", retryBatch, 0)
	if err != nil {
		return 0, err
	}
	parsed := 0
	for _, task := range pending {
		project, err := app.FindRecordById("projects", task.GetString("project_id"))
		if err != nil {
			continue
		}
		userID := project.GetString("owner_id")
		userCtx, err := BuildContext(app, userID)
		if err != nil {
			return parsed, err
		}
		loc, err := time.LoadLocation(task.GetString("timezone"))
		if err != nil {
			loc, _ = time.LoadLocation(clock.DefaultTimezone)
		}
		text := task.GetString("raw_input")
		if text == "" {
			text = task.GetString("title")
		}
		resp := s.Run(context.Background(), Request{
			Text: text, Now: task.GetDateTime("created_at").Time(), Location: loc, Context: userCtx,
		})
		if resp.Status != "ok" {
			if resp.Error == "quota" {
				return parsed, ErrQuota
			}
			app.Logger().Warn("parse retry failed", "task", task.Id, "detail", resp.Detail)
			continue
		}
		if err := ApplyDraft(app, task, userID, resp.Draft); err != nil {
			return parsed, err
		}
		parsed++
	}
	return parsed, nil
}

// ApplyDraft fills a `to_parse` task from a draft, in one transaction: fields,
// subtasks, the user's reminders and labels. The task becomes `open`.
func ApplyDraft(app core.App, task *core.Record, userID string, d *Draft) error {
	return app.RunInTransaction(func(tx core.App) error {
		task.Set("title", d.Title)
		task.Set("due_date", d.DueDate)
		task.Set("due_time", d.DueTime)
		task.Set("priority", d.Priority)
		task.Set("rrule", d.RRule)
		if d.RecurrenceMode != "" {
			task.Set("recurrence_mode", d.RecurrenceMode)
		}
		if d.ProjectID != "" {
			task.Set("project_id", d.ProjectID)
		}
		task.Set("status", "open")
		if err := tx.Save(task); err != nil {
			return err
		}

		tasks, err := tx.FindCachedCollectionByNameOrId("tasks")
		if err != nil {
			return err
		}
		for i, sub := range d.Subtasks {
			r := core.NewRecord(tasks)
			r.Set("project_id", task.GetString("project_id"))
			r.Set("parent_id", task.Id)
			r.Set("title", sub.Title)
			r.Set("due_date", sub.DueDate)
			r.Set("timezone", task.GetString("timezone"))
			r.Set("position", subtaskKey(i))
			if err := tx.Save(r); err != nil {
				return err
			}
		}

		reminders, err := tx.FindCachedCollectionByNameOrId("reminders")
		if err != nil {
			return err
		}
		for _, rem := range d.Reminders {
			r := core.NewRecord(reminders)
			r.Set("task_id", task.Id)
			r.Set("user_id", userID)
			r.Set("type", "offset")
			r.Set("offset_minutes", rem.OffsetMinutes)
			if err := tx.Save(r); err != nil {
				return err
			}
		}

		taskLabels, err := tx.FindCachedCollectionByNameOrId("task_labels")
		if err != nil {
			return err
		}
		for _, l := range d.Labels {
			r := core.NewRecord(taskLabels)
			r.Set("task_id", task.Id)
			r.Set("label_id", l.ID)
			r.Set("user_id", userID)
			if err := tx.Save(r); err != nil {
				return err
			}
		}
		return nil
	})
}

// subtaskKey returns valid fractional index keys "a0".."az" for new subtasks.
func subtaskKey(i int) string {
	const digits = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz"
	return "a" + string(digits[i%len(digits)])
}
