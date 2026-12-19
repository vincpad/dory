package notify

import (
	"fmt"
	"time"

	"github.com/pocketbase/dbx"
	"github.com/pocketbase/pocketbase/core"

	"github.com/todo-kickoff/server/clock"
)

const (
	// A reminder whose time passed less than this ago is still sent (server
	// restart, slow cron); older ones are skipped rather than sent late.
	catchUpWindow = 15 * time.Minute
	// Due time assumed for a date-only task.
	defaultReminderTime = "09:00"
	// notification_log entries older than this are deleted.
	logRetention = 30 * 24 * time.Hour
)

// Scheduler sends due reminders; run it every minute.
type Scheduler struct {
	App        core.App
	Clock      clock.Clock
	Dispatcher *Dispatcher
}

// FireTime is when a reminder rings: an absolute instant, or the task's due
// date and time (09:00 for a date-only task) in its timezone plus the offset.
// Computing in the task's timezone keeps "15 min before 09:00" at 08:45 local
// time across DST changes.
func FireTime(reminder, task *core.Record) (time.Time, bool) {
	if reminder.GetString("type") == "absolute" {
		at := reminder.GetDateTime("remind_at")
		return at.Time(), !at.IsZero()
	}
	due := task.GetString("due_date")
	if due == "" {
		return time.Time{}, false
	}
	at := task.GetString("due_time")
	if at == "" {
		at = defaultReminderTime
	}
	loc, err := time.LoadLocation(task.GetString("timezone"))
	if err != nil {
		loc, _ = time.LoadLocation(clock.DefaultTimezone)
	}
	local, err := time.ParseInLocation("2006-01-02 15:04", due+" "+at, loc)
	if err != nil {
		return time.Time{}, false
	}
	return local.Add(time.Duration(reminder.GetInt("offset_minutes")) * time.Minute), true
}

// reminderKey identifies one ringing: a recurring task rings again for its
// next occurrence because its due date changed.
func reminderKey(reminder, task *core.Record) string {
	if reminder.GetString("type") == "absolute" {
		return fmt.Sprintf("reminder:%s:%s", reminder.Id, reminder.GetDateTime("remind_at").String())
	}
	return fmt.Sprintf("reminder:%s:%s:%s", reminder.Id, task.GetString("due_date"), task.GetString("due_time"))
}

// Run sends every reminder due in (now - catchUpWindow, now] not sent yet and
// returns how many were sent.
func (s *Scheduler) Run() (int, error) {
	now := s.Clock.Now()
	reminders, err := s.App.FindRecordsByFilter("reminders",
		"deleted_at = '' && task_id.deleted_at = '' && task_id.status = 'open'", "", 0, 0)
	if err != nil {
		return 0, err
	}
	if errs := s.App.ExpandRecords(reminders, []string{"task_id"}, nil); len(errs) > 0 {
		return 0, fmt.Errorf("expand tasks: %v", errs)
	}

	sent := 0
	for _, r := range reminders {
		task := r.ExpandedOne("task_id")
		if task == nil {
			continue
		}
		at, ok := FireTime(r, task)
		if !ok || at.After(now) || !at.After(now.Add(-catchUpWindow)) {
			continue
		}
		key := reminderKey(r, task)
		if _, err := s.App.FindFirstRecordByData("notification_log", "key", key); err == nil {
			continue // already sent
		}
		if err := s.log(key, r.GetString("user_id"), KindReminder); err != nil {
			// Unique key: another run got there first.
			continue
		}
		s.Dispatcher.Send(Notification{
			UserID: r.GetString("user_id"),
			Kind:   KindReminder,
			Title:  task.GetString("title"),
			Body:   reminderBody(task, now),
			URL:    "/today",
			Tag:    "task-" + task.Id,
		})
		sent++
	}
	s.prune(now)
	return sent, nil
}

func (s *Scheduler) log(key, userID, kind string) error {
	c, err := s.App.FindCachedCollectionByNameOrId("notification_log")
	if err != nil {
		return err
	}
	entry := core.NewRecord(c)
	entry.Set("key", key)
	entry.Set("user_id", userID)
	entry.Set("kind", kind)
	return s.App.Save(entry)
}

func (s *Scheduler) prune(now time.Time) {
	cutoff := now.Add(-logRetention).UTC().Format("2006-01-02 15:04:05.000Z")
	_, err := s.App.DB().NewQuery("DELETE FROM notification_log WHERE created_at < {:cutoff}").
		Bind(dbx.Params{"cutoff": cutoff}).Execute()
	if err != nil {
		s.App.Logger().Warn("prune notification_log", "error", err)
	}
}

// reminderBody: "Aujourd'hui à 14:00", "Demain à 09:00", "Le 24/12 à 18:00".
func reminderBody(task *core.Record, now time.Time) string {
	loc, err := time.LoadLocation(task.GetString("timezone"))
	if err != nil {
		loc, _ = time.LoadLocation(clock.DefaultTimezone)
	}
	today := now.In(loc).Format(time.DateOnly)
	tomorrow := now.In(loc).AddDate(0, 0, 1).Format(time.DateOnly)
	due := task.GetString("due_date")
	day := ""
	switch due {
	case "":
		return "Rappel"
	case today:
		day = "Aujourd'hui"
	case tomorrow:
		day = "Demain"
	default:
		if d, err := time.Parse(time.DateOnly, due); err == nil {
			day = "Le " + d.Format("02/01")
		}
	}
	if t := task.GetString("due_time"); t != "" {
		return day + " à " + t
	}
	return day
}
