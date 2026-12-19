// Package seed creates development data: two users, a shared project and a
// dozen varied tasks (recurring, subtasks, overdue). It is idempotent: if the
// first seeded user already exists, nothing is written.
package seed

import (
	"fmt"
	"io"
	"time"

	"github.com/pocketbase/dbx"
	"github.com/pocketbase/pocketbase/core"

	"github.com/todo-kickoff/server/clock"
	"github.com/todo-kickoff/server/domain"
)

// DefaultPassword is the password of the seeded users (dev only).
const DefaultPassword = "password123"

// Seeded accounts.
const (
	AliceEmail = "alice@example.com"
	BobEmail   = "bob@example.com"
)

// Run seeds app. now anchors relative due dates (overdue, today, tomorrow…).
func Run(app core.App, now time.Time, password string, out io.Writer) error {
	if _, err := app.FindAuthRecordByEmail("users", AliceEmail); err == nil {
		fmt.Fprintln(out, "seed: already done, nothing to do")
		return nil
	}
	loc, err := time.LoadLocation(clock.DefaultTimezone)
	if err != nil {
		return err
	}
	today := now.In(loc)

	return app.RunInTransaction(func(tx core.App) error {
		s := &seeder{app: tx, today: today}
		alice := s.user(AliceEmail, "Alice", password)
		bob := s.user(BobEmail, "Bob", password)

		aliceSpaces := s.spaces(alice)
		bobSpaces := s.spaces(bob)
		alicePro, alicePerso := aliceSpaces[domain.SpaceProName], aliceSpaces[domain.SpacePersoName]

		// Shared project, filed in each user's Perso space.
		home := s.project(alice, "Maison", "#f59e0b", "a1")
		s.member(home, bob, bobSpaces[domain.SpacePersoName])

		// Alice's work project, moved to her Pro space.
		client := s.project(alice, "Client Durand", "#7c3aed", "a1")
		s.fileIn(client, alice, alicePro)

		rent := s.task(home, task{title: "Payer le loyer", priority: 1, due: s.nextMonthDay(1),
			rrule: "FREQ=MONTHLY;BYMONTHDAY=1", catchUp: true})
		s.task(home, task{title: "Sortir les poubelles", due: s.nextWeekday(time.Tuesday), time: "20:00",
			rrule: "FREQ=WEEKLY;BYDAY=TU", assignee: bob})
		leak := s.task(home, task{title: "Réparer la fuite sous l'évier", priority: 2, due: s.days(-3)})
		shopping := s.task(home, task{title: "Courses du week-end", due: s.nextWeekday(time.Saturday)})
		s.task(home, task{title: "Lait", parent: shopping})
		s.task(home, task{title: "Pain", parent: shopping, done: true})
		s.task(home, task{title: "Fruits", parent: shopping, assignee: bob})
		s.task(home, task{title: "Arroser les plantes", due: s.days(1),
			rrule: "FREQ=DAILY;INTERVAL=3", mode: "after_completion"})

		quote := s.task(client, task{title: "Envoyer le devis", priority: 1, due: s.days(0), time: "14:00"})
		meeting := s.task(client, task{title: "Préparer la réunion de lancement", due: s.days(1), time: "10:00"})
		s.task(client, task{title: "Ordre du jour", parent: meeting})
		s.task(client, task{title: "Slides", parent: meeting, due: s.days(0)})

		s.task(s.inbox(alice, alicePro), task{title: "Appeler le comptable", due: s.days(-1), time: "09:30", priority: 2})
		compta := s.task(s.inbox(alice, alicePerso), task{title: "Compta mensuelle", due: s.nextMonthWeekday(),
			rrule: "FREQ=MONTHLY;BYDAY=1MO"})
		s.task(s.inbox(alice, alicePerso), task{title: "Relevés bancaires", parent: compta})
		s.task(s.inbox(alice, alicePerso), task{title: "Factures", parent: compta})
		s.task(s.inbox(alice, alicePerso), task{title: "rappeler maman dimanche", status: "to_parse",
			raw: "rappeler maman dimanche"})
		s.task(s.inbox(bob, bobSpaces[domain.SpacePersoName]), task{title: "Réviser le vélo", due: s.days(5)})

		urgent := s.save("labels", map[string]any{"user_id": alice.Id, "name": "urgent", "color": "#dc2626"})
		s.save("task_labels", map[string]any{"task_id": leak.Id, "label_id": urgent.Id, "user_id": alice.Id})
		s.save("reminders", map[string]any{"task_id": quote.Id, "user_id": alice.Id, "type": "offset", "offset_minutes": -15})
		s.save("completions", map[string]any{"task_id": rent.Id, "occurrence_date": s.monthDay(0, 1),
			"completed_at": today, "completed_by": alice.Id})

		if s.err != nil {
			return s.err
		}
		fmt.Fprintf(out, "seed: created %s and %s (password %q), %d tasks\n", AliceEmail, BobEmail, password, s.tasks)
		return nil
	})
}

type task struct {
	title, time, rrule, mode, status, raw string
	due                                   string
	priority                              int
	parent                                *core.Record
	assignee                              *core.Record
	catchUp, done                         bool
}

// seeder accumulates the first error so the scenario reads linearly.
type seeder struct {
	app   core.App
	today time.Time
	err   error
	pos   int
	tasks int
}

func (s *seeder) save(collection string, data map[string]any) *core.Record {
	if s.err != nil {
		return &core.Record{}
	}
	c, err := s.app.FindCachedCollectionByNameOrId(collection)
	if err != nil {
		s.err = err
		return &core.Record{}
	}
	r := core.NewRecord(c)
	for k, v := range data {
		r.Set(k, v)
	}
	if err := s.app.Save(r); err != nil {
		s.err = fmt.Errorf("seed %s %v: %w", collection, data, err)
	}
	return r
}

func (s *seeder) user(email, name, password string) *core.Record {
	if s.err != nil {
		return &core.Record{}
	}
	c, err := s.app.FindCachedCollectionByNameOrId("users")
	if err != nil {
		s.err = err
		return &core.Record{}
	}
	u := core.NewRecord(c)
	u.SetEmail(email)
	u.SetPassword(password)
	u.SetVerified(true)
	u.Set("name", name)
	if err := s.app.Save(u); err != nil {
		s.err = fmt.Errorf("seed user %s: %w", email, err)
	}
	return u
}

// spaces returns the user's spaces (created by the signup hook) by name.
func (s *seeder) spaces(user *core.Record) map[string]*core.Record {
	out := map[string]*core.Record{}
	if s.err != nil {
		return out
	}
	recs, err := s.app.FindRecordsByFilter("spaces", "user_id = {:u}", "position", 0, 0, dbx.Params{"u": user.Id})
	if err != nil {
		s.err = err
		return out
	}
	for _, r := range recs {
		out[r.GetString("name")] = r
	}
	return out
}

func (s *seeder) inbox(user, space *core.Record) *core.Record {
	if s.err != nil {
		return &core.Record{}
	}
	m, err := s.app.FindFirstRecordByFilter("project_members",
		"user_id = {:u} && space_id = {:s} && project_id.is_inbox = true",
		dbx.Params{"u": user.Id, "s": space.Id})
	if err != nil {
		s.err = fmt.Errorf("seed inbox: %w", err)
		return &core.Record{}
	}
	p, err := s.app.FindRecordById("projects", m.GetString("project_id"))
	if err != nil {
		s.err = err
		return &core.Record{}
	}
	return p
}

func (s *seeder) project(owner *core.Record, name, color, position string) *core.Record {
	return s.save("projects", map[string]any{"owner_id": owner.Id, "name": name, "color": color, "position": position})
}

func (s *seeder) member(project, user, space *core.Record) {
	s.save("project_members", map[string]any{
		"project_id": project.Id, "user_id": user.Id, "space_id": space.Id, "role": "member", "position": "a1",
	})
}

// fileIn moves the user's membership of project to space.
func (s *seeder) fileIn(project, user, space *core.Record) {
	if s.err != nil {
		return
	}
	m, err := s.app.FindFirstRecordByFilter("project_members", "project_id = {:p} && user_id = {:u}",
		dbx.Params{"p": project.Id, "u": user.Id})
	if err != nil {
		s.err = err
		return
	}
	m.Set("space_id", space.Id)
	if err := s.app.Save(m); err != nil {
		s.err = err
	}
}

func (s *seeder) task(project *core.Record, t task) *core.Record {
	s.pos++
	s.tasks++
	data := map[string]any{
		"project_id": project.Id,
		"title":      t.title,
		"priority":   t.priority,
		"due_date":   t.due,
		"due_time":   t.time,
		"rrule":      t.rrule,
		"catch_up":   t.catchUp,
		"raw_input":  t.raw,
		"position":   positionKey(s.pos),
		"status":     t.status,
	}
	if t.mode != "" {
		data["recurrence_mode"] = t.mode
	}
	if t.parent != nil {
		data["parent_id"] = t.parent.Id
	}
	if t.assignee != nil {
		data["assignee_id"] = t.assignee.Id
	}
	if t.done {
		data["status"] = "done"
		data["completed_at"] = s.today
	}
	return s.save("tasks", data)
}

// positionKey returns the i-th fractional index key of a list ("a0".."a9",
// "aA".."az"): valid keys for the web and Android ordering (base-62 digits).
func positionKey(i int) string {
	const digits = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz"
	if i < 0 || i >= len(digits) {
		panic("seed: too many positions")
	}
	return "a" + string(digits[i])
}

// Date helpers, in local calendar days.

func (s *seeder) days(n int) string { return s.today.AddDate(0, 0, n).Format(time.DateOnly) }

func (s *seeder) nextWeekday(wd time.Weekday) string {
	d := (int(wd) - int(s.today.Weekday()) + 7) % 7
	if d == 0 {
		d = 7
	}
	return s.days(d)
}

// monthDay returns day `day` of the month `offset` months from today.
func (s *seeder) monthDay(offset, day int) string {
	y, m, _ := s.today.Date()
	return time.Date(y, m+time.Month(offset), day, 0, 0, 0, 0, s.today.Location()).Format(time.DateOnly)
}

func (s *seeder) nextMonthDay(day int) string { return s.monthDay(1, day) }

// nextMonthWeekday returns the first Monday of next month.
func (s *seeder) nextMonthWeekday() string {
	y, m, _ := s.today.Date()
	d := time.Date(y, m+1, 1, 0, 0, 0, 0, s.today.Location())
	for d.Weekday() != time.Monday {
		d = d.AddDate(0, 0, 1)
	}
	return d.Format(time.DateOnly)
}
