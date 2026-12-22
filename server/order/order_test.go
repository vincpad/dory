package order

import (
	"encoding/json"
	"os"
	"testing"
)

// Same cases as the web and Android implementations.
func TestSharedFixtures(t *testing.T) {
	raw, err := os.ReadFile("../../shared/fixtures/fractional_index.json")
	if err != nil {
		t.Fatal(err)
	}
	var fx struct {
		Between []struct {
			A, B     *string
			Expected string
			Error    bool
		}
	}
	if err := json.Unmarshal(raw, &fx); err != nil {
		t.Fatal(err)
	}
	if len(fx.Between) == 0 {
		t.Fatal("no cases")
	}
	deref := func(s *string) string {
		if s == nil {
			return ""
		}
		return *s
	}
	for _, c := range fx.Between {
		// The Go API uses "" as the open end (empty stored positions mean
		// "none"), so the fixture's invalid empty key does not apply.
		if (c.A != nil && *c.A == "") || (c.B != nil && *c.B == "") {
			continue
		}
		a, b := deref(c.A), deref(c.B)
		got, err := KeyBetween(a, b)
		switch {
		case c.Error && err == nil:
			t.Errorf("KeyBetween(%q, %q) = %q, want an error", a, b, got)
		case !c.Error && err != nil:
			t.Errorf("KeyBetween(%q, %q): %v", a, b, err)
		case !c.Error && got != c.Expected:
			t.Errorf("KeyBetween(%q, %q) = %q, want %q", a, b, got, c.Expected)
		}
	}
}

func TestKeyAfterLast(t *testing.T) {
	got, err := KeyAfterLast([]string{"a1", "", "a3", "a2"})
	if err != nil || got != "a4" {
		t.Fatalf("KeyAfterLast = %q, %v; want a4", got, err)
	}
	if got, _ := KeyAfterLast(nil); got != "a0" {
		t.Fatalf("empty list: %q, want a0", got)
	}
}
