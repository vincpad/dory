package parse

import (
	"encoding/json"
	"fmt"
	"os"
	"slices"
	"strings"
	"time"
	"unicode"
)

// CaseFile is shared/fixtures/parse_cases.json.
type CaseFile struct {
	Now      string      `json:"now"`
	Timezone string      `json:"timezone"`
	Context  UserContext `json:"context"`
	Cases    []Case      `json:"cases"`
	// Dictations with several tasks (voice session, "multiple": true).
	MultiCases []MultiCase `json:"multi_cases"`
}

type MultiCase struct {
	ID       string     `json:"id"`
	Text     string     `json:"text"`
	Tags     []string   `json:"tags"`
	Expected []Expected `json:"expected"`
}

// CompareMany checks the number of tasks, then each task in order.
func CompareMany(expected []Expected, items []Item, ctx UserContext) []string {
	if len(items) != len(expected) {
		titles := make([]string, len(items))
		for i, it := range items {
			titles[i] = it.Draft.Title
		}
		return []string{fmt.Sprintf("tasks: want %d, got %d %q", len(expected), len(items), titles)}
	}
	var diffs []string
	for i, e := range expected {
		for _, d := range Compare(e, items[i].Draft, ctx) {
			diffs = append(diffs, fmt.Sprintf("task %d %s", i+1, d))
		}
	}
	return diffs
}

type Case struct {
	ID       string   `json:"id"`
	Text     string   `json:"text"`
	Tags     []string `json:"tags"`
	Expected Expected `json:"expected"`
}

// Expected lists the checked fields; nil means "not checked".
type Expected struct {
	Title          *string  `json:"title"`
	TitleAny       []string `json:"title_any"`
	DueDate        *string  `json:"due_date"`
	DueTime        *string  `json:"due_time"`
	Priority       *int     `json:"priority"`
	Space          *string  `json:"space"`
	Project        *string  `json:"project"`
	Labels         []string `json:"labels"`
	RRule          *string  `json:"rrule"`
	RRuleAny       []string `json:"rrule_any"`
	RecurrenceMode *string  `json:"recurrence_mode"`
	Reminders      []int    `json:"reminders"`
	Subtasks       []string `json:"subtasks"`
}

func LoadCases(path string) (*CaseFile, error) {
	raw, err := os.ReadFile(path)
	if err != nil {
		return nil, err
	}
	var f CaseFile
	if err := json.Unmarshal(raw, &f); err != nil {
		return nil, fmt.Errorf("%s: %w", path, err)
	}
	return &f, nil
}

// Request builds the provider request of a case.
func (f *CaseFile) Request(c Case) (Request, error) {
	loc, err := time.LoadLocation(f.Timezone)
	if err != nil {
		return Request{}, err
	}
	now, err := time.ParseInLocation("2006-01-02T15:04:05", f.Now, loc)
	if err != nil {
		return Request{}, err
	}
	return Request{Text: c.Text, Now: now, Location: loc, Context: f.Context}, nil
}

// Compare returns one message per checked field that differs.
func Compare(e Expected, d *Draft, ctx UserContext) []string {
	var diffs []string
	diff := func(field string, want, got any) {
		diffs = append(diffs, fmt.Sprintf("%s: want %v, got %v", field, want, got))
	}

	titles := e.TitleAny
	if e.Title != nil {
		titles = append([]string{*e.Title}, titles...)
	}
	if len(titles) > 0 && !slices.ContainsFunc(titles, func(t string) bool { return looseText(t) == looseText(d.Title) }) {
		diff("title", titles, d.Title)
	}
	if e.DueDate != nil && *e.DueDate != d.DueDate {
		diff("due_date", *e.DueDate, d.DueDate)
	}
	if e.DueTime != nil && *e.DueTime != d.DueTime {
		diff("due_time", *e.DueTime, d.DueTime)
	}
	if e.Priority != nil && *e.Priority != d.Priority {
		diff("priority", *e.Priority, d.Priority)
	}
	spaceName := ""
	for _, s := range ctx.Spaces {
		if s.ID == d.SpaceID {
			spaceName = s.Name
		}
	}
	if e.Space != nil && Fold(*e.Space) != Fold(spaceName) {
		diff("space", *e.Space, spaceName)
	}
	if e.Project != nil {
		got := ""
		for _, p := range ctx.Projects {
			if p.ID == d.ProjectID {
				got = p.Name
				if p.IsInbox {
					got = "inbox"
				}
			}
		}
		if Fold(*e.Project) != Fold(got) {
			diff("project", *e.Project, got)
		}
	}
	if e.Labels != nil {
		var got []string
		for _, l := range d.Labels {
			got = append(got, Fold(l.Name))
		}
		want := make([]string, 0, len(e.Labels))
		for _, l := range e.Labels {
			want = append(want, Fold(l))
		}
		slices.Sort(got)
		slices.Sort(want)
		if !slices.Equal(got, want) {
			diff("labels", want, got)
		}
	}
	rules := e.RRuleAny
	if e.RRule != nil {
		rules = append([]string{*e.RRule}, rules...)
	}
	if len(rules) > 0 && !slices.ContainsFunc(rules, func(r string) bool { return sameRRule(r, d.RRule) }) {
		diff("rrule", rules, d.RRule)
	}
	if e.RecurrenceMode != nil && *e.RecurrenceMode != d.RecurrenceMode {
		diff("recurrence_mode", *e.RecurrenceMode, d.RecurrenceMode)
	}
	if e.Reminders != nil {
		got := make([]int, 0, len(d.Reminders))
		for _, r := range d.Reminders {
			got = append(got, r.OffsetMinutes)
		}
		want := slices.Clone(e.Reminders)
		slices.Sort(got)
		slices.Sort(want)
		if !slices.Equal(got, want) {
			diff("reminders", want, got)
		}
	}
	if e.Subtasks != nil {
		got := make([]string, 0, len(d.Subtasks))
		for _, s := range d.Subtasks {
			got = append(got, looseText(s.Title))
		}
		want := make([]string, 0, len(e.Subtasks))
		for _, s := range e.Subtasks {
			want = append(want, looseText(s))
		}
		if !slices.Equal(got, want) {
			diff("subtasks", e.Subtasks, got)
		}
	}
	return diffs
}

// looseText folds case and accents and drops punctuation.
func looseText(s string) string {
	s = strings.ReplaceAll(Fold(s), "œ", "oe")
	s = strings.Map(func(r rune) rune {
		if unicode.IsPunct(r) && r != '\'' {
			return ' '
		}
		return r
	}, s)
	return strings.Join(strings.Fields(s), " ")
}

// sameRRule compares rules ignoring part order: "BYDAY=MO;FREQ=WEEKLY" ==
// "FREQ=WEEKLY;BYDAY=MO". Both empty also match.
func sameRRule(a, b string) bool {
	split := func(s string) []string {
		s = normalizeRRule(s)
		if s == "" {
			return nil
		}
		parts := strings.Split(s, ";")
		slices.Sort(parts)
		return parts
	}
	return slices.Equal(split(a), split(b))
}

// PerfectResult builds the LLM output that should produce e (tests).
func PerfectResult(e Expected) *Result {
	r := &Result{}
	if e.Title != nil {
		r.Title = *e.Title
	} else if len(e.TitleAny) > 0 {
		r.Title = e.TitleAny[0]
	} else {
		r.Title = "Tâche"
	}
	r.DueDate, r.DueTime, r.Priority, r.Space = e.DueDate, e.DueTime, e.Priority, e.Space
	if e.Project != nil && *e.Project != "inbox" {
		r.Project = e.Project
	}
	r.Labels = e.Labels
	rule := ""
	if e.RRule != nil {
		rule = *e.RRule
	} else if len(e.RRuleAny) > 0 {
		rule = e.RRuleAny[0]
	}
	mode := ""
	if e.RecurrenceMode != nil {
		mode = *e.RecurrenceMode
	}
	rec, err := RecurrenceFromRRule(rule, mode)
	if err != nil {
		panic(fmt.Sprintf("fixture rrule %q: %v", rule, err))
	}
	r.Recurrence = rec
	for _, m := range e.Reminders {
		r.Reminders = append(r.Reminders, Reminder{OffsetMinutes: m})
	}
	for _, s := range e.Subtasks {
		r.Subtasks = append(r.Subtasks, Subtask{Title: s})
	}
	return r
}
