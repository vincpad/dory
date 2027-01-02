package display

import (
	"bytes"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"io"
	"net/http"
	"sort"
	"strings"
	"time"

	"github.com/pocketbase/dbx"
	"github.com/pocketbase/pocketbase/core"

	"github.com/todo-kickoff/server/clock"
	"github.com/todo-kickoff/server/domain"
	"github.com/todo-kickoff/server/order"
	"github.com/todo-kickoff/server/parse"
)

// Service wires the display routes.
type Service struct {
	Clock clock.Clock
	Parse *parse.Service
}

const (
	upcomingDays = 7
	maxListed    = 60
	// 60 s of 16 kHz mono 16-bit PCM is ~1.9 MB; leave room for 24 kHz.
	maxAudioBytes = 4 << 20
	maxNewTasks   = 20
)

// Register adds the pairing and device routes.
func (s *Service) Register(app core.App) {
	app.OnServe().BindFunc(func(se *core.ServeEvent) error {
		s.registerPairing(se)
		g := se.Router.Group("/api/display")
		// Pairing routes (above) are outside the group: public.
		g.BindFunc(s.requireDisplay)
		g.GET("/today", s.today)
		g.POST("/tasks/{id}/complete", s.complete)
		g.PATCH("/tasks/{id}", s.patch)
		g.POST("/tasks", s.create)
		g.POST("/voice", s.voice)
		g.GET("/firmware", s.firmware)
		g.GET("/firmware/farouk.bin", s.firmwareBinary)
		// Boards still on a firmware from before the rename ask for this one.
		g.GET("/firmware/dory.bin", s.firmwareBinary)
		return se.Next()
	})
}

func (s *Service) location(e *core.RequestEvent, tz string) *time.Location {
	if tz == "" {
		tz = clock.DefaultTimezone
	}
	loc, err := time.LoadLocation(tz)
	if err != nil {
		loc, _ = time.LoadLocation(clock.DefaultTimezone)
	}
	return loc
}

// Task is a compact task line for the device.
type Task struct {
	ID        string `json:"id"`
	Title     string `json:"title"`
	DueDate   string `json:"due_date"`
	DueTime   string `json:"due_time,omitempty"`
	Priority  int    `json:"priority"`
	Project   string `json:"project"`
	Parent    string `json:"parent,omitempty"`
	Recurring bool   `json:"recurring,omitempty"`
}

// Today is the response of GET /api/display/today.
type Today struct {
	Date     string           `json:"date"`
	Timezone string           `json:"timezone"`
	Spaces   []parse.SpaceRef `json:"spaces"`
	// Projects names the projects of dictated drafts (they carry an id).
	Projects []parse.ProjectRef `json:"projects"`
	Overdue  []Task             `json:"overdue"`
	Today    []Task             `json:"today"`
	Upcoming []Task             `json:"upcoming"`
}

// GET /api/display/today?space=&tz=: open dated tasks, overdue, today and the
// next days, in the user's projects (optionally one space). ETag: the device
// skips the redraw when nothing changed.
func (s *Service) today(e *core.RequestEvent) error {
	q := e.Request.URL.Query()
	loc := s.location(e, q.Get("tz"))
	now := s.Clock.Now().In(loc)
	today := now.Format(time.DateOnly)
	until := now.AddDate(0, 0, upcomingDays).Format(time.DateOnly)

	userCtx, err := parse.BuildContext(e.App, e.Auth.Id)
	if err != nil {
		return e.InternalServerError("", err)
	}
	space := q.Get("space")
	projects := map[string]string{} // id -> name, projects in scope
	for _, p := range userCtx.Projects {
		if space == "" || p.SpaceID == space {
			projects[p.ID] = p.Name
		}
	}

	records, err := e.App.FindRecordsByFilter("tasks",
		"status = 'open' && deleted_at = '' && due_date != '' && due_date <= {:until} && "+
			"project_id.project_members_via_project_id.user_id ?= {:u}",
		"due_date,due_time,priority,position", 500, 0,
		dbx.Params{"until": until, "u": e.Auth.Id})
	if err != nil {
		return e.InternalServerError("", err)
	}
	titles := map[string]string{}
	var parents []string
	for _, r := range records {
		if p := r.GetString("parent_id"); p != "" {
			parents = append(parents, p)
		}
	}
	if len(parents) > 0 {
		recs, err := e.App.FindRecordsByIds("tasks", parents)
		if err != nil {
			return e.InternalServerError("", err)
		}
		for _, p := range recs {
			titles[p.Id] = p.GetString("title")
		}
	}

	out := Today{Date: today, Timezone: loc.String(), Spaces: userCtx.Spaces, Projects: userCtx.Projects,
		Overdue: []Task{}, Today: []Task{}, Upcoming: []Task{}}
	if out.Projects == nil {
		out.Projects = []parse.ProjectRef{}
	}
	if out.Spaces == nil {
		out.Spaces = []parse.SpaceRef{}
	}
	listed := 0
	for _, r := range records {
		name, ok := projects[r.GetString("project_id")]
		if !ok || listed >= maxListed {
			continue
		}
		t := Task{
			ID: r.Id, Title: r.GetString("title"), DueDate: r.GetString("due_date"), DueTime: r.GetString("due_time"),
			Priority: r.GetInt("priority"), Project: name, Parent: titles[r.GetString("parent_id")],
			Recurring: r.GetString("rrule") != "",
		}
		switch {
		case t.DueDate < today:
			out.Overdue = append(out.Overdue, t)
		case t.DueDate == today:
			out.Today = append(out.Today, t)
		default:
			out.Upcoming = append(out.Upcoming, t)
		}
		listed++
	}
	// Today: timed tasks in time order first, then by priority.
	sort.SliceStable(out.Today, func(i, j int) bool {
		a, b := out.Today[i], out.Today[j]
		if (a.DueTime == "") != (b.DueTime == "") {
			return a.DueTime != ""
		}
		if a.DueTime != b.DueTime {
			return a.DueTime < b.DueTime
		}
		return a.Priority < b.Priority
	})

	body, err := json.Marshal(out)
	if err != nil {
		return e.InternalServerError("", err)
	}
	sum := sha256.Sum256(body)
	etag := `"` + hex.EncodeToString(sum[:8]) + `"`
	e.Response.Header().Set("ETag", etag)
	if e.Request.Header.Get("If-None-Match") == etag {
		return e.NoContent(http.StatusNotModified)
	}
	return e.Blob(http.StatusOK, "application/json", body)
}

// task loads a live task the user may update (404 otherwise, like the app).
func (s *Service) task(e *core.RequestEvent) (*core.Record, error) {
	task, err := e.App.FindRecordById("tasks", e.Request.PathValue("id"))
	if err != nil || task.GetString("deleted_at") != "" {
		return nil, e.NotFoundError("", nil)
	}
	info, err := e.RequestInfo()
	if err != nil {
		return nil, e.InternalServerError("", err)
	}
	if ok, _ := e.App.CanAccessRecord(task, info, task.Collection().UpdateRule); !ok {
		return nil, e.NotFoundError("", nil)
	}
	return task, nil
}

// POST /api/display/tasks/{id}/complete {occurrence_date}: same as the app.
func (s *Service) complete(e *core.RequestEvent) error {
	var in struct {
		OccurrenceDate string `json:"occurrence_date"`
	}
	_ = e.BindBody(&in)
	if in.OccurrenceDate != "" {
		if _, err := time.Parse(time.DateOnly, in.OccurrenceDate); err != nil {
			return e.BadRequestError("occurrence_date invalide.", err)
		}
	}
	task, err := s.task(e)
	if err != nil {
		return err
	}
	resp, err := domain.CompleteTask(e.App, s.Clock, task, e.Auth.Id, in.OccurrenceDate, "")
	if err != nil {
		return e.BadRequestError("Complétion impossible.", err)
	}
	return e.JSON(http.StatusOK, map[string]any{
		"id": task.Id, "duplicate": resp.Duplicate, "advanced": resp.Advanced, "done": resp.Done,
		"due_date": resp.Task.GetString("due_date"),
	})
}

type patchInput struct {
	DueDate  *string `json:"due_date"`
	Priority *int    `json:"priority"`
	// Delete moves the task (and its subtasks) to the trash.
	Delete bool `json:"delete"`
}

// PATCH /api/display/tasks/{id}: postpone, change the priority or trash.
func (s *Service) patch(e *core.RequestEvent) error {
	var in patchInput
	if err := e.BindBody(&in); err != nil {
		return e.BadRequestError("Corps de requête invalide.", err)
	}
	task, err := s.task(e)
	if err != nil {
		return err
	}
	if in.Delete {
		stamp := s.Clock.Now()
		err := e.App.RunInTransaction(func(tx core.App) error {
			children, err := tx.FindRecordsByFilter("tasks", "parent_id = {:p} && deleted_at = ''", "", 0, 0,
				dbx.Params{"p": task.Id})
			if err != nil {
				return err
			}
			for _, r := range append(children, task) {
				r.Set("deleted_at", stamp)
				if err := tx.Save(r); err != nil {
					return err
				}
			}
			return nil
		})
		if err != nil {
			return e.BadRequestError("Suppression impossible.", err)
		}
		return e.JSON(http.StatusOK, map[string]any{"id": task.Id, "deleted": true})
	}
	if in.DueDate != nil {
		if _, err := time.Parse(time.DateOnly, *in.DueDate); err != nil {
			return e.BadRequestError("Date invalide.", err)
		}
		task.Set("due_date", *in.DueDate)
	}
	if in.Priority != nil {
		if *in.Priority < 1 || *in.Priority > 4 {
			return e.BadRequestError("Priorité entre 1 et 4.", nil)
		}
		task.Set("priority", *in.Priority)
	}
	if err := e.App.Save(task); err != nil {
		return e.BadRequestError("Modification impossible.", err)
	}
	return e.JSON(http.StatusOK, map[string]any{
		"id": task.Id, "due_date": task.GetString("due_date"), "priority": task.GetInt("priority"),
	})
}

// POST /api/display/voice (multipart "audio" WAV, "timezone", "now"):
// transcription and tasks to confirm on the device; nothing is created.
func (s *Service) voice(e *core.RequestEvent) error {
	e.Request.Body = http.MaxBytesReader(e.Response, e.Request.Body, maxAudioBytes+64<<10)
	file, header, err := e.Request.FormFile("audio")
	if err != nil {
		return e.BadRequestError("Fichier audio manquant.", err)
	}
	defer file.Close()
	audio, err := io.ReadAll(io.LimitReader(file, maxAudioBytes+1))
	if err != nil {
		return e.BadRequestError("Lecture de l'audio impossible.", err)
	}
	if len(audio) == 0 || len(audio) > maxAudioBytes {
		return e.BadRequestError("Audio vide ou trop long (60 s au plus).", nil)
	}
	if !bytes.HasPrefix(audio, []byte("RIFF")) {
		return e.BadRequestError("Format attendu : WAV.", nil)
	}
	mime := header.Header.Get("Content-Type")
	if mime == "" || mime == "application/octet-stream" {
		mime = "audio/wav"
	}
	loc := s.location(e, e.Request.FormValue("timezone"))
	now := s.Clock.Now()
	if v := e.Request.FormValue("now"); v != "" {
		if t, err := time.Parse(time.RFC3339, v); err == nil {
			now = t
		}
	}
	userCtx, err := parse.BuildContext(e.App, e.Auth.Id)
	if err != nil {
		return e.InternalServerError("", err)
	}
	resp := s.Parse.RunAudio(e.Request.Context(), parse.Request{
		Audio: audio, AudioMime: mime, Now: now, Location: loc, Context: userCtx,
	})
	if resp.Error != "" {
		e.App.Logger().Warn("display voice fallback", "provider", resp.Provider, "error", resp.Error, "detail", resp.Detail)
	}
	return e.JSON(http.StatusOK, resp)
}

type createInput struct {
	Tasks      []parse.Draft `json:"tasks"`
	Timezone   string        `json:"timezone"`
	Transcript string        `json:"transcript"`
}

// POST /api/display/tasks {tasks: [draft], timezone, transcript}: creates the
// tasks kept on the device, at the end of their project. Drafts come back
// from the device, so projects and labels are checked again.
func (s *Service) create(e *core.RequestEvent) error {
	var in createInput
	if err := e.BindBody(&in); err != nil {
		return e.BadRequestError("Corps de requête invalide.", err)
	}
	if len(in.Tasks) == 0 || len(in.Tasks) > maxNewTasks {
		return e.BadRequestError("Entre 1 et 20 tâches.", nil)
	}
	loc := s.location(e, in.Timezone)
	userCtx, err := parse.BuildContext(e.App, e.Auth.Id)
	if err != nil {
		return e.InternalServerError("", err)
	}
	projects := map[string]bool{}
	for _, p := range userCtx.Projects {
		projects[p.ID] = true
	}
	labels := map[string]bool{}
	for _, l := range userCtx.Labels {
		labels[l.ID] = true
	}
	for i := range in.Tasks {
		d := &in.Tasks[i]
		d.Title = strings.TrimSpace(d.Title)
		if d.Title == "" || !projects[d.ProjectID] {
			return e.BadRequestError("Tâche sans titre ou projet inaccessible.", nil)
		}
		kept := d.Labels[:0]
		for _, l := range d.Labels {
			if labels[l.ID] {
				kept = append(kept, l)
			}
		}
		d.Labels = kept
	}

	col, err := e.App.FindCachedCollectionByNameOrId("tasks")
	if err != nil {
		return e.InternalServerError("", err)
	}
	raw := strings.TrimSpace(in.Transcript)
	if len([]rune(raw)) > 2000 {
		raw = string([]rune(raw)[:2000])
	}
	var ids []string
	for i := range in.Tasks {
		d := &in.Tasks[i]
		positions, err := siblingPositions(e.App, d.ProjectID)
		if err != nil {
			return e.InternalServerError("", err)
		}
		pos, err := order.KeyAfterLast(positions)
		if err != nil {
			return e.InternalServerError("", err)
		}
		r := core.NewRecord(col)
		r.Set("project_id", d.ProjectID)
		r.Set("timezone", loc.String())
		r.Set("position", pos)
		r.Set("raw_input", raw)
		if err := parse.ApplyDraft(e.App, r, e.Auth.Id, d); err != nil {
			return e.BadRequestError("Création impossible.", err)
		}
		ids = append(ids, r.Id)
	}
	return e.JSON(http.StatusOK, map[string]any{"created": ids})
}

// siblingPositions lists the positions of a project's top-level tasks.
func siblingPositions(app core.App, projectID string) ([]string, error) {
	var rows []struct {
		Position string `db:"position"`
	}
	err := app.DB().NewQuery("SELECT position FROM tasks WHERE project_id = {:p} AND parent_id = ''").
		Bind(dbx.Params{"p": projectID}).All(&rows)
	out := make([]string, len(rows))
	for i, r := range rows {
		out[i] = r.Position
	}
	return out, err
}
