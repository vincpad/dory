// Package parse turns a French natural-language sentence into a validated task
// draft, through an interchangeable LLM provider (docs/SPECS.md § Ajout en
// langage naturel). The API key never leaves the server.
package parse

import (
	"context"
	"errors"
	"time"
)

// Provider errors. Both make the client save the raw text as a `to_parse`
// task, retried later by the scheduler.
var (
	ErrUnavailable = errors.New("llm unavailable")
	ErrQuota       = errors.New("llm quota exceeded")
)

// LlmProvider extracts tasks from a sentence. Implementations must honour ctx
// cancellation and map transport failures to ErrUnavailable / ErrQuota.
type LlmProvider interface {
	Name() string
	// Parse extracts one task.
	Parse(ctx context.Context, req Request) (*Result, error)
	// ParseMany extracts every task of a dictation, in order (possibly none).
	ParseMany(ctx context.Context, req Request) ([]*Result, error)
	// ParseAudio transcribes req.Audio and extracts its tasks.
	ParseAudio(ctx context.Context, req Request) (*AudioResult, error)
}

// Request is what a provider receives.
type Request struct {
	Text string
	// Now is the reference instant, in Location.
	Now      time.Time
	Location *time.Location
	Context  UserContext
	// Multiple asks for every task of the text (voice session).
	Multiple bool
	// Audio is a recording to transcribe and parse instead of Text (e-ink
	// device, docs/decisions/0011-appareil-eink.md). It implies Multiple.
	Audio     []byte
	AudioMime string
}

// AudioResult is a transcribed and parsed recording.
type AudioResult struct {
	Transcript string    `json:"transcript"`
	Tasks      []*Result `json:"tasks"`
}

// UserContext lists what the user can file a task into.
type UserContext struct {
	Spaces         []SpaceRef   `json:"spaces"`
	Projects       []ProjectRef `json:"projects"`
	Labels         []LabelRef   `json:"labels"`
	DefaultSpaceID string       `json:"default_space_id"`
	// DefaultReminder is added to timed tasks without reminders (minutes
	// relative to the due time, e.g. -15), nil when disabled.
	DefaultReminder *int `json:"default_reminder,omitempty"`
}

type SpaceRef struct {
	ID   string `json:"id"`
	Name string `json:"name"`
}

type ProjectRef struct {
	ID      string `json:"id"`
	Name    string `json:"name"`
	SpaceID string `json:"space_id"`
	IsInbox bool   `json:"is_inbox"`
}

type LabelRef struct {
	ID   string `json:"id"`
	Name string `json:"name"`
}

// Result is the raw LLM output, constrained by the JSON schema of
// docs/SPECS.md. Every field may be missing or wrong: see Validate.
type Result struct {
	Title      string     `json:"title"`
	DueDate    *string    `json:"due_date"`
	DueTime    *string    `json:"due_time"`
	Priority   *int       `json:"priority"`
	Space      *string    `json:"space"`
	Project    *string    `json:"project"`
	Labels     []string   `json:"labels"`
	Recurrence Recurrence `json:"recurrence"`
	Reminders  []Reminder `json:"reminders"`
	Subtasks   []Subtask  `json:"subtasks"`
	// Model that produced the answer (not part of the LLM schema).
	Model string `json:"-"`
}

type Reminder struct {
	OffsetMinutes int `json:"offset_minutes"`
}

type Subtask struct {
	Title   string  `json:"title"`
	DueDate *string `json:"due_date,omitempty"`
}

// Draft is the validated task returned to clients for preview. Every id refers
// to a record the user can access.
type Draft struct {
	Title          string     `json:"title"`
	DueDate        string     `json:"due_date"`
	DueTime        string     `json:"due_time"`
	Priority       int        `json:"priority"`
	SpaceID        string     `json:"space_id"`
	ProjectID      string     `json:"project_id"`
	Labels         []LabelRef `json:"labels"`
	RRule          string     `json:"rrule"`
	RecurrenceMode string     `json:"recurrence_mode"`
	Reminders      []Reminder `json:"reminders"`
	Subtasks       []DraftSub `json:"subtasks"`
}

type DraftSub struct {
	Title   string `json:"title"`
	DueDate string `json:"due_date"`
}

// Response of POST /api/parse.
type Response struct {
	// "ok" with a draft, or "to_parse": save the raw text and retry later.
	Status   string   `json:"status"`
	Provider string   `json:"provider"`
	Draft    *Draft   `json:"draft,omitempty"`
	Warnings []string `json:"warnings"`
	// "unavailable" or "quota" when Status is "to_parse".
	Error string `json:"error,omitempty"`
	// Detail is the underlying provider error, for server logs and
	// eval-parse only: it may contain provider internals, never sent to clients.
	Detail string `json:"-"`
	// Raw is the provider output before validation (eval-parse only).
	Raw *Result `json:"-"`
}

// Item is one task of a multi-task response.
type Item struct {
	Draft    *Draft   `json:"draft"`
	Warnings []string `json:"warnings"`
	Raw      *Result  `json:"-"`
}

// AudioResponse of POST /api/display/voice: like ManyResponse, plus what was
// heard. On provider failure (Status "to_parse") the device keeps the
// recording and retries later.
type AudioResponse struct {
	Status     string `json:"status"`
	Provider   string `json:"provider"`
	Transcript string `json:"transcript"`
	Items      []Item `json:"items"`
	Error      string `json:"error,omitempty"`
	Detail     string `json:"-"`
}

// ManyResponse of POST /api/parse with "multiple": true.
type ManyResponse struct {
	Status   string `json:"status"`
	Provider string `json:"provider"`
	Items    []Item `json:"items"`
	Error    string `json:"error,omitempty"`
	Detail   string `json:"-"`
}
