package parse

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"strings"
	"time"
)

// DefaultGeminiModel is used when GEMINI_MODEL is empty. Checked on
// ai.google.dev (2026-12-19): stable, free tier, structured outputs.
const DefaultGeminiModel = "gemini-3.5-flash-lite"

// DefaultGeminiFallbackModel answers when the main model is overloaded or out
// of quota (free-tier quotas are per model). GEMINI_FALLBACK_MODEL=none
// disables it.
const DefaultGeminiFallbackModel = "gemini-3.1-flash-lite"

const (
	geminiBaseURL = "https://generativelanguage.googleapis.com/v1beta"
	// Each HTTP call; the whole Parse is bounded by the caller's context.
	attemptTimeout = 8 * time.Second
	// An audio call uploads and transcribes up to 60 s of recording.
	audioAttemptTimeout = 30 * time.Second
	retryDelay          = 1500 * time.Millisecond
)

// Gemini calls the Gemini API generateContent endpoint with a JSON response
// schema. Free tier: requests may be used by Google to improve its products.
//
// On a transient failure (5xx such as "high demand", timeout, unreadable
// output) it retries the main model once, then tries the fallback model,
// which is also tried right away when the main model is out of quota.
type Gemini struct {
	apiKey   string
	model    string
	fallback string
	baseURL  string
	client   *http.Client
	delay    time.Duration
}

// NewGemini returns a client for model, with an optional fallback model ("" =
// none).
func NewGemini(apiKey, model, fallback string) *Gemini {
	if model == "" {
		model = DefaultGeminiModel
	}
	if fallback == model {
		fallback = ""
	}
	return &Gemini{apiKey: apiKey, model: model, fallback: fallback, baseURL: geminiBaseURL,
		client: &http.Client{}, delay: retryDelay}
}

// WithBaseURL points the client at another endpoint (tests).
func (g *Gemini) WithBaseURL(u string) *Gemini {
	c := *g
	c.baseURL = strings.TrimSuffix(u, "/")
	return &c
}

// WithRetryDelay changes the pause before the retry (tests).
func (g *Gemini) WithRetryDelay(d time.Duration) *Gemini {
	c := *g
	c.delay = d
	return &c
}

func (g *Gemini) Name() string { return "gemini" }

// responseSchema mirrors docs/SPECS.md § Ajout en langage naturel (OpenAPI
// subset accepted by generationConfig.responseSchema).
var responseSchema = map[string]any{
	"type": "OBJECT",
	"properties": map[string]any{
		"title":    map[string]any{"type": "STRING"},
		"due_date": map[string]any{"type": "STRING", "nullable": true, "description": "YYYY-MM-DD"},
		"due_time": map[string]any{"type": "STRING", "nullable": true, "description": "HH:MM, 24 h"},
		"priority": map[string]any{"type": "INTEGER", "nullable": true, "description": "1 (urgent) to 4"},
		"space":    map[string]any{"type": "STRING", "nullable": true},
		"project":  map[string]any{"type": "STRING", "nullable": true},
		"labels":   map[string]any{"type": "ARRAY", "items": map[string]any{"type": "STRING"}},
		// Structured instead of a free RRULE string: enums and integers stop
		// the model from appending text to the rule.
		"recurrence": map[string]any{
			"type": "OBJECT",
			"properties": map[string]any{
				"freq":     map[string]any{"type": "STRING", "nullable": true, "enum": freqs},
				"interval": map[string]any{"type": "INTEGER", "nullable": true},
				"by_day": map[string]any{
					"type": "ARRAY", "items": map[string]any{"type": "STRING", "enum": weekdays},
				},
				"nth":          map[string]any{"type": "INTEGER", "nullable": true, "description": "1 = first, -1 = last weekday of the month"},
				"by_month_day": map[string]any{"type": "ARRAY", "items": map[string]any{"type": "INTEGER"}},
				"by_set_pos":   map[string]any{"type": "INTEGER", "nullable": true},
				"by_month":     map[string]any{"type": "ARRAY", "items": map[string]any{"type": "INTEGER"}},
				"count":        map[string]any{"type": "INTEGER", "nullable": true},
				"until":        map[string]any{"type": "STRING", "nullable": true, "description": "YYYY-MM-DD"},
				"mode":         map[string]any{"type": "STRING", "nullable": true, "enum": []string{modeFixed, modeAfter}},
			},
			"propertyOrdering": []string{"freq", "interval", "by_day", "nth", "by_month_day", "by_set_pos",
				"by_month", "count", "until", "mode"},
		},
		"reminders": map[string]any{
			"type": "ARRAY",
			"items": map[string]any{
				"type":       "OBJECT",
				"properties": map[string]any{"offset_minutes": map[string]any{"type": "INTEGER"}},
				"required":   []string{"offset_minutes"},
			},
		},
		"subtasks": map[string]any{
			"type": "ARRAY",
			"items": map[string]any{
				"type": "OBJECT",
				"properties": map[string]any{
					"title":    map[string]any{"type": "STRING"},
					"due_date": map[string]any{"type": "STRING", "nullable": true},
				},
				"required": []string{"title"},
			},
		},
	},
	"required": []string{"title"},
	"propertyOrdering": []string{"title", "due_date", "due_time", "priority", "space", "project",
		"labels", "recurrence", "reminders", "subtasks"},
}

// audioResponseSchema: what was heard, then the tasks (transcript first so the
// model transcribes before it extracts).
var audioResponseSchema = map[string]any{
	"type": "OBJECT",
	"properties": map[string]any{
		"transcript": map[string]any{"type": "STRING"},
		"tasks":      map[string]any{"type": "ARRAY", "items": responseSchema},
	},
	"required":         []string{"transcript", "tasks"},
	"propertyOrdering": []string{"transcript", "tasks"},
}

// multiResponseSchema wraps the task schema for a multi-task dictation.
var multiResponseSchema = map[string]any{
	"type": "OBJECT",
	"properties": map[string]any{
		"tasks": map[string]any{"type": "ARRAY", "items": responseSchema},
	},
	"required": []string{"tasks"},
}

type geminiPart struct {
	Text       string        `json:"text,omitempty"`
	InlineData *geminiInline `json:"inline_data,omitempty"`
}

// geminiInline carries a small file (the recording) in the request itself.
type geminiInline struct {
	MimeType string `json:"mime_type"`
	Data     []byte `json:"data"` // base64 in JSON
}

type geminiContent struct {
	Role  string       `json:"role,omitempty"`
	Parts []geminiPart `json:"parts"`
}

type geminiResponse struct {
	Candidates []struct {
		Content      geminiContent `json:"content"`
		FinishReason string        `json:"finishReason"`
	} `json:"candidates"`
}

func (g *Gemini) Parse(ctx context.Context, req Request) (*Result, error) {
	var res Result
	model, err := g.generate(ctx, req, responseSchema, func(text string) error {
		return json.Unmarshal([]byte(text), &res)
	})
	if err != nil {
		return nil, err
	}
	res.Model = model
	return &res, nil
}

// ParseMany extracts every task of a dictation ({"tasks": [...]}).
func (g *Gemini) ParseMany(ctx context.Context, req Request) ([]*Result, error) {
	req.Multiple = true
	var out struct {
		Tasks []*Result `json:"tasks"`
	}
	model, err := g.generate(ctx, req, multiResponseSchema, func(text string) error {
		out.Tasks = nil
		return json.Unmarshal([]byte(text), &out)
	})
	if err != nil {
		return nil, err
	}
	for _, r := range out.Tasks {
		r.Model = model
	}
	return out.Tasks, nil
}

// ParseAudio sends the recording inline with the dictation prompt and reads
// {"transcript", "tasks"}.
func (g *Gemini) ParseAudio(ctx context.Context, req Request) (*AudioResult, error) {
	req.Multiple = true
	var out AudioResult
	model, err := g.generate(ctx, req, audioResponseSchema, func(text string) error {
		out = AudioResult{}
		return json.Unmarshal([]byte(text), &out)
	})
	if err != nil {
		return nil, err
	}
	for _, r := range out.Tasks {
		r.Model = model
	}
	if out.Tasks == nil {
		out.Tasks = []*Result{}
	}
	return &out, nil
}

// generate runs the request with retry and fallback; decode validates the
// model output (an unreadable answer counts as a transient failure).
func (g *Gemini) generate(ctx context.Context, req Request, schema any, decode func(string) error) (string, error) {
	system, err := SystemPrompt(req)
	if err != nil {
		return "", err
	}
	user := []geminiPart{{Text: req.Text}}
	timeout := attemptTimeout
	if len(req.Audio) > 0 {
		mime := req.AudioMime
		if mime == "" {
			mime = "audio/wav"
		}
		user = []geminiPart{{InlineData: &geminiInline{MimeType: mime, Data: req.Audio}}}
		timeout = audioAttemptTimeout
	}
	body, err := json.Marshal(map[string]any{
		"systemInstruction": geminiContent{Parts: []geminiPart{{Text: system}}},
		"contents":          []geminiContent{{Role: "user", Parts: user}},
		"generationConfig": map[string]any{
			"temperature":      0,
			"responseMimeType": "application/json",
			"responseSchema":   schema,
		},
	})
	if err != nil {
		return "", err
	}

	model := g.model
	kind, err := g.call(ctx, model, body, timeout, decode)
	if kind == failTransient {
		if sleep(ctx, g.delay) {
			kind, err = g.call(ctx, model, body, timeout, decode)
		}
	}
	if (kind == failTransient || kind == failQuota) && g.fallback != "" && ctx.Err() == nil {
		var fbErr error
		model = g.fallback
		kind, fbErr = g.call(ctx, model, body, timeout, decode)
		if fbErr != nil {
			err = fmt.Errorf("%v; fallback %s: %w", err, g.fallback, fbErr)
		}
	}
	switch kind {
	case failNone:
		return model, nil
	case failQuota:
		return "", fmt.Errorf("%w: %v", ErrQuota, err)
	default:
		return "", fmt.Errorf("%w: %v", ErrUnavailable, err)
	}
}

type failure int

const (
	failNone failure = iota
	// 5xx, timeout, network error, unreadable output: worth retrying.
	failTransient
	// 429: this model is out of quota.
	failQuota
	// Other 4xx (bad model name, bad request): retrying will not help.
	failPermanent
)

// call performs one generateContent request with model and decodes its text.
func (g *Gemini) call(ctx context.Context, model string, body []byte, timeout time.Duration, decode func(string) error) (failure, error) {
	ctx, cancel := context.WithTimeout(ctx, timeout)
	defer cancel()
	endpoint := fmt.Sprintf("%s/models/%s:generateContent", g.baseURL, url.PathEscape(model))
	httpReq, err := http.NewRequestWithContext(ctx, http.MethodPost, endpoint, bytes.NewReader(body))
	if err != nil {
		return failPermanent, err
	}
	httpReq.Header.Set("Content-Type", "application/json")
	httpReq.Header.Set("x-goog-api-key", g.apiKey)

	resp, err := g.client.Do(httpReq)
	if err != nil {
		return failTransient, fmt.Errorf("%s: %v", model, err)
	}
	defer resp.Body.Close()
	raw, _ := io.ReadAll(io.LimitReader(resp.Body, 1<<20))

	switch {
	case resp.StatusCode == http.StatusTooManyRequests:
		return failQuota, fmt.Errorf("%s: HTTP 429: %s", model, snippet(raw))
	case resp.StatusCode >= 500:
		return failTransient, fmt.Errorf("%s: HTTP %d: %s", model, resp.StatusCode, snippet(raw))
	case resp.StatusCode != http.StatusOK:
		return failPermanent, fmt.Errorf("%s: HTTP %d: %s", model, resp.StatusCode, snippet(raw))
	}

	var gr geminiResponse
	if err := json.Unmarshal(raw, &gr); err != nil {
		return failTransient, fmt.Errorf("%s: bad response: %v", model, err)
	}
	if len(gr.Candidates) == 0 || len(gr.Candidates[0].Content.Parts) == 0 {
		return failTransient, fmt.Errorf("%s: empty response", model)
	}
	var text strings.Builder
	for _, p := range gr.Candidates[0].Content.Parts {
		text.WriteString(p.Text)
	}
	if err := decode(text.String()); err != nil {
		return failTransient, fmt.Errorf("%s: output is not the expected JSON: %v", model, err)
	}
	return failNone, nil
}

// sleep waits d unless ctx ends first; it reports whether the wait completed.
func sleep(ctx context.Context, d time.Duration) bool {
	t := time.NewTimer(d)
	defer t.Stop()
	select {
	case <-t.C:
		return true
	case <-ctx.Done():
		return false
	}
}

func snippet(b []byte) string {
	s := strings.TrimSpace(string(b))
	if len(s) > 300 {
		s = s[:300] + "…"
	}
	return s
}

// IsProviderError reports whether err should lead to the `to_parse` fallback.
func IsProviderError(err error) bool {
	return errors.Is(err, ErrUnavailable) || errors.Is(err, ErrQuota)
}
