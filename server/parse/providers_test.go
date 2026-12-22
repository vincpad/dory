package parse

import (
	"context"
	"encoding/json"
	"errors"
	"io"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
)

func TestFakeProvider(t *testing.T) {
	req := fixtureRequest(t, "")
	cases := []struct {
		text  string
		check func(*Draft) bool
	}{
		{"appeler le plombier demain 9h urgent", func(d *Draft) bool {
			return d.Title == "Appeler le plombier" && d.DueDate == "2026-12-20" && d.DueTime == "09:00" && d.Priority == 1
		}},
		{"réunion mardi à 14:30 #client-durand", func(d *Draft) bool {
			return d.Title == "Réunion" && d.DueDate == "2026-12-22" && d.DueTime == "14:30"
		}},
		{"préparer la valise : passeport, chargeur et maillot", func(d *Draft) bool {
			return d.Title == "Préparer la valise" && len(d.Subtasks) == 3 && d.Subtasks[2].Title == "Maillot"
		}},
		{"tous les lundis sortir les poubelles", func(d *Draft) bool {
			return d.RRule == "FREQ=WEEKLY;BYDAY=MO" && d.DueDate == "2026-12-21" && d.Title == "Sortir les poubelles"
		}},
		{"samedi ranger", func(d *Draft) bool { return d.DueDate == "2026-12-26" }}, // never today
		{"aujourd'hui lire @téléphone", func(d *Draft) bool {
			return d.DueDate == "2026-12-19" && len(d.Labels) == 1 && d.Title == "Lire"
		}},
	}
	for _, c := range cases {
		req.Text = c.text
		res, err := Fake{}.Parse(context.Background(), req)
		if err != nil {
			t.Fatal(err)
		}
		d, _ := Validate(res, req)
		if !c.check(d) {
			t.Errorf("%q -> %+v", c.text, d)
		}
	}

	for text, want := range map[string]error{"__fail__ x": ErrUnavailable, "x __quota__": ErrQuota} {
		req.Text = text
		if _, err := (Fake{}).Parse(context.Background(), req); !errors.Is(err, want) {
			t.Errorf("%q: want %v, got %v", text, want, err)
		}
	}
}

func TestGeminiRequestAndResponse(t *testing.T) {
	var got map[string]any
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.Header.Get("x-goog-api-key") != "secret" {
			t.Errorf("api key header missing")
		}
		if !strings.HasSuffix(r.URL.Path, "/models/test-model:generateContent") {
			t.Errorf("path %s", r.URL.Path)
		}
		body, _ := io.ReadAll(r.Body)
		_ = json.Unmarshal(body, &got)
		answer := `{"title":"Appeler le plombier","due_date":"2026-12-22","due_time":"09:00","priority":1,` +
			`"space":"Perso","project":null,"labels":[],"recurrence":{"rrule":null,"mode":null},"reminders":[],"subtasks":[]}`
		_ = json.NewEncoder(w).Encode(map[string]any{
			"candidates": []any{map[string]any{"content": map[string]any{"parts": []any{map[string]any{"text": answer}}}}},
		})
	}))
	defer srv.Close()

	g := NewGemini("secret", "test-model", "").WithBaseURL(srv.URL)
	req := fixtureRequest(t, "appeler le plombier mardi 9h urgent")
	res, err := g.Parse(context.Background(), req)
	if err != nil {
		t.Fatal(err)
	}
	if res.Title != "Appeler le plombier" || *res.Priority != 1 {
		t.Fatalf("result: %+v", res)
	}

	cfg := got["generationConfig"].(map[string]any)
	if cfg["responseMimeType"] != "application/json" || cfg["responseSchema"] == nil {
		t.Fatalf("structured output not requested: %v", cfg)
	}
	system := got["systemInstruction"].(map[string]any)["parts"].([]any)[0].(map[string]any)["text"].(string)
	for _, want := range []string{"samedi 19 décembre 2026, 10:00", "Client Durand (espace Pro)", "téléphone", "Europe/Paris"} {
		if !strings.Contains(system, want) {
			t.Errorf("system prompt lacks %q", want)
		}
	}
	if strings.Contains(system, "Boîte de réception (espace") {
		t.Error("inboxes must not be listed as projects")
	}
	user := got["contents"].([]any)[0].(map[string]any)["parts"].([]any)[0].(map[string]any)["text"]
	if user != "appeler le plombier mardi 9h urgent" {
		t.Errorf("user text %v", user)
	}
}

func TestGeminiErrors(t *testing.T) {
	cases := []struct {
		status int
		body   string
		want   error
	}{
		{http.StatusTooManyRequests, `{"error":{"status":"RESOURCE_EXHAUSTED"}}`, ErrQuota},
		{http.StatusServiceUnavailable, `overloaded`, ErrUnavailable},
		{http.StatusBadRequest, `{"error":{"message":"bad model"}}`, ErrUnavailable},
		{http.StatusOK, `{"candidates":[]}`, ErrUnavailable},
		{http.StatusOK, `{"candidates":[{"content":{"parts":[{"text":"pas du json"}]}}]}`, ErrUnavailable},
	}
	req := fixtureRequest(t, "x")
	for _, c := range cases {
		srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
			w.WriteHeader(c.status)
			_, _ = w.Write([]byte(c.body))
		}))
		_, err := NewGemini("k", "m", "").WithRetryDelay(0).WithBaseURL(srv.URL).Parse(context.Background(), req)
		srv.Close()
		if !errors.Is(err, c.want) {
			t.Errorf("HTTP %d %s: want %v, got %v", c.status, c.body, c.want, err)
		}
	}

	// Unreachable server.
	srv := httptest.NewServer(http.NotFoundHandler())
	srv.Close()
	if _, err := NewGemini("k", "m", "").WithRetryDelay(0).WithBaseURL(srv.URL).Parse(context.Background(), req); !errors.Is(err, ErrUnavailable) {
		t.Errorf("unreachable: %v", err)
	}
}

func TestNewFromEnv(t *testing.T) {
	t.Setenv("LLM_PROVIDER", "")
	if p, err := NewFromEnv(); err != nil || p.Name() != "fake" {
		t.Fatalf("default must be fake: %v %v", p, err)
	}
	t.Setenv("LLM_PROVIDER", "gemini")
	t.Setenv("GEMINI_API_KEY", "")
	if _, err := NewFromEnv(); err == nil {
		t.Fatal("gemini without key must fail")
	}
	t.Setenv("GEMINI_API_KEY", "k")
	t.Setenv("GEMINI_MODEL", "")
	p, err := NewFromEnv()
	if err != nil || p.(*Gemini).model != DefaultGeminiModel || p.(*Gemini).fallback != DefaultGeminiFallbackModel {
		t.Fatalf("gemini default model: %v", err)
	}
	t.Setenv("LLM_PROVIDER", "openai")
	if _, err := NewFromEnv(); err == nil {
		t.Fatal("unknown provider must fail")
	}
}

// fakeGemini answers per model with a scripted list of HTTP statuses
// (the last one repeats) and counts the calls.
type fakeGemini struct {
	script map[string][]int
	calls  map[string]int
}

func (f *fakeGemini) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	model := strings.TrimSuffix(r.URL.Path[strings.LastIndex(r.URL.Path, "/")+1:], ":generateContent")
	n := f.calls[model]
	f.calls[model]++
	statuses := f.script[model]
	status := statuses[min(n, len(statuses)-1)]
	if status != http.StatusOK {
		w.WriteHeader(status)
		_, _ = w.Write([]byte(`{"error":{"message":"high demand"}}`))
		return
	}
	_ = json.NewEncoder(w).Encode(map[string]any{"candidates": []any{map[string]any{
		"content": map[string]any{"parts": []any{map[string]any{"text": `{"title":"ok ` + model + `"}`}}}}}})
}

func TestGeminiRetryAndFallback(t *testing.T) {
	req := fixtureRequest(t, "x")
	cases := []struct {
		name      string
		main, fb  []int
		wantModel string
		wantErr   error
		wantCalls map[string]int
	}{
		{"503 then ok: retried on the same model", []int{503, 200}, []int{200}, "main", nil,
			map[string]int{"main": 2}},
		{"503 twice: fallback answers", []int{503}, []int{200}, "fb", nil,
			map[string]int{"main": 2, "fb": 1}},
		{"quota: fallback right away (quotas are per model)", []int{429}, []int{200}, "fb", nil,
			map[string]int{"main": 1, "fb": 1}},
		{"quota on both", []int{429}, []int{429}, "", ErrQuota,
			map[string]int{"main": 1, "fb": 1}},
		{"overloaded everywhere", []int{503}, []int{503}, "", ErrUnavailable,
			map[string]int{"main": 2, "fb": 1}},
		{"bad request: no retry, no fallback", []int{400}, []int{200}, "", ErrUnavailable,
			map[string]int{"main": 1}},
	}
	for _, c := range cases {
		t.Run(c.name, func(t *testing.T) {
			f := &fakeGemini{script: map[string][]int{"main": c.main, "fb": c.fb}, calls: map[string]int{}}
			srv := httptest.NewServer(f)
			defer srv.Close()
			res, err := NewGemini("k", "main", "fb").WithBaseURL(srv.URL).WithRetryDelay(0).Parse(context.Background(), req)
			if c.wantErr != nil {
				if !errors.Is(err, c.wantErr) {
					t.Fatalf("want %v, got %v", c.wantErr, err)
				}
			} else if err != nil || res.Model != c.wantModel || res.Title != "ok "+c.wantModel {
				t.Fatalf("want answer from %s, got %+v %v", c.wantModel, res, err)
			}
			for model, n := range c.wantCalls {
				if f.calls[model] != n {
					t.Errorf("%s called %d times, want %d (all: %v)", model, f.calls[model], n, f.calls)
				}
			}
			if len(f.calls) != len(c.wantCalls) {
				t.Errorf("unexpected calls: %v", f.calls)
			}
		})
	}
}

func TestFallbackModelFromEnv(t *testing.T) {
	for env, want := range map[string]string{"": DefaultGeminiFallbackModel, "none": "", "NONE": "", "gemini-x": "gemini-x"} {
		t.Setenv("GEMINI_FALLBACK_MODEL", env)
		if got := FallbackModelFromEnv(); got != want {
			t.Errorf("%q -> %q, want %q", env, got, want)
		}
	}
	if NewGemini("k", "same", "same").fallback != "" {
		t.Error("a fallback equal to the main model is useless")
	}
}

func TestFakeParseMany(t *testing.T) {
	req := fixtureRequest(t, "euh alors acheter du pain demain. Appeler maman puis préparer la valise : passeport, chargeur et maillot ; ah et réserver le taxi samedi")
	results, err := Fake{}.ParseMany(context.Background(), req)
	if err != nil {
		t.Fatal(err)
	}
	var titles []string
	for _, r := range results {
		titles = append(titles, r.Title)
	}
	want := []string{"Acheter du pain", "Appeler maman", "Préparer la valise", "Réserver le taxi"}
	if strings.Join(titles, "|") != strings.Join(want, "|") {
		t.Fatalf("titles %q, want %q", titles, want)
	}
	if len(results[2].Subtasks) != 3 || *results[0].DueDate != "2026-12-20" || *results[3].DueDate != "2026-12-26" {
		t.Fatalf("details lost: %+v", results)
	}
	req.Text = "euh non rien"
	if results, _ := (Fake{}).ParseMany(context.Background(), req); len(results) != 0 {
		t.Fatalf("no task expected, got %d", len(results))
	}
	req.Text = "lire. __fail__"
	if _, err := (Fake{}).ParseMany(context.Background(), req); !errors.Is(err, ErrUnavailable) {
		t.Fatalf("failure marker: %v", err)
	}
}

func TestGeminiParseMany(t *testing.T) {
	var got map[string]any
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		body, _ := io.ReadAll(r.Body)
		_ = json.Unmarshal(body, &got)
		answer := `{"tasks":[{"title":"Acheter du pain"},{"title":"Appeler maman","due_date":"2026-12-20"}]}`
		_ = json.NewEncoder(w).Encode(map[string]any{
			"candidates": []any{map[string]any{"content": map[string]any{"parts": []any{map[string]any{"text": answer}}}}},
		})
	}))
	defer srv.Close()

	req := fixtureRequest(t, "acheter du pain et appeler maman demain")
	results, err := NewGemini("k", "m", "").WithBaseURL(srv.URL).ParseMany(context.Background(), req)
	if err != nil || len(results) != 2 || results[1].Title != "Appeler maman" || results[0].Model != "m" {
		t.Fatalf("results %+v %v", results, err)
	}
	system := got["systemInstruction"].(map[string]any)["parts"].([]any)[0].(map[string]any)["text"].(string)
	if !strings.Contains(system, "plusieurs") || !strings.Contains(system, `{"tasks": [...]}`) {
		t.Error("multi-task instructions missing from the prompt")
	}
	schema := got["generationConfig"].(map[string]any)["responseSchema"].(map[string]any)
	if _, ok := schema["properties"].(map[string]any)["tasks"]; !ok {
		t.Errorf("multi-task schema not used: %v", schema)
	}

	// Single-task prompts do not mention the multi-task mode.
	single, _ := SystemPrompt(req)
	if strings.Contains(single, "Découpage") {
		t.Error("single-task prompt contains the multi-task section")
	}
}

func TestFakeParseAudio(t *testing.T) {
	req := fixtureRequest(t, "")
	req.Audio = append([]byte("RIFF....WAVEdata"), []byte(FakeAudioMarker+"Acheter du pain demain. Appeler maman.\x00\x01\x02")...)
	out, err := Fake{}.ParseAudio(context.Background(), req)
	if err != nil {
		t.Fatal(err)
	}
	if out.Transcript != "Acheter du pain demain. Appeler maman." || len(out.Tasks) != 2 || out.Tasks[1].Title != "Appeler maman" {
		t.Fatalf("got %+v", out)
	}
	// A real recording (no marker) is "heard" as the default sentence.
	req.Audio = []byte("RIFF....WAVEdata\x00\x10\x20")
	out, err = Fake{}.ParseAudio(context.Background(), req)
	if err != nil || out.Transcript != FakeAudioDefault || len(out.Tasks) != 2 {
		t.Fatalf("default: %+v %v", out, err)
	}
	req.Audio = []byte(FakeAudioMarker + "__quota__")
	if _, err := (Fake{}).ParseAudio(context.Background(), req); !errors.Is(err, ErrQuota) {
		t.Fatalf("quota marker: %v", err)
	}
}

func TestGeminiParseAudio(t *testing.T) {
	var got map[string]any
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		body, _ := io.ReadAll(r.Body)
		_ = json.Unmarshal(body, &got)
		answer := `{"transcript":"Acheter du pain demain.","tasks":[{"title":"Acheter du pain","due_date":"2026-12-20"}]}`
		_ = json.NewEncoder(w).Encode(map[string]any{
			"candidates": []any{map[string]any{"content": map[string]any{"parts": []any{map[string]any{"text": answer}}}}},
		})
	}))
	defer srv.Close()

	req := fixtureRequest(t, "")
	req.Audio = []byte("RIFFfake-wav")
	out, err := NewGemini("k", "m", "").WithBaseURL(srv.URL).ParseAudio(context.Background(), req)
	if err != nil || out.Transcript != "Acheter du pain demain." || len(out.Tasks) != 1 || out.Tasks[0].Model != "m" {
		t.Fatalf("out %+v %v", out, err)
	}
	part := got["contents"].([]any)[0].(map[string]any)["parts"].([]any)[0].(map[string]any)
	inline, ok := part["inline_data"].(map[string]any)
	if !ok || inline["mime_type"] != "audio/wav" || inline["data"] != "UklGRmZha2Utd2F2" {
		t.Fatalf("audio not sent inline: %v", part)
	}
	if _, hasText := part["text"]; hasText {
		t.Error("empty text part sent next to the audio")
	}
	schema := got["generationConfig"].(map[string]any)["responseSchema"].(map[string]any)
	if _, ok := schema["properties"].(map[string]any)["transcript"]; !ok {
		t.Errorf("audio schema not used: %v", schema)
	}
	system := got["systemInstruction"].(map[string]any)["parts"].([]any)[0].(map[string]any)["text"].(string)
	if !strings.Contains(system, "Enregistrement audio") || !strings.Contains(system, "Découpage") {
		t.Error("audio instructions missing from the prompt")
	}
	// Text prompts are unchanged by the audio section.
	req.Audio = nil
	req.Multiple = true
	text, _ := SystemPrompt(req)
	if strings.Contains(text, "Enregistrement audio") {
		t.Error("text dictation prompt contains the audio section")
	}
}
