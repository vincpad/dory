package domain

import (
	"net/http"
	"time"

	"github.com/pocketbase/dbx"
	"github.com/pocketbase/pocketbase/apis"
	"github.com/pocketbase/pocketbase/core"
	"github.com/pocketbase/pocketbase/tools/types"

	"github.com/todo-kickoff/server/clock"
	"github.com/todo-kickoff/server/recurrence"
)

type completeInput struct {
	// The occurrence being completed; defaults to the task's due date.
	OccurrenceDate string `json:"occurrence_date"`
	DeviceID       string `json:"device_id"`
}

// CompleteResponse of POST /api/tasks/{id}/complete.
type CompleteResponse struct {
	Task *core.Record `json:"task"`
	// The occurrence was already completed (other device, retry): nothing
	// changed.
	Duplicate bool `json:"duplicate"`
	// A recurring task moved to its next occurrence.
	Advanced bool `json:"advanced"`
	// The series ended (COUNT/UNTIL reached) or the task does not repeat:
	// the task is done.
	Done bool `json:"done"`
}

func registerCompletionRoute(app core.App, clk clock.Clock) {
	app.OnServe().BindFunc(func(e *core.ServeEvent) error {
		e.Router.POST("/api/tasks/{id}/complete", func(re *core.RequestEvent) error {
			return completeHandler(re, clk)
		}).Bind(apis.RequireAuth("users"))
		return e.Next()
	})
}

func completeHandler(e *core.RequestEvent, clk clock.Clock) error {
	var in completeInput
	if err := e.BindBody(&in); err != nil {
		return e.BadRequestError("Corps de requête invalide.", err)
	}
	if in.OccurrenceDate != "" {
		if _, err := time.Parse(time.DateOnly, in.OccurrenceDate); err != nil {
			return e.BadRequestError("occurrence_date invalide.", err)
		}
	}

	task, err := e.App.FindRecordById("tasks", e.Request.PathValue("id"))
	if err != nil || task.GetString("deleted_at") != "" {
		return e.NotFoundError("", nil)
	}
	// Same access as updating the task: membership of its project.
	info, err := e.RequestInfo()
	if err != nil {
		return e.InternalServerError("", err)
	}
	if ok, _ := e.App.CanAccessRecord(task, info, task.Collection().UpdateRule); !ok {
		return e.NotFoundError("", nil)
	}

	resp, err := CompleteTask(e.App, clk, task, e.Auth.Id, in.OccurrenceDate, in.DeviceID)
	if err != nil {
		return e.BadRequestError("Complétion impossible.", err)
	}
	return e.JSON(http.StatusOK, resp)
}

// CompleteTask records the completion of one occurrence and advances the task,
// atomically and idempotently (unique (task_id, occurrence_date)):
//   - a completion row for the occurrence;
//   - recurring task: due date moves to the next occurrence (rrule COUNT
//     decremented), subtasks are unchecked, absolute reminders shift by the
//     same number of days (offset reminders follow the due date by design);
//   - non-recurring task, or end of the series: the task is done.
func CompleteTask(app core.App, clk clock.Clock, task *core.Record, userID, occurrence, deviceID string) (*CompleteResponse, error) {
	resp := &CompleteResponse{}
	err := app.RunInTransaction(func(tx core.App) error {
		// Reload inside the transaction: another request may have advanced it.
		fresh, err := tx.FindRecordById("tasks", task.Id)
		if err != nil {
			return err
		}
		task = fresh
		resp.Task = task

		loc, err := time.LoadLocation(task.GetString("timezone"))
		if err != nil {
			loc, _ = time.LoadLocation(clock.DefaultTimezone)
		}
		now := clk.Now()
		today := now.In(loc).Format(time.DateOnly)
		due := task.GetString("due_date")
		if occurrence == "" {
			occurrence = due
		}
		if occurrence == "" {
			occurrence = today
		}

		existing, _ := tx.FindFirstRecordByFilter("completions",
			"task_id = {:t} && occurrence_date = {:o}", dbx.Params{"t": task.Id, "o": occurrence})
		if existing != nil || task.GetString("status") == "done" {
			resp.Duplicate = true
			resp.Done = task.GetString("status") == "done"
			return nil
		}

		completions, err := tx.FindCachedCollectionByNameOrId("completions")
		if err != nil {
			return err
		}
		c := core.NewRecord(completions)
		c.Set("task_id", task.Id)
		c.Set("occurrence_date", occurrence)
		c.Set("completed_at", now)
		c.Set("completed_by", userID)
		c.Set("device_id", deviceID)
		if err := tx.Save(c); err != nil {
			return err
		}

		// A stale occurrence (completed offline after the task moved on) is
		// recorded but does not advance the task a second time.
		if occurrence != due && due != "" {
			return nil
		}

		rule := task.GetString("rrule")
		if rule == "" {
			return markDone(tx, task, now, resp)
		}
		next, err := recurrence.Next(recurrence.Input{
			RRule: rule, Mode: task.GetString("recurrence_mode"), CatchUp: task.GetBool("catch_up"),
			DueDate: occurrence, CompletedOn: today, Today: today,
		})
		if err != nil {
			return err
		}
		if next.Ended {
			return markDone(tx, task, now, resp)
		}

		task.Set("due_date", next.NextDueDate)
		task.Set("rrule", next.RRule)
		if err := tx.Save(task); err != nil {
			return err
		}
		resp.Advanced = true
		if err := uncheckSubtasks(tx, task.Id); err != nil {
			return err
		}
		return shiftAbsoluteReminders(tx, task.Id, occurrence, next.NextDueDate, loc)
	})
	if err != nil {
		return nil, err
	}
	return resp, nil
}

func markDone(tx core.App, task *core.Record, now time.Time, resp *CompleteResponse) error {
	task.Set("status", "done")
	task.Set("completed_at", now)
	resp.Done = true
	return tx.Save(task)
}

// uncheckSubtasks reopens the checklist for the next occurrence.
func uncheckSubtasks(tx core.App, taskID string) error {
	children, err := tx.FindRecordsByFilter("tasks",
		"parent_id = {:p} && status = 'done' && deleted_at = ''", "", 0, 0, dbx.Params{"p": taskID})
	if err != nil {
		return err
	}
	for _, child := range children {
		child.Set("status", "open")
		child.Set("completed_at", "")
		if err := tx.Save(child); err != nil {
			return err
		}
	}
	return nil
}

// shiftAbsoluteReminders moves fixed-time reminders by the number of days the
// due date moved, in the task's timezone: a reminder at 08:00 stays at 08:00
// local time across a DST change.
func shiftAbsoluteReminders(tx core.App, taskID, from, to string, loc *time.Location) error {
	a, err1 := time.Parse(time.DateOnly, from)
	b, err2 := time.Parse(time.DateOnly, to)
	if err1 != nil || err2 != nil {
		return nil
	}
	days := int(b.Sub(a).Hours() / 24)
	reminders, err := tx.FindRecordsByFilter("reminders",
		"task_id = {:t} && type = 'absolute' && deleted_at = ''", "", 0, 0, dbx.Params{"t": taskID})
	if err != nil {
		return err
	}
	for _, r := range reminders {
		at := r.GetDateTime("remind_at")
		if at.IsZero() {
			continue
		}
		shifted, err := types.ParseDateTime(at.Time().In(loc).AddDate(0, 0, days))
		if err != nil {
			return err
		}
		r.Set("remind_at", shifted)
		if err := tx.Save(r); err != nil {
			return err
		}
	}
	return nil
}
