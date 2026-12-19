package parse

import (
	"fmt"
	"slices"
	"strconv"
	"strings"
	"time"

	"github.com/todo-kickoff/server/recurrence"
)

// Recurrence is the structured recurrence the LLM fills in. Enums and integers
// are constrained by the response schema, so the model cannot append text to
// a rule (seen with a free-form RRULE string: "BYDAY=1MO_OR_SIMILAR_WAIT…").
// The server builds the RFC 5545 RRULE from it.
type Recurrence struct {
	// DAILY, WEEKLY, MONTHLY or YEARLY; null when the task does not repeat.
	Freq     *string `json:"freq"`
	Interval *int    `json:"interval"`
	// Weekdays: MO, TU, WE, TH, FR, SA, SU.
	ByDay []string `json:"by_day"`
	// With MONTHLY/YEARLY: nth weekday of the month (1 = first, -1 = last).
	Nth        *int    `json:"nth"`
	ByMonthDay []int   `json:"by_month_day"`
	BySetPos   *int    `json:"by_set_pos"`
	ByMonth    []int   `json:"by_month"`
	Count      *int    `json:"count"`
	Until      *string `json:"until"`
	// fixed or after_completion.
	Mode *string `json:"mode"`
}

var (
	freqs    = []string{"DAILY", "WEEKLY", "MONTHLY", "YEARLY"}
	weekdays = []string{"MO", "TU", "WE", "TH", "FR", "SA", "SU"}
)

// IsSet reports whether the task repeats.
func (r Recurrence) IsSet() bool {
	return r.Freq != nil && strings.TrimSpace(*r.Freq) != ""
}

// RRule builds the rule ("FREQ=MONTHLY;BYDAY=1MO"). Values outside their
// domain are errors: the caller drops the recurrence with a warning.
func (r Recurrence) RRule() (string, error) {
	if !r.IsSet() {
		return "", nil
	}
	freq := strings.ToUpper(strings.TrimSpace(*r.Freq))
	if !slices.Contains(freqs, freq) {
		return "", fmt.Errorf("fréquence inconnue %q", *r.Freq)
	}
	parts := []string{"FREQ=" + freq}

	if r.Interval != nil && *r.Interval != 1 {
		if *r.Interval < 1 || *r.Interval > 999 {
			return "", fmt.Errorf("intervalle hors limites : %d", *r.Interval)
		}
		parts = append(parts, "INTERVAL="+strconv.Itoa(*r.Interval))
	}
	if len(r.ByMonth) > 0 {
		parts = append(parts, "BYMONTH="+joinInts(r.ByMonth))
	}
	if len(r.ByMonthDay) > 0 {
		parts = append(parts, "BYMONTHDAY="+joinInts(r.ByMonthDay))
	}
	if len(r.ByDay) > 0 {
		prefix := ""
		if r.Nth != nil && *r.Nth != 0 {
			if freq != "MONTHLY" && freq != "YEARLY" {
				return "", fmt.Errorf("rang de jour (%d) sans fréquence mensuelle ou annuelle", *r.Nth)
			}
			if *r.Nth < -5 || *r.Nth > 5 {
				return "", fmt.Errorf("rang de jour hors limites : %d", *r.Nth)
			}
			prefix = strconv.Itoa(*r.Nth)
		}
		days := make([]string, 0, len(r.ByDay))
		for _, d := range r.ByDay {
			d = strings.ToUpper(strings.TrimSpace(d))
			if !slices.Contains(weekdays, d) {
				return "", fmt.Errorf("jour inconnu %q", d)
			}
			days = append(days, prefix+d)
		}
		parts = append(parts, "BYDAY="+strings.Join(days, ","))
	}
	if r.BySetPos != nil && *r.BySetPos != 0 {
		parts = append(parts, "BYSETPOS="+strconv.Itoa(*r.BySetPos))
	}
	if r.Count != nil && *r.Count > 0 {
		parts = append(parts, "COUNT="+strconv.Itoa(*r.Count))
	}
	if r.Until != nil && *r.Until != "" {
		d, err := time.Parse(time.DateOnly, *r.Until)
		if err != nil {
			return "", fmt.Errorf("date de fin invalide %q", *r.Until)
		}
		parts = append(parts, "UNTIL="+d.Format("20060102"))
	}
	rule := strings.Join(parts, ";")
	// Same grammar as any stored rule (ranges, COUNT xor UNTIL…).
	if err := recurrence.CheckSyntax(rule); err != nil {
		return "", err
	}
	return rule, nil
}

// RecurrenceFromRRule is the inverse of RRule, for tests and the fake provider.
func RecurrenceFromRRule(rule, mode string) (Recurrence, error) {
	var r Recurrence
	rule = normalizeRRule(rule)
	if rule == "" {
		return r, nil
	}
	if err := recurrence.CheckSyntax(rule); err != nil {
		return r, err
	}
	for _, part := range strings.Split(rule, ";") {
		key, value, _ := strings.Cut(part, "=")
		switch key {
		case "FREQ":
			r.Freq = &value
		case "INTERVAL":
			n, _ := strconv.Atoi(value)
			r.Interval = &n
		case "BYMONTH":
			r.ByMonth = splitInts(value)
		case "BYMONTHDAY":
			r.ByMonthDay = splitInts(value)
		case "BYSETPOS":
			n, _ := strconv.Atoi(value)
			r.BySetPos = &n
		case "COUNT":
			n, _ := strconv.Atoi(value)
			r.Count = &n
		case "UNTIL":
			d, err := time.Parse("20060102", value[:8])
			if err != nil {
				return r, err
			}
			s := d.Format(time.DateOnly)
			r.Until = &s
		case "BYDAY":
			for _, d := range strings.Split(value, ",") {
				day := d[len(d)-2:]
				if prefix := d[:len(d)-2]; prefix != "" {
					n, _ := strconv.Atoi(prefix)
					if r.Nth != nil && *r.Nth != n {
						return r, fmt.Errorf("mixed weekday ranks in %q", value)
					}
					r.Nth = &n
				}
				r.ByDay = append(r.ByDay, day)
			}
		default:
			return r, fmt.Errorf("unsupported rrule part %s", key)
		}
	}
	if mode != "" {
		r.Mode = &mode
	}
	return r, nil
}

func joinInts(ns []int) string {
	s := make([]string, len(ns))
	for i, n := range ns {
		s[i] = strconv.Itoa(n)
	}
	return strings.Join(s, ",")
}

func splitInts(s string) []int {
	var out []int
	for _, v := range strings.Split(s, ",") {
		n, _ := strconv.Atoi(v)
		out = append(out, n)
	}
	return out
}
