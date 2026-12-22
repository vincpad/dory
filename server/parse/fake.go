package parse

import (
	"bytes"
	"context"
	"regexp"
	"strings"
	"time"
	"unicode"
	"unicode/utf8"
)

// Fake is a deterministic, rule-based provider for tests and development: no
// network. It understands a small subset of French (relative days, weekdays,
// times, "urgent"/"important", "tous les …", "#project", "x : a, b et c") and
// two magic markers to simulate failures: "__fail__" and "__quota__".
type Fake struct{}

func (Fake) Name() string { return "fake" }

var (
	reTime      = regexp.MustCompile(`(?i)(?:à\s+)?\b(\d{1,2})\s*(?:h|:)\s*(\d{2})?\b`)
	reProject   = regexp.MustCompile(`#([\p{L}\p{N}_-]+)`)
	reLabel     = regexp.MustCompile(`@([\p{L}\p{N}_-]+)`)
	reSpaces    = regexp.MustCompile(`\s{2,}`)
	reListColon = regexp.MustCompile(`\s*:\s+`)
	reListSep   = regexp.MustCompile(`,|\set\s`)
	frenchDays  = []string{"dimanche", "lundi", "mardi", "mercredi", "jeudi", "vendredi", "samedi"}
	rruleByDays = []string{"SU", "MO", "TU", "WE", "TH", "FR", "SA"}
)

func (Fake) Parse(ctx context.Context, req Request) (*Result, error) {
	if err := ctx.Err(); err != nil {
		return nil, ErrUnavailable
	}
	text := strings.TrimSpace(req.Text)
	switch {
	case strings.Contains(text, "__fail__"):
		return nil, ErrUnavailable
	case strings.Contains(text, "__quota__"):
		return nil, ErrQuota
	}

	now := req.Now.In(req.Location)
	today := time.Date(now.Year(), now.Month(), now.Day(), 0, 0, 0, 0, req.Location)
	res := &Result{}
	rest := text

	// Subtasks: "title : a, b et c". A colon followed by a space never
	// belongs to a time ("14:30").
	if loc := reListColon.FindStringIndex(rest); loc != nil {
		for _, item := range reListSep.Split(rest[loc[1]:], -1) {
			if item = strings.TrimSpace(item); item != "" {
				res.Subtasks = append(res.Subtasks, Subtask{Title: capitalize(item)})
			}
		}
		rest = rest[:loc[0]]
	}

	lower := strings.ToLower(rest)
	setDate := func(d time.Time) {
		s := d.Format(time.DateOnly)
		res.DueDate = &s
	}
	remove := func(phrase string) {
		i := strings.Index(strings.ToLower(rest), phrase)
		if i >= 0 {
			rest = rest[:i] + rest[i+len(phrase):]
		}
	}

	// Recurrence.
	switch {
	case strings.Contains(lower, "tous les jours"):
		freq := "DAILY"
		res.Recurrence.Freq = &freq
		setDate(today)
		remove("tous les jours")
	default:
		for i, day := range frenchDays {
			phrase := "tous les " + day + "s"
			if strings.Contains(lower, phrase) {
				freq := "WEEKLY"
				res.Recurrence.Freq = &freq
				res.Recurrence.ByDay = []string{rruleByDays[i]}
				setDate(nextWeekday(today, time.Weekday(i), true))
				remove(phrase)
			}
		}
	}

	// Relative days (longest phrases first).
	lower = strings.ToLower(rest)
	switch {
	case strings.Contains(lower, "après-demain"):
		setDate(today.AddDate(0, 0, 2))
		remove("après-demain")
	case strings.Contains(lower, "aujourd'hui"):
		setDate(today)
		remove("aujourd'hui")
	case strings.Contains(lower, "demain"):
		setDate(today.AddDate(0, 0, 1))
		remove("demain")
	default:
		for i, day := range frenchDays {
			if res.DueDate == nil && regexp.MustCompile(`\b`+day+`\b`).MatchString(lower) {
				setDate(nextWeekday(today, time.Weekday(i), false))
				remove(day)
			}
		}
	}

	if m := reTime.FindStringSubmatchIndex(rest); m != nil {
		h := rest[m[2]:m[3]]
		mm := "00"
		if m[4] >= 0 {
			mm = rest[m[4]:m[5]]
		}
		t := leftPad(h) + ":" + mm
		res.DueTime = &t
		rest = rest[:m[0]] + rest[m[1]:]
	}

	lower = strings.ToLower(rest)
	switch {
	case strings.Contains(lower, "urgent"):
		p := 1
		res.Priority = &p
		remove("urgent")
	case strings.Contains(lower, "important"):
		p := 2
		res.Priority = &p
		remove("important")
	}

	if m := reProject.FindStringSubmatch(rest); m != nil {
		res.Project = &m[1]
		rest = strings.Replace(rest, m[0], "", 1)
	}
	for _, m := range reLabel.FindAllStringSubmatch(rest, -1) {
		res.Labels = append(res.Labels, m[1])
		rest = strings.Replace(rest, m[0], "", 1)
	}

	res.Title = capitalize(strings.Trim(reSpaces.ReplaceAllString(rest, " "), " ,.;-"))
	if res.Title == "" {
		res.Title = text
	}
	return res, nil
}

// nextWeekday returns the next given weekday after today (today included when
// inclusive).
func nextWeekday(today time.Time, wd time.Weekday, inclusive bool) time.Time {
	d := (int(wd) - int(today.Weekday()) + 7) % 7
	if d == 0 && !inclusive {
		d = 7
	}
	return today.AddDate(0, 0, d)
}

func leftPad(h string) string {
	if len(h) == 1 {
		return "0" + h
	}
	return h
}

func capitalize(s string) string {
	s = strings.TrimSpace(s)
	r, size := utf8.DecodeRuneInString(s)
	if r == utf8.RuneError {
		return s
	}
	return string(unicode.ToUpper(r)) + s[size:]
}

var (
	// Task boundaries in a dictation: end of sentence, ";" and a few
	// connectors. "x : a, b et c" (subtasks) is never split.
	reSegment = regexp.MustCompile(`(?i)\s*(?:[.;!?\n]+|\bpuis\b|\bensuite\b|\bet aussi\b|\bah et\b)\s*`)
	reFiller  = regexp.MustCompile(`(?i)^(?:(?:euh+|alors|bon|donc|ah|et|aussi|non|il faut que je)[\s,]+)+`)
)

// ParseMany splits the dictation on simple boundaries and parses each part.
func (f Fake) ParseMany(ctx context.Context, req Request) ([]*Result, error) {
	var out []*Result
	for _, part := range reSegment.Split(req.Text, -1) {
		part = strings.TrimSpace(reFiller.ReplaceAllString(strings.TrimSpace(part), ""))
		part = strings.TrimSpace(strings.TrimSuffix(part, " en fait"))
		if part == "" || strings.EqualFold(part, "rien") {
			continue
		}
		sub := req
		sub.Text = part
		res, err := f.Parse(ctx, sub)
		if err != nil {
			return nil, err
		}
		out = append(out, res)
	}
	return out, nil
}

// FakeAudioMarker starts the transcript embedded in a fake recording (tests):
// the bytes after it, up to the end or a NUL byte, are "heard".
const FakeAudioMarker = "FAKE:"

// FakeAudioDefault is what the fake "hears" in a real recording without
// marker, so the e-ink device can be tried against the dev stack.
const FakeAudioDefault = "Appeler le plombier mardi 9h. Acheter du pain demain."

// ParseAudio "transcribes" the marker text (or FakeAudioDefault) and parses
// it like a dictation. "__fail__" and "__quota__" work as for text.
func (f Fake) ParseAudio(ctx context.Context, req Request) (*AudioResult, error) {
	if len(req.Audio) == 0 {
		return &AudioResult{Tasks: []*Result{}}, nil
	}
	transcript := FakeAudioDefault
	if i := bytes.Index(req.Audio, []byte(FakeAudioMarker)); i >= 0 {
		rest := req.Audio[i+len(FakeAudioMarker):]
		if j := bytes.IndexByte(rest, 0); j >= 0 {
			rest = rest[:j]
		}
		transcript = strings.TrimSpace(string(rest))
	}
	sub := req
	sub.Text = transcript
	sub.Audio = nil
	tasks, err := f.ParseMany(ctx, sub)
	if err != nil {
		return nil, err
	}
	if tasks == nil {
		tasks = []*Result{}
	}
	return &AudioResult{Transcript: transcript, Tasks: tasks}, nil
}
