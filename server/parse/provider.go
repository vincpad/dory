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
		return NewGemini(key, os.Getenv("GEMINI_MODEL")), nil
	default:
		return nil, fmt.Errorf("unknown LLM_PROVIDER %q (fake, gemini)", name)
	}
}

// Timeout bounds a single provider call.
const Timeout = 20 * time.Second
