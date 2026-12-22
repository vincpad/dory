package parse

import (
	_ "embed"
	"fmt"
	"strings"
	"text/template"
	"time"
)

// The prompt is versioned with the code; any change must be followed by a
// (manual) `make eval-parse` run against the real provider.
//
//go:embed prompt.md
var promptSource string

var promptTemplate = template.Must(template.New("prompt").Parse(promptSource))

var (
	frenchWeekdays = []string{"dimanche", "lundi", "mardi", "mercredi", "jeudi", "vendredi", "samedi"}
	frenchMonths   = []string{"janvier", "février", "mars", "avril", "mai", "juin", "juillet", "août",
		"septembre", "octobre", "novembre", "décembre"}
)

type promptProject struct{ Name, Space string }

// SystemPrompt renders the instructions for req (context, reference date).
func SystemPrompt(req Request) (string, error) {
	now := req.Now.In(req.Location)
	spaceNames := map[string]string{}
	var spaces []string
	for _, s := range req.Context.Spaces {
		spaceNames[s.ID] = s.Name
		spaces = append(spaces, s.Name)
	}
	var projects []promptProject
	for _, p := range req.Context.Projects {
		if !p.IsInbox {
			projects = append(projects, promptProject{Name: p.Name, Space: spaceNames[p.SpaceID]})
		}
	}
	var labels []string
	for _, l := range req.Context.Labels {
		labels = append(labels, l.Name)
	}

	var b strings.Builder
	err := promptTemplate.Execute(&b, map[string]any{
		"NowLong":  FrenchDateTime(now),
		"Today":    now.Format(time.DateOnly),
		"Time":     now.Format("15:04"),
		"Timezone": req.Location.String(),
		"Spaces":   spaces,
		"Projects": projects,
		"Labels":   labels,
		"Multiple": req.Multiple || len(req.Audio) > 0,
		"Audio":    len(req.Audio) > 0,
	})
	return b.String(), err
}

// FrenchDateTime formats "samedi 19 décembre 2026, 10:00".
func FrenchDateTime(t time.Time) string {
	return fmt.Sprintf("%s %d %s %d, %s",
		frenchWeekdays[t.Weekday()], t.Day(), frenchMonths[t.Month()-1], t.Year(), t.Format("15:04"))
}
