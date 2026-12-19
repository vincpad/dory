package parse

import (
	"slices"
	"strings"
	"testing"
	"time"
)

func loadFixture(t *testing.T) *CaseFile {
	t.Helper()
	f, err := LoadCases("../../shared/fixtures/parse_cases.json")
	if err != nil {
		t.Fatal(err)
	}
	return f
}

func fixtureRequest(t *testing.T, text string) Request {
	t.Helper()
	f := loadFixture(t)
	req, err := f.Request(Case{Text: text})
	if err != nil {
		t.Fatal(err)
	}
	return req
}

func ptr[T any](v T) *T { return &v }

// Every shared case must be reachable: a perfect LLM answer, once validated,
// matches the expectation. This keeps the fixtures, Validate and Compare
// consistent (dates exist, rrules parse, projects exist…).
func TestFixturesAreConsistent(t *testing.T) {
	f := loadFixture(t)
	if len(f.Cases) < 40 {
		t.Fatalf("want at least 40 cases, got %d", len(f.Cases))
	}
	seen := map[string]bool{}
	for _, c := range f.Cases {
		if seen[c.ID] {
			t.Errorf("duplicate case id %q", c.ID)
		}
		seen[c.ID] = true
		req, err := f.Request(c)
		if err != nil {
			t.Fatal(err)
		}
		draft, warnings := Validate(PerfectResult(c.Expected), req)
		if diffs := Compare(c.Expected, draft, f.Context); len(diffs) > 0 {
			t.Errorf("%s: %v (warnings %v)", c.ID, diffs, warnings)
		}
		if len(warnings) > 0 {
			t.Errorf("%s: perfect answer raised warnings %v", c.ID, warnings)
		}
	}
}

// Multi-task cases are reachable too: perfect answers, validated, match.
func TestMultiFixturesAreConsistent(t *testing.T) {
	f := loadFixture(t)
	if len(f.MultiCases) < 5 {
		t.Fatalf("want multi-task cases, got %d", len(f.MultiCases))
	}
	for _, c := range f.MultiCases {
		req, err := f.Request(Case{Text: c.Text})
		if err != nil {
			t.Fatal(err)
		}
		var items []Item
		for _, e := range c.Expected {
			d, w := Validate(PerfectResult(e), req)
			if len(w) > 0 {
				t.Errorf("%s: perfect answer raised warnings %v", c.ID, w)
			}
			items = append(items, Item{Draft: d})
		}
		if diffs := CompareMany(c.Expected, items, f.Context); len(diffs) > 0 {
			t.Errorf("%s: %v", c.ID, diffs)
		}
	}
}

func TestValidateDatesAndTimes(t *testing.T) {
	req := fixtureRequest(t, "x")
	d, w := Validate(&Result{Title: "x", DueDate: ptr("2026-02-30"), DueTime: ptr("25:00")}, req)
	if d.DueDate != "" || d.DueTime != "" || len(w) != 2 {
		t.Fatalf("invalid date/time must be dropped with warnings: %+v %v", d, w)
	}
	d, _ = Validate(&Result{Title: "x", DueTime: ptr("9h")}, req)
	if d.DueTime != "09:00" || d.DueDate != "2026-12-19" {
		t.Fatalf("a time alone means today at that time: %+v", d)
	}
	d, _ = Validate(&Result{Title: "x", DueDate: ptr("2026-12-20"), DueTime: ptr("14:5")}, req)
	if d.DueTime != "" {
		t.Fatalf("malformed time accepted: %q", d.DueTime)
	}
}

func TestValidatePlace(t *testing.T) {
	req := fixtureRequest(t, "x")
	d, _ := Validate(&Result{Title: "x"}, req)
	if d.SpaceID != "space-perso" || d.ProjectID != "inbox-perso" {
		t.Fatalf("default: Perso inbox, got %+v", d)
	}
	d, _ = Validate(&Result{Title: "x", Space: ptr("pro")}, req)
	if d.SpaceID != "space-pro" || d.ProjectID != "inbox-pro" {
		t.Fatalf("space only: Pro inbox, got %+v", d)
	}
	// The project wins over a contradicting space, and matching ignores
	// case and accents.
	d, _ = Validate(&Result{Title: "x", Space: ptr("Perso"), Project: ptr("client  durand")}, req)
	if d.ProjectID != "client-durand" || d.SpaceID != "space-pro" {
		t.Fatalf("project must win: %+v", d)
	}
	d, w := Validate(&Result{Title: "x", Project: ptr("Projet fantôme"), Space: ptr("Inconnu")}, req)
	if d.ProjectID != "inbox-perso" || len(w) != 2 {
		t.Fatalf("unknown project and space: default inbox + 2 warnings, got %+v %v", d, w)
	}
	// The LLM cannot target an inbox by name.
	d, _ = Validate(&Result{Title: "x", Space: ptr("Pro"), Project: ptr("Boîte de réception")}, req)
	if d.ProjectID != "inbox-pro" {
		t.Fatalf("inbox by name: %+v", d)
	}
}

func TestValidateLabelsPriorityTitle(t *testing.T) {
	req := fixtureRequest(t, "texte brut")
	d, w := Validate(&Result{Title: "  ", Priority: ptr(7), Labels: []string{"Téléphone", "telephone", "inconnu"}}, req)
	if d.Title != "texte brut" {
		t.Fatalf("empty title falls back to the raw text: %q", d.Title)
	}
	if d.Priority != 4 {
		t.Fatalf("out-of-range priority: %d", d.Priority)
	}
	if len(d.Labels) != 1 || d.Labels[0].ID != "label-phone" {
		t.Fatalf("labels: %+v", d.Labels)
	}
	if len(w) != 3 {
		t.Fatalf("want 3 warnings (title, priority, label), got %v", w)
	}
}

func TestValidateRecurrence(t *testing.T) {
	req := fixtureRequest(t, "x")
	d, _ := Validate(&Result{Title: "x", Recurrence: Recurrence{Freq: ptr("weekly"), ByDay: []string{"mo"}}}, req)
	if d.RRule != "FREQ=WEEKLY;BYDAY=MO" || d.RecurrenceMode != "fixed" {
		t.Fatalf("rrule built from fields: %+v", d)
	}
	if d.DueDate != "2026-12-21" {
		t.Fatalf("missing due date = first occurrence, got %q", d.DueDate)
	}
	d, w := Validate(&Result{Title: "x", Recurrence: Recurrence{Freq: ptr("SOMETIMES"), Mode: ptr("fixed")}}, req)
	if d.RRule != "" || d.RecurrenceMode != "" || len(w) != 1 {
		t.Fatalf("invalid recurrence must be dropped: %+v %v", d, w)
	}
	d, _ = Validate(&Result{Title: "x", Recurrence: Recurrence{Freq: ptr("DAILY"), Interval: ptr(3), Mode: ptr("after_completion")}}, req)
	if d.RRule != "FREQ=DAILY;INTERVAL=3" || d.RecurrenceMode != "after_completion" || d.DueDate != "2026-12-19" {
		t.Fatalf("after completion: %+v", d)
	}
	// A past due date on a recurring task becomes the next occurrence
	// (eval-parse: "un mardi sur deux" came back as 2020-12-22).
	d, w = Validate(&Result{Title: "x", DueDate: ptr("2020-12-22"),
		Recurrence: Recurrence{Freq: ptr("WEEKLY"), Interval: ptr(2), ByDay: []string{"TU"}}}, req)
	if d.DueDate != "2026-12-22" || len(w) != 1 {
		t.Fatalf("past recurring due date: %+v %v", d, w)
	}
	// ...but a non-recurring task may be logged as already overdue.
	d, w = Validate(&Result{Title: "x", DueDate: ptr("2026-12-01")}, req)
	if d.DueDate != "2026-12-01" || len(w) != 0 {
		t.Fatalf("past one-off due date must be kept: %+v %v", d, w)
	}
	// A due date off the pattern becomes the first occurrence
	// (eval-parse: "premier lundi du mois" due on Monday 21 December).
	d, w = Validate(&Result{Title: "x", DueDate: ptr("2026-12-21"),
		Recurrence: Recurrence{Freq: ptr("MONTHLY"), ByDay: []string{"MO"}, Nth: ptr(1)}}, req)
	if d.DueDate != "2027-01-04" || len(w) != 1 {
		t.Fatalf("off-pattern due date: %+v %v", d, w)
	}
	// Every-other-week without a date: next Tuesday, not the RFC 5545 week
	// anchor (which would give the 29th from a Saturday).
	d, _ = Validate(&Result{Title: "x", Recurrence: Recurrence{Freq: ptr("WEEKLY"), Interval: ptr(2), ByDay: []string{"TU"}}}, req)
	if d.DueDate != "2026-12-22" {
		t.Fatalf("first occurrence ignores the interval: %q", d.DueDate)
	}
	d, _ = Validate(&Result{Title: "x", Recurrence: Recurrence{Freq: ptr("MONTHLY"), Interval: ptr(3)}}, req)
	if d.DueDate != "2026-12-19" {
		t.Fatalf("every 3 months from today: %q", d.DueDate)
	}
	// A mode without frequency is not a recurrence.
	d, _ = Validate(&Result{Title: "x", Recurrence: Recurrence{Mode: ptr("fixed")}}, req)
	if d.RRule != "" || d.RecurrenceMode != "" {
		t.Fatalf("mode alone: %+v", d)
	}
}

func TestRecurrenceRRule(t *testing.T) {
	cases := []struct {
		rec  Recurrence
		want string
	}{
		{Recurrence{Freq: ptr("DAILY")}, "FREQ=DAILY"},
		{Recurrence{Freq: ptr("DAILY"), Interval: ptr(1)}, "FREQ=DAILY"},
		{Recurrence{Freq: ptr("WEEKLY"), Interval: ptr(2), ByDay: []string{"TU"}}, "FREQ=WEEKLY;INTERVAL=2;BYDAY=TU"},
		{Recurrence{Freq: ptr("MONTHLY"), ByDay: []string{"MO"}, Nth: ptr(1)}, "FREQ=MONTHLY;BYDAY=1MO"},
		{Recurrence{Freq: ptr("MONTHLY"), ByDay: []string{"FR"}, Nth: ptr(-1)}, "FREQ=MONTHLY;BYDAY=-1FR"},
		{Recurrence{Freq: ptr("MONTHLY"), ByMonthDay: []int{-1}}, "FREQ=MONTHLY;BYMONTHDAY=-1"},
		{Recurrence{Freq: ptr("MONTHLY"), ByMonthDay: []int{28, 29, 30}, BySetPos: ptr(-1)}, "FREQ=MONTHLY;BYMONTHDAY=28,29,30;BYSETPOS=-1"},
		{Recurrence{Freq: ptr("YEARLY"), ByMonth: []int{3}, ByMonthDay: []int{3}}, "FREQ=YEARLY;BYMONTH=3;BYMONTHDAY=3"},
		{Recurrence{Freq: ptr("WEEKLY"), ByDay: []string{"SA"}, Count: ptr(5)}, "FREQ=WEEKLY;BYDAY=SA;COUNT=5"},
		{Recurrence{Freq: ptr("DAILY"), Until: ptr("2027-01-31")}, "FREQ=DAILY;UNTIL=20270131"},
		{Recurrence{}, ""},
	}
	for _, c := range cases {
		got, err := c.rec.RRule()
		if err != nil || got != c.want {
			t.Errorf("%+v -> %q %v, want %q", c.rec, got, err, c.want)
		}
		// Round trip.
		if c.want != "" {
			back, err := RecurrenceFromRRule(c.want, "")
			if err != nil {
				t.Errorf("parse %q: %v", c.want, err)
			} else if again, _ := back.RRule(); again != c.want {
				t.Errorf("round trip %q -> %q", c.want, again)
			}
		}
	}

	invalid := []Recurrence{
		// The value the LLM produced with the string format.
		{Freq: ptr("MONTHLY"), ByMonthDay: []int{-1000}},
		{Freq: ptr("HOURLY")},
		{Freq: ptr("WEEKLY"), ByDay: []string{"XX"}},
		{Freq: ptr("WEEKLY"), ByDay: []string{"MO"}, Nth: ptr(1)}, // rank needs MONTHLY/YEARLY
		{Freq: ptr("MONTHLY"), ByDay: []string{"MO"}, Nth: ptr(9)},
		{Freq: ptr("DAILY"), Interval: ptr(0)},
		{Freq: ptr("YEARLY"), ByMonth: []int{13}},
		{Freq: ptr("DAILY"), Count: ptr(3), Until: ptr("2027-01-01")},
		{Freq: ptr("DAILY"), Until: ptr("demain")},
	}
	for _, r := range invalid {
		if got, err := r.RRule(); err == nil {
			t.Errorf("%+v accepted as %q", r, got)
		}
	}
}

func TestValidateReminders(t *testing.T) {
	req := fixtureRequest(t, "x")
	d, w := Validate(&Result{Title: "x", DueDate: ptr("2026-12-20"), Reminders: []Reminder{{-15}, {-15}, {30}, {-99999}}}, req)
	if !slices.Equal(d.Reminders, []Reminder{{-15}}) || len(w) != 2 {
		t.Fatalf("reminders: %+v %v", d.Reminders, w)
	}
	_, w = Validate(&Result{Title: "x", Reminders: []Reminder{{-15}}}, req)
	if len(w) != 1 {
		t.Fatalf("a reminder without due date must be dropped: %v", w)
	}
	def := -10
	req.Context.DefaultReminder = &def
	d, _ = Validate(&Result{Title: "x", DueDate: ptr("2026-12-20"), DueTime: ptr("09:00")}, req)
	if !slices.Equal(d.Reminders, []Reminder{{-10}}) {
		t.Fatalf("default reminder for timed tasks: %+v", d.Reminders)
	}
	d, _ = Validate(&Result{Title: "x", DueDate: ptr("2026-12-20")}, req)
	if len(d.Reminders) != 0 {
		t.Fatalf("no default reminder without a time: %+v", d.Reminders)
	}
}

func TestValidateSubtasks(t *testing.T) {
	req := fixtureRequest(t, "x")
	subs := []Subtask{{Title: " Pain "}, {Title: ""}, {Title: "Lait", DueDate: ptr("2026-13-01")}, {Title: "Œufs", DueDate: ptr("2026-12-20")}}
	for i := 0; i < 40; i++ {
		subs = append(subs, Subtask{Title: "extra"})
	}
	d, w := Validate(&Result{Title: "Courses", Subtasks: subs}, req)
	if len(d.Subtasks) != maxSubtasks-1 { // one empty title skipped within the first 30
		t.Fatalf("subtasks capped: got %d", len(d.Subtasks))
	}
	if d.Subtasks[0].Title != "Pain" || d.Subtasks[1].DueDate != "" || d.Subtasks[2].DueDate != "2026-12-20" {
		t.Fatalf("subtasks: %+v", d.Subtasks[:3])
	}
	if !slices.ContainsFunc(w, func(s string) bool { return strings.Contains(s, "sous-tâches") }) {
		t.Fatalf("cap warning missing: %v", w)
	}
}

func TestCompareHelpers(t *testing.T) {
	if !sameRRule("BYDAY=MO;FREQ=WEEKLY", "RRULE:FREQ=WEEKLY;BYDAY=MO") {
		t.Fatal("rrule part order must not matter")
	}
	if sameRRule("FREQ=WEEKLY", "") || !sameRRule("", "") {
		t.Fatal("empty rrule comparison")
	}
	if looseText("Œufs !") != looseText("oeufs") {
		t.Fatal("loose text")
	}
}

func TestFrenchDateTime(t *testing.T) {
	loc, _ := time.LoadLocation("Europe/Paris")
	got := FrenchDateTime(time.Date(2026, 12, 19, 10, 0, 0, 0, loc))
	if got != "samedi 19 décembre 2026, 10:00" {
		t.Fatal(got)
	}
}

// RFC 5545 multi-line form ("DTSTART:...\nRRULE:...") must keep the rule.
func TestNormalizeRRuleMultiline(t *testing.T) {
	cases := map[string]string{
		"DTSTART:20261219T000000\nRRULE:FREQ=MONTHLY;BYMONTHDAY=1":                 "FREQ=MONTHLY;BYMONTHDAY=1",
		"DTSTART;TZID=Europe/Paris:20261219T090000\r\nRRULE:FREQ=DAILY;INTERVAL=4": "FREQ=DAILY;INTERVAL=4",
		"rrule:freq=monthly;bymonthday=-1":                                         "FREQ=MONTHLY;BYMONTHDAY=-1",
		"FREQ=WEEKLY;DTSTART=20261219T000000Z;BYDAY=MO":                            "FREQ=WEEKLY;BYDAY=MO",
	}
	for in, want := range cases {
		if got := normalizeRRule(in); got != want {
			t.Errorf("%q -> %q, want %q", in, got, want)
		}
	}
}

func TestRRuleStrictSyntax(t *testing.T) {
	loc, _ := time.LoadLocation("Europe/Paris")
	start := time.Date(2026, 12, 19, 0, 0, 0, 0, loc)
	valid := []string{
		"FREQ=DAILY", "FREQ=DAILY;INTERVAL=4", "FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR",
		"FREQ=MONTHLY;BYMONTHDAY=-1", "FREQ=MONTHLY;BYMONTHDAY=28,29,30;BYSETPOS=-1",
		"FREQ=MONTHLY;BYDAY=1MO", "FREQ=MONTHLY;BYDAY=-1FR", "FREQ=YEARLY;BYMONTH=3;BYMONTHDAY=3",
		"FREQ=WEEKLY;BYDAY=SA;COUNT=5", "FREQ=DAILY;UNTIL=20270131T000000Z", "FREQ=WEEKLY;WKST=MO;BYDAY=TU",
	}
	for _, r := range valid {
		if _, err := parseRRule(r, start); err != nil {
			t.Errorf("%s rejected: %v", r, err)
		}
	}
	invalid := []string{
		// Seen in eval-parse (gemini-3.5-flash-lite):
		`FREQ=MONTHLY;BYMONTHDAY=-1StringUtil.substringAfterLast(rrule, "=")`,
		"FREQ=DAILY;INTERVAL=14;BYDAY=SA;BYSETPOS=1;FREQ=WEEKLY;INTERVAL=2;BYDAY=SA;FREQ=DAILY;INTERVAL=14",
		// Other malformed rules.
		"BYDAY=MO", "FREQ=HOURLY", "FREQ=WEEKLY;BYDAY=XX", "FREQ=MONTHLY;BYMONTHDAY=32",
		"FREQ=MONTHLY;BYMONTHDAY=0", "FREQ=YEARLY;BYMONTH=13", "FREQ=DAILY;INTERVAL=0",
		"FREQ=DAILY;COUNT=3;UNTIL=20270101", "FREQ=DAILY;FOO=1", "FREQ=DAILY;", "FREQ=DAILY;BYHOUR=9",
	}
	for _, r := range invalid {
		if _, err := parseRRule(r, start); err == nil {
			t.Errorf("%q accepted", r)
		}
	}
}
