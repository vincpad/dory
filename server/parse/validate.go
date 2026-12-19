package parse

import (
	"fmt"
	"regexp"
	"slices"
	"strconv"
	"strings"
	"time"
	"unicode"

	"github.com/teambition/rrule-go"
	"golang.org/x/text/runes"
	"golang.org/x/text/transform"
	"golang.org/x/text/unicode/norm"
)

const (
	maxTitle     = 500
	maxSubtasks  = 30
	minReminder  = -30 * 24 * 60 // one month before
	defaultPrio  = 4
	modeFixed    = "fixed"
	modeAfter    = "after_completion"
	maxRRuleSize = 500
)

// Validate turns a raw LLM result into a draft that only references the
// user's own records. Invalid fields are dropped with a warning rather than
// failing the whole parse: the user reviews the draft before saving.
func Validate(res *Result, req Request) (*Draft, []string) {
	var warnings []string
	warn := func(format string, args ...any) { warnings = append(warnings, fmt.Sprintf(format, args...)) }

	now := req.Now.In(req.Location)
	today := time.Date(now.Year(), now.Month(), now.Day(), 0, 0, 0, 0, req.Location)

	d := &Draft{
		Title:     truncate(strings.TrimSpace(res.Title), maxTitle),
		Priority:  defaultPrio,
		Labels:    []LabelRef{},
		Reminders: []Reminder{},
		Subtasks:  []DraftSub{},
	}
	if d.Title == "" {
		d.Title = truncate(strings.TrimSpace(req.Text), maxTitle)
		warn("titre manquant : texte brut utilisé")
	}

	// Due date and time.
	if res.DueDate != nil && *res.DueDate != "" {
		if _, err := time.Parse(time.DateOnly, *res.DueDate); err == nil {
			d.DueDate = *res.DueDate
		} else {
			warn("date invalide ignorée : %q", *res.DueDate)
		}
	}
	if res.DueTime != nil && *res.DueTime != "" {
		if t, ok := normalizeTime(*res.DueTime); ok {
			d.DueTime = t
			if d.DueDate == "" {
				// "à 15h" alone means today.
				d.DueDate = today.Format(time.DateOnly)
			}
		} else {
			warn("heure invalide ignorée : %q", *res.DueTime)
		}
	}

	if res.Priority != nil {
		if *res.Priority >= 1 && *res.Priority <= 4 {
			d.Priority = *res.Priority
		} else {
			warn("priorité invalide ignorée : %d", *res.Priority)
		}
	}

	resolvePlace(d, res, req.Context, warn)

	// Labels: only the user's existing labels.
	for _, name := range res.Labels {
		if l, ok := findByName(req.Context.Labels, name, func(l LabelRef) string { return l.Name }); ok {
			if !slices.ContainsFunc(d.Labels, func(x LabelRef) bool { return x.ID == l.ID }) {
				d.Labels = append(d.Labels, l)
			}
		} else if strings.TrimSpace(name) != "" {
			warn("label inconnu ignoré : %q", name)
		}
	}

	// Recurrence: built from structured fields, then checked by rrule-go.
	if res.Recurrence.IsSet() {
		rule, err := res.Recurrence.RRule()
		if err == nil {
			_, err = parseRRule(rule, today)
		}
		if err != nil {
			warn("récurrence invalide ignorée : %v", err)
		} else {
			d.RRule = rule
			d.RecurrenceMode = modeFixed
			if res.Recurrence.Mode != nil && *res.Recurrence.Mode == modeAfter {
				d.RecurrenceMode = modeAfter
			}
			// The due date is the first upcoming occurrence (docs/SPECS.md).
			// A past date is an LLM slip (seen: right day, year 2020).
			if d.DueDate == "" || d.DueDate < today.Format(time.DateOnly) {
				if d.DueDate != "" {
					warn("échéance passée remplacée par la prochaine occurrence : %s", d.DueDate)
				}
				d.DueDate = firstOccurrence(rule, today)
			}
		}
	}

	// Reminders (minutes relative to the due time).
	for _, rem := range res.Reminders {
		switch {
		case rem.OffsetMinutes > 0 || rem.OffsetMinutes < minReminder:
			warn("rappel invalide ignoré : %d min", rem.OffsetMinutes)
		case d.DueDate == "":
			warn("rappel ignoré : la tâche n'a pas d'échéance")
		case !slices.Contains(d.Reminders, rem):
			d.Reminders = append(d.Reminders, rem)
		}
	}
	if len(d.Reminders) == 0 && d.DueTime != "" && req.Context.DefaultReminder != nil {
		d.Reminders = append(d.Reminders, Reminder{OffsetMinutes: *req.Context.DefaultReminder})
	}

	// Subtasks.
	for i, sub := range res.Subtasks {
		if i >= maxSubtasks {
			warn("sous-tâches au-delà de %d ignorées", maxSubtasks)
			break
		}
		title := truncate(strings.TrimSpace(sub.Title), maxTitle)
		if title == "" {
			continue
		}
		ds := DraftSub{Title: title}
		if sub.DueDate != nil && *sub.DueDate != "" {
			if _, err := time.Parse(time.DateOnly, *sub.DueDate); err == nil {
				ds.DueDate = *sub.DueDate
			}
		}
		d.Subtasks = append(d.Subtasks, ds)
	}

	if warnings == nil {
		warnings = []string{}
	}
	return d, warnings
}

// resolvePlace picks the project: the named one if it exists, else the inbox
// of the named space, else the inbox of the default space.
func resolvePlace(d *Draft, res *Result, ctx UserContext, warn func(string, ...any)) {
	if res.Project != nil && strings.TrimSpace(*res.Project) != "" {
		p, ok := findByName(nonInbox(ctx.Projects), *res.Project, func(p ProjectRef) string { return p.Name })
		if ok {
			d.ProjectID, d.SpaceID = p.ID, p.SpaceID
			return
		}
		warn("projet inconnu ignoré : %q", *res.Project)
	}
	spaceID := ctx.DefaultSpaceID
	if res.Space != nil && strings.TrimSpace(*res.Space) != "" {
		if s, ok := findByName(ctx.Spaces, *res.Space, func(s SpaceRef) string { return s.Name }); ok {
			spaceID = s.ID
		} else {
			warn("espace inconnu ignoré : %q", *res.Space)
		}
	}
	if spaceID == "" && len(ctx.Spaces) > 0 {
		spaceID = ctx.Spaces[0].ID
	}
	d.SpaceID = spaceID
	for _, p := range ctx.Projects {
		if p.IsInbox && p.SpaceID == spaceID {
			d.ProjectID = p.ID
			return
		}
	}
}

func nonInbox(projects []ProjectRef) []ProjectRef {
	out := make([]ProjectRef, 0, len(projects))
	for _, p := range projects {
		if !p.IsInbox {
			out = append(out, p)
		}
	}
	return out
}

// findByName matches names ignoring case, accents and surrounding spaces.
func findByName[T any](items []T, name string, nameOf func(T) string) (T, bool) {
	want := Fold(name)
	for _, it := range items {
		if Fold(nameOf(it)) == want {
			return it, true
		}
	}
	var zero T
	return zero, false
}

// Fold lowercases, strips accents and collapses spaces: "Client  Durand " ==
// "client durand", "École" == "ecole".
func Fold(s string) string {
	t := transform.Chain(norm.NFD, runes.Remove(runes.In(unicode.Mn)), norm.NFC)
	out, _, err := transform.String(t, s)
	if err != nil {
		out = s
	}
	return strings.Join(strings.Fields(strings.ToLower(out)), " ")
}

// normalizeTime accepts "9:00", "09:00" or "9h" and returns "09:00".
func normalizeTime(s string) (string, bool) {
	s = strings.TrimSpace(strings.ToLower(strings.ReplaceAll(s, "h", ":")))
	if strings.HasSuffix(s, ":") {
		s += "00"
	}
	for _, layout := range []string{"15:04", "3:04"} {
		if t, err := time.Parse(layout, s); err == nil {
			return t.Format("15:04"), true
		}
	}
	return "", false
}

// normalizeRRule strips an "RRULE:" prefix, uppercases and drops DTSTART:
// the start is the task's due date.
func normalizeRRule(s string) string {
	s = strings.ToUpper(strings.TrimSpace(s))
	// RFC 5545 multi-line form: keep the RRULE line, drop DTSTART lines.
	if lines := strings.FieldsFunc(s, func(r rune) bool { return r == '\n' || r == '\r' }); len(lines) > 1 {
		s = ""
		for _, line := range lines {
			if line = strings.TrimSpace(line); strings.HasPrefix(line, "RRULE:") || strings.Contains(line, "FREQ=") {
				s = line
				break
			}
		}
	}
	s = strings.TrimPrefix(s, "RRULE:")
	parts := strings.Split(s, ";")
	kept := parts[:0]
	for _, p := range parts {
		if p != "" && !strings.HasPrefix(p, "DTSTART") {
			kept = append(kept, p)
		}
	}
	return strings.Join(kept, ";")
}

var (
	reDay     = `[+-]?[1-5]?(MO|TU|WE|TH|FR|SA|SU)`
	reIntList = func(digits int) *regexp.Regexp {
		n := fmt.Sprintf(`-?\d{1,%d}`, digits)
		return regexp.MustCompile(`^` + n + `(,` + n + `)*$`)
	}
	rrulePartSyntax = map[string]*regexp.Regexp{
		"FREQ":       regexp.MustCompile(`^(DAILY|WEEKLY|MONTHLY|YEARLY)$`),
		"INTERVAL":   regexp.MustCompile(`^[1-9]\d{0,2}$`),
		"COUNT":      regexp.MustCompile(`^[1-9]\d{0,3}$`),
		"UNTIL":      regexp.MustCompile(`^\d{8}(T\d{6}Z?)?$`),
		"BYDAY":      regexp.MustCompile(`^` + reDay + `(,` + reDay + `)*$`),
		"BYMONTHDAY": reIntList(2),
		"BYMONTH":    reIntList(2),
		"BYSETPOS":   reIntList(3),
		"BYYEARDAY":  reIntList(3),
		"BYWEEKNO":   reIntList(2),
		"WKST":       regexp.MustCompile(`^(MO|TU|WE|TH|FR|SA|SU)$`),
	}
	// Allowed absolute range of each numeric list.
	rruleRanges = map[string]int{"BYMONTHDAY": 31, "BYSETPOS": 366, "BYYEARDAY": 366, "BYWEEKNO": 53}
)

// checkRRuleSyntax is stricter than rrule-go, which silently accepts repeated
// or garbled parts (seen from the LLM: three FREQ in one rule, or code
// appended to a value).
func checkRRuleSyntax(rule string) error {
	seen := map[string]bool{}
	for _, part := range strings.Split(rule, ";") {
		key, value, ok := strings.Cut(part, "=")
		syntax, known := rrulePartSyntax[key]
		if !ok || !known || !syntax.MatchString(value) {
			return fmt.Errorf("invalid rrule part %q", part)
		}
		if seen[key] {
			return fmt.Errorf("repeated rrule part %s", key)
		}
		seen[key] = true
		if limit, ok := rruleRanges[key]; ok {
			for _, v := range strings.Split(value, ",") {
				n, _ := strconv.Atoi(v)
				if n == 0 || n > limit || n < -limit {
					return fmt.Errorf("%s out of range: %s", key, v)
				}
			}
		}
		if key == "BYMONTH" {
			for _, v := range strings.Split(value, ",") {
				if n, _ := strconv.Atoi(v); n < 1 || n > 12 {
					return fmt.Errorf("BYMONTH out of range: %s", v)
				}
			}
		}
	}
	if !seen["FREQ"] {
		return fmt.Errorf("rrule without FREQ")
	}
	if seen["COUNT"] && seen["UNTIL"] {
		return fmt.Errorf("rrule with both COUNT and UNTIL")
	}
	return nil
}

// firstOccurrence returns the first date on or after today matching the rule's
// pattern, ignoring INTERVAL: "un mardi sur deux" said on a Saturday starts
// next Tuesday, whereas RFC 5545 would anchor the interval on today's week.
// The interval applies from that first due date on.
func firstOccurrence(rule string, today time.Time) string {
	opt, err := rrule.StrToROptionInLocation(rule, today.Location())
	if err != nil {
		return ""
	}
	opt.Dtstart = today
	opt.Interval = 1
	r, err := rrule.NewRRule(*opt)
	if err != nil {
		return ""
	}
	if next := r.After(today, true); !next.IsZero() {
		return next.Format(time.DateOnly)
	}
	return ""
}

func parseRRule(rule string, start time.Time) (*rrule.RRule, error) {
	if len(rule) > maxRRuleSize {
		return nil, fmt.Errorf("rrule too long")
	}
	if err := checkRRuleSyntax(rule); err != nil {
		return nil, err
	}
	opt, err := rrule.StrToROptionInLocation(rule, start.Location())
	if err != nil {
		return nil, err
	}
	opt.Dtstart = start
	return rrule.NewRRule(*opt)
}

func truncate(s string, n int) string {
	r := []rune(s)
	if len(r) <= n {
		return s
	}
	return string(r[:n])
}
