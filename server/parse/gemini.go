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
)

// DefaultGeminiModel is used when GEMINI_MODEL is empty. Checked on
// ai.google.dev (2026-12-19): stable, free tier, structured outputs.
const DefaultGeminiModel = "gemini-3.5-flash-lite"

const geminiBaseURL = "https://generativelanguage.googleapis.com/v1beta"

// Gemini calls the Gemini API generateContent endpoint with a JSON response
// schema. Free tier: requests may be used by Google to improve its products.
type Gemini struct {
	apiKey  string
	model   string
	baseURL string
	client  *http.Client
}

func NewGemini(apiKey, model string) *Gemini {
	if model == "" {
		model = DefaultGeminiModel
	}
	return &Gemini{apiKey: apiKey, model: model, baseURL: geminiBaseURL, client: &http.Client{Timeout: Timeout}}
}

// WithBaseURL points the client at another endpoint (tests).
func (g *Gemini) WithBaseURL(u string) *Gemini {
	c := *g
	c.baseURL = strings.TrimSuffix(u, "/")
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
		"recurrence": map[string]any{
			"type": "OBJECT",
			"properties": map[string]any{
				"rrule": map[string]any{"type": "STRING", "nullable": true},
				"mode":  map[string]any{"type": "STRING", "nullable": true, "enum": []string{modeFixed, modeAfter}},
			},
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

type geminiPart struct {
	Text string `json:"text"`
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
	system, err := SystemPrompt(req)
	if err != nil {
		return nil, err
	}
	body, err := json.Marshal(map[string]any{
		"systemInstruction": geminiContent{Parts: []geminiPart{{Text: system}}},
		"contents":          []geminiContent{{Role: "user", Parts: []geminiPart{{Text: req.Text}}}},
		"generationConfig": map[string]any{
			"temperature":      0,
			"responseMimeType": "application/json",
			"responseSchema":   responseSchema,
		},
	})
	if err != nil {
		return nil, err
	}

	endpoint := fmt.Sprintf("%s/models/%s:generateContent", g.baseURL, url.PathEscape(g.model))
	httpReq, err := http.NewRequestWithContext(ctx, http.MethodPost, endpoint, bytes.NewReader(body))
	if err != nil {
		return nil, err
	}
	httpReq.Header.Set("Content-Type", "application/json")
	httpReq.Header.Set("x-goog-api-key", g.apiKey)

	resp, err := g.client.Do(httpReq)
	if err != nil {
		return nil, fmt.Errorf("%w: %v", ErrUnavailable, err)
	}
	defer resp.Body.Close()
	raw, _ := io.ReadAll(io.LimitReader(resp.Body, 1<<20))

	switch {
	case resp.StatusCode == http.StatusTooManyRequests:
		return nil, fmt.Errorf("%w: %s", ErrQuota, snippet(raw))
	case resp.StatusCode != http.StatusOK:
		return nil, fmt.Errorf("%w: HTTP %d: %s", ErrUnavailable, resp.StatusCode, snippet(raw))
	}

	var gr geminiResponse
	if err := json.Unmarshal(raw, &gr); err != nil {
		return nil, fmt.Errorf("%w: bad response: %v", ErrUnavailable, err)
	}
	if len(gr.Candidates) == 0 || len(gr.Candidates[0].Content.Parts) == 0 {
		return nil, fmt.Errorf("%w: empty response", ErrUnavailable)
	}
	var text strings.Builder
	for _, p := range gr.Candidates[0].Content.Parts {
		text.WriteString(p.Text)
	}
	var res Result
	if err := json.Unmarshal([]byte(text.String()), &res); err != nil {
		return nil, fmt.Errorf("%w: output is not the expected JSON: %v", ErrUnavailable, err)
	}
	return &res, nil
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
