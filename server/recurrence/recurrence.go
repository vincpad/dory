// Package recurrence computes the next due date of a recurring task when an
// occurrence is completed. Same semantics as web/src/lib/occurrence.ts and the
// Android app, pinned by shared/fixtures/recurrence.json; rationale in
// docs/decisions/0004-recurrence.md.
//
// Rules are evaluated on local calendar dates ("floating" dates, computed in
// UTC): a daily task at 09:00 stays at 09:00 across DST changes because only
// its date moves.
package recurrence

import (
	"fmt"
	"regexp"
	"strconv"
	"strings"
	"time"

	"github.com/teambition/rrule-go"
)

const (
	ModeFixed           = "fixed"
	ModeAfterCompletion = "after_completion"
	dateLayout          = time.DateOnly
)

// Input describes the completion of the occurrence due on DueDate.
type Input struct {
	RRule       string
	Mode        string
	CatchUp     bool
	DueDate     string // YYYY-MM-DD, the occurrence being completed
	CompletedOn string // YYYY-MM-DD, local date of the completion
	Today       string // YYYY-MM-DD, local date now (defaults to CompletedOn)
}

// Result is the state after the completion.
type Result struct {
	// NextDueDate is empty when the series ended.
	NextDueDate string
	// RRule to store: COUNT holds the remaining occurrences.
	RRule string
	Ended bool
}

var reCount = regexp.MustCompile(`(^|;)COUNT=(\d+)`)

// Next computes the next occurrence.
//
//   - fixed: the first occurrence after the completed one, taking the current
//     due date as the series anchor. Without catch_up, occurrences before
//     today are skipped (today's one is kept: it is still to do).
//   - after_completion: completion date + INTERVAL × FREQ; BY* parts are
//     ignored (docs/SPECS.md: due 15/12, done 17/12 → 17/01).
//   - COUNT is the number of remaining occurrences, the completed and the
//     skipped ones are consumed. UNTIL is inclusive.
func Next(in Input) (Result, error) {
	due, err := parseDate(in.DueDate)
	if err != nil {
		return Result{}, fmt.Errorf("due date: %w", err)
	}
	done, err := parseDate(in.CompletedOn)
	if err != nil {
		return Result{}, fmt.Errorf("completion date: %w", err)
	}
	today := done
	if in.Today != "" {
		if today, err = parseDate(in.Today); err != nil {
			return Result{}, fmt.Errorf("today: %w", err)
		}
	}
	opt, err := rrule.StrToROptionInLocation(in.RRule, time.UTC)
	if err != nil {
		return Result{}, fmt.Errorf("rrule %q: %w", in.RRule, err)
	}
	count := opt.Count
	ended := Result{RRule: in.RRule, Ended: true}

	var next time.Time
	consumed := 1
	if in.Mode == ModeAfterCompletion {
		next = addPeriod(done, opt.Freq, max(opt.Interval, 1))
		if !opt.Until.IsZero() && next.After(opt.Until) {
			return ended, nil
		}
	} else {
		opt.Dtstart = due
		r, err := rrule.NewRRule(*opt)
		if err != nil {
			return Result{}, err
		}
		next = r.After(due, false)
		for !next.IsZero() && !in.CatchUp && next.Before(today) {
			consumed++
			next = r.After(next, false)
		}
	}
	if next.IsZero() || (count > 0 && consumed >= count) {
		return ended, nil
	}

	rule := in.RRule
	if count > 0 {
		rule = reCount.ReplaceAllString(rule, "${1}COUNT="+strconv.Itoa(count-consumed))
	}
	return Result{NextDueDate: next.Format(dateLayout), RRule: rule}, nil
}

// FirstOccurrence returns the first date on or after today matching the
// rule's pattern, ignoring INTERVAL: "every other Tuesday" said on a Saturday
// starts next Tuesday (RFC 5545 would anchor the interval on today's week).
func FirstOccurrence(rule, today string) (string, error) {
	start, err := parseDate(today)
	if err != nil {
		return "", err
	}
	opt, err := rrule.StrToROptionInLocation(rule, time.UTC)
	if err != nil {
		return "", err
	}
	opt.Dtstart = start
	opt.Interval = 1
	r, err := rrule.NewRRule(*opt)
	if err != nil {
		return "", err
	}
	next := r.After(start, true)
	if next.IsZero() {
		return "", nil
	}
	return next.Format(dateLayout), nil
}

// IsOccurrence reports whether date falls on the rule's pattern (INTERVAL
// ignored: any matching day can anchor the series).
func IsOccurrence(rule, date string) bool {
	first, err := FirstOccurrence(rule, date)
	return err == nil && first == date
}

// addPeriod adds n periods, clamping month-based additions to the end of the
// month (31 January + 1 month = 28 February).
func addPeriod(d time.Time, freq rrule.Frequency, n int) time.Time {
	switch freq {
	case rrule.DAILY:
		return d.AddDate(0, 0, n)
	case rrule.WEEKLY:
		return d.AddDate(0, 0, 7*n)
	case rrule.MONTHLY:
		return addMonths(d, n)
	case rrule.YEARLY:
		return addMonths(d, 12*n)
	default:
		return time.Time{}
	}
}

func addMonths(d time.Time, n int) time.Time {
	first := time.Date(d.Year(), d.Month()+time.Month(n), 1, 0, 0, 0, 0, time.UTC)
	last := first.AddDate(0, 1, -1).Day()
	return time.Date(first.Year(), first.Month(), min(d.Day(), last), 0, 0, 0, 0, time.UTC)
}

func parseDate(s string) (time.Time, error) {
	return time.ParseInLocation(dateLayout, strings.TrimSpace(s), time.UTC)
}
