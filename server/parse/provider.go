package parse

import (
	"fmt"
	"os"
	"strings"
	"time"
)

// NewFromEnv builds the provider selected by LLM_PROVIDER (default "fake").
func NewFromEnv() (LlmProvider, error) {
	switch name := strings.ToLower(strings.TrimSpace(os.Getenv("LLM_PROVIDER"))); name {
	case "", "fake":
		return Fake{}, nil
	case "gemini":
		key := os.Getenv("GEMINI_API_KEY")
		if key == "" {
			return nil, fmt.Errorf("LLM_PROVIDER=gemini requires GEMINI_API_KEY")
		}
		return NewGemini(key, os.Getenv("GEMINI_MODEL"), FallbackModelFromEnv()), nil
	default:
		return nil, fmt.Errorf("unknown LLM_PROVIDER %q (fake, gemini)", name)
	}
}

// FallbackModelFromEnv reads GEMINI_FALLBACK_MODEL: empty means the default
// fallback, "none" disables it.
func FallbackModelFromEnv() string {
	switch v := strings.TrimSpace(os.Getenv("GEMINI_FALLBACK_MODEL")); strings.ToLower(v) {
	case "":
		return DefaultGeminiFallbackModel
	case "none":
		return ""
	default:
		return v
	}
}

// Timeout bounds a whole parse, retries and fallback included.
const Timeout = 25 * time.Second

// AudioTimeout bounds a whole audio parse (up to 60 s of recording to upload
// and transcribe).
const AudioTimeout = 60 * time.Second
