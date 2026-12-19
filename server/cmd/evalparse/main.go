// Command evalparse replays shared/fixtures/parse_cases.json against the real
// LLM provider and prints the success rate. MANUAL ONLY: it consumes quota.
//
//	make eval-parse            (reads GEMINI_API_KEY / GEMINI_MODEL from .env)
package main

import (
	"context"
	"encoding/json"
	"flag"
	"fmt"
	"os"
	"strings"
	"time"

	"github.com/todo-kickoff/server/parse"
)

func main() {
	cases := flag.String("cases", "../shared/fixtures/parse_cases.json", "fixture file")
	only := flag.String("only", "", "comma-separated case ids or tags to run")
	delay := flag.Duration("delay", 4*time.Second, "pause between calls (free-tier rate limits)")
	minRate := flag.Float64("min", 90, "exit with status 1 below this success rate (%)")
	retries := flag.Int("retries", 1, "retries after a transient provider error (not quota)")
	retryPause := flag.Duration("retry-pause", 10*time.Second, "pause before a retry")
	noFallback := flag.Bool("no-fallback", false, "evaluate the main model alone (no fallback model)")
	flag.Parse()

	if os.Getenv("GEMINI_API_KEY") == "" {
		fail("GEMINI_API_KEY is not set (add it to .env)")
	}
	fallback := parse.FallbackModelFromEnv()
	if *noFallback {
		fallback = ""
	}
	provider := parse.NewGemini(os.Getenv("GEMINI_API_KEY"), os.Getenv("GEMINI_MODEL"), fallback)
	file, err := parse.LoadCases(*cases)
	if err != nil {
		fail(err.Error())
	}
	model := os.Getenv("GEMINI_MODEL")
	if model == "" {
		model = parse.DefaultGeminiModel
	}
	fb := fallback
	if fb == "" {
		fb = "none"
	}
	fmt.Printf("eval-parse: %d cases + %d multi-task dictations, model %s (fallback %s), now %s %s\n\n",
		len(file.Cases), len(file.MultiCases), model, fb, file.Now, file.Timezone)

	filter := map[string]bool{}
	for _, s := range strings.Split(*only, ",") {
		if s = strings.TrimSpace(s); s != "" {
			filter[s] = true
		}
	}

	svc := &parse.Service{Provider: provider}
	run, passed := 0, 0
	byTag := map[string][2]int{}
	for _, c := range file.Cases {
		if len(filter) > 0 && !filter[c.ID] && !anyTag(c.Tags, filter) {
			continue
		}
		if run > 0 {
			time.Sleep(*delay)
		}
		run++
		req, err := file.Request(c)
		if err != nil {
			fail(err.Error())
		}
		resp := svc.Run(context.Background(), req)
		var notes []string
		for attempt := 1; attempt <= *retries && resp.Status != "ok" && resp.Error != "quota"; attempt++ {
			notes = append(notes, fmt.Sprintf("attempt %d: %s", attempt, resp.Detail))
			time.Sleep(*retryPause)
			resp = svc.Run(context.Background(), req)
		}
		var diffs []string
		if resp.Status != "ok" {
			diffs = []string{fmt.Sprintf("provider error: %s: %s", resp.Error, resp.Detail)}
		} else {
			diffs = parse.Compare(c.Expected, resp.Draft, file.Context)
		}
		ok := len(diffs) == 0
		if ok {
			passed++
		}
		for _, tag := range c.Tags {
			counts := byTag[tag]
			counts[1]++
			if ok {
				counts[0]++
			}
			byTag[tag] = counts
		}
		status := "PASS"
		if !ok {
			status = "FAIL"
		}
		if ok && len(notes) > 0 {
			status = "PASS*"
		}
		fmt.Printf("%s  %-32s %q\n", status, c.ID, c.Text)
		if resp.Raw != nil && resp.Raw.Model != model {
			fmt.Printf("      answered by fallback model %s\n", resp.Raw.Model)
		}
		for _, n := range notes {
			fmt.Printf("      retried after transient error (%s)\n", n)
		}
		for _, d := range diffs {
			fmt.Printf("      %s\n", d)
		}
		if resp.Status == "ok" && !ok {
			fmt.Printf("      draft: title=%q date=%q time=%q prio=%d rrule=%q mode=%q\n",
				resp.Draft.Title, resp.Draft.DueDate, resp.Draft.DueTime, resp.Draft.Priority,
				resp.Draft.RRule, resp.Draft.RecurrenceMode)
			for _, w := range resp.Warnings {
				fmt.Printf("      warning: %s\n", w)
			}
			if raw, err := json.Marshal(resp.Raw); err == nil {
				fmt.Printf("      llm output: %s\n", raw)
			}
		}
		if resp.Error == "quota" {
			fmt.Println("\nquota exceeded: stopping")
			break
		}
	}

	for _, c := range file.MultiCases {
		if len(filter) > 0 && !filter[c.ID] && !anyTag(c.Tags, filter) {
			continue
		}
		if run > 0 {
			time.Sleep(*delay)
		}
		run++
		req, err := file.Request(parse.Case{Text: c.Text})
		if err != nil {
			fail(err.Error())
		}
		resp := svc.RunMany(context.Background(), req)
		for attempt := 1; attempt <= *retries && resp.Status != "ok" && resp.Error != "quota"; attempt++ {
			fmt.Printf("      retried after transient error (attempt %d: %s)\n", attempt, resp.Detail)
			time.Sleep(*retryPause)
			resp = svc.RunMany(context.Background(), req)
		}
		var diffs []string
		if resp.Status != "ok" {
			diffs = []string{fmt.Sprintf("provider error: %s: %s", resp.Error, resp.Detail)}
		} else {
			diffs = parse.CompareMany(c.Expected, resp.Items, file.Context)
		}
		ok := len(diffs) == 0
		if ok {
			passed++
		}
		for _, tag := range c.Tags {
			counts := byTag[tag]
			counts[1]++
			if ok {
				counts[0]++
			}
			byTag[tag] = counts
		}
		status := "PASS"
		if !ok {
			status = "FAIL"
		}
		fmt.Printf("%s  %-32s %q\n", status, c.ID, c.Text)
		for _, d := range diffs {
			fmt.Printf("      %s\n", d)
		}
		if !ok && resp.Status == "ok" {
			for i, it := range resp.Items {
				raw, _ := json.Marshal(it.Raw)
				fmt.Printf("      task %d llm output: %s\n", i+1, raw)
			}
		}
		if resp.Error == "quota" {
			fmt.Println("\nquota exceeded: stopping")
			break
		}
	}

	if run == 0 {
		fail("no case selected")
	}
	rate := 100 * float64(passed) / float64(run)
	fmt.Printf("\nby tag:\n")
	for tag, counts := range byTag {
		fmt.Printf("  %-18s %d/%d\n", tag, counts[0], counts[1])
	}
	fmt.Printf("\nresult: %d/%d passed (%.1f %%), target %.0f %%\n", passed, run, rate, *minRate)
	if rate < *minRate {
		os.Exit(1)
	}
}

func anyTag(tags []string, filter map[string]bool) bool {
	for _, t := range tags {
		if filter[t] {
			return true
		}
	}
	return false
}

func fail(msg string) {
	fmt.Fprintln(os.Stderr, "eval-parse:", msg)
	os.Exit(2)
}
