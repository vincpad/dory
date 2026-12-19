package recurrence

import (
	"fmt"
	"regexp"
	"strconv"
	"strings"
)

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

// CheckSyntax is stricter than rrule-go, which silently accepts repeated
// or garbled parts (seen from the LLM: three FREQ in one rule, or code
// appended to a value).
func CheckSyntax(rule string) error {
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
