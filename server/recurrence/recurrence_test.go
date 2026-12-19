package recurrence

import (
	"encoding/json"
	"os"
	"testing"
)

type fixture struct {
	Cases []struct {
		ID          string `json:"id"`
		RRule       string `json:"rrule"`
		Mode        string `json:"mode"`
		CatchUp     bool   `json:"catch_up"`
		DueDate     string `json:"due_date"`
		DueTime     string `json:"due_time"`
		CompletedOn string `json:"completed_on"`
		Today       string `json:"today"`
		Expected    struct {
			NextDueDate *string `json:"next_due_date"`
			RRule       string  `json:"rrule"`
		} `json:"expected"`
	} `json:"cases"`
}

// The shared table: the TypeScript and Kotlin implementations run it too.
func TestSharedFixtures(t *testing.T) {
	raw, err := os.ReadFile("../../shared/fixtures/recurrence.json")
	if err != nil {
		t.Fatal(err)
	}
	var f fixture
	if err := json.Unmarshal(raw, &f); err != nil {
		t.Fatal(err)
	}
	if len(f.Cases) < 25 {
		t.Fatalf("want at least 25 cases, got %d", len(f.Cases))
	}
	for _, c := range f.Cases {
		t.Run(c.ID, func(t *testing.T) {
			got, err := Next(Input{
				RRule: c.RRule, Mode: c.Mode, CatchUp: c.CatchUp,
				DueDate: c.DueDate, CompletedOn: c.CompletedOn, Today: c.Today,
			})
			if err != nil {
				t.Fatal(err)
			}
			if c.Expected.NextDueDate == nil {
				if !got.Ended {
					t.Fatalf("want the series to end, got %+v", got)
				}
				return
			}
			if got.Ended || got.NextDueDate != *c.Expected.NextDueDate || got.RRule != c.Expected.RRule {
				t.Fatalf("got next=%q rrule=%q ended=%v, want next=%q rrule=%q",
					got.NextDueDate, got.RRule, got.Ended, *c.Expected.NextDueDate, c.Expected.RRule)
			}
		})
	}
}

func TestFirstOccurrence(t *testing.T) {
	cases := map[[2]string]string{
		{"FREQ=WEEKLY;INTERVAL=2;BYDAY=TU", "2026-12-19"}: "2026-12-22",
		{"FREQ=WEEKLY;BYDAY=SA", "2026-12-19"}:            "2026-12-19", // today included
		{"FREQ=MONTHLY;BYMONTHDAY=-1", "2026-12-19"}:      "2026-12-31",
		{"FREQ=MONTHLY;BYDAY=1MO", "2026-12-19"}:          "2027-01-04",
		{"FREQ=MONTHLY;INTERVAL=3", "2026-12-19"}:         "2026-12-19",
		{"FREQ=DAILY;UNTIL=20261201", "2026-12-19"}:       "", // already over
	}
	for in, want := range cases {
		got, err := FirstOccurrence(in[0], in[1])
		if err != nil || got != want {
			t.Errorf("%v -> %q %v, want %q", in, got, err, want)
		}
	}
}

func TestNextErrors(t *testing.T) {
	for _, in := range []Input{
		{RRule: "FREQ=DAILY", DueDate: "nope", CompletedOn: "2026-12-19"},
		{RRule: "FREQ=DAILY", DueDate: "2026-12-19", CompletedOn: ""},
		{RRule: "NOT A RULE", DueDate: "2026-12-19", CompletedOn: "2026-12-19"},
	} {
		if _, err := Next(in); err == nil {
			t.Errorf("%+v accepted", in)
		}
	}
}

func TestIsOccurrence(t *testing.T) {
	cases := []struct {
		rule, date string
		want       bool
	}{
		{"FREQ=MONTHLY;BYDAY=1MO", "2027-01-04", true},
		{"FREQ=MONTHLY;BYDAY=1MO", "2026-12-21", false}, // a Monday, not the first one
		{"FREQ=WEEKLY;INTERVAL=2;BYDAY=TU", "2026-12-29", true},
		{"FREQ=WEEKLY;BYDAY=MO", "2026-12-22", false},
		{"FREQ=MONTHLY;BYMONTHDAY=-1", "2027-02-28", true},
		{"FREQ=MONTHLY;INTERVAL=3", "2026-12-19", true}, // no BY*: any day anchors
		{"FREQ=DAILY", "2026-12-19", true},
	}
	for _, c := range cases {
		if got := IsOccurrence(c.rule, c.date); got != c.want {
			t.Errorf("%s on %s: %v, want %v", c.rule, c.date, got, c.want)
		}
	}
}
