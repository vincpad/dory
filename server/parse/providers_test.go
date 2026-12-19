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

	g := NewGemini("secret", "test-model").WithBaseURL(srv.URL)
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
		_, err := NewGemini("k", "m").WithBaseURL(srv.URL).Parse(context.Background(), req)
		srv.Close()
		if !errors.Is(err, c.want) {
			t.Errorf("HTTP %d %s: want %v, got %v", c.status, c.body, c.want, err)
		}
	}

	// Unreachable server.
	srv := httptest.NewServer(http.NotFoundHandler())
	srv.Close()
	if _, err := NewGemini("k", "m").WithBaseURL(srv.URL).Parse(context.Background(), req); !errors.Is(err, ErrUnavailable) {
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
	if err != nil || p.(*Gemini).model != DefaultGeminiModel {
		t.Fatalf("gemini default model: %v", err)
	}
	t.Setenv("LLM_PROVIDER", "openai")
	if _, err := NewFromEnv(); err == nil {
		t.Fatal("unknown provider must fail")
	}
}
