// Package clock provides an injectable time source so that time-dependent
// logic can be tested with a frozen "now".
package clock

import "time"

// Clock returns the current instant.
type Clock interface {
	Now() time.Time
}

// System is the real wall clock.
var System Clock = systemClock{}

type systemClock struct{}

func (systemClock) Now() time.Time { return time.Now() }

// Fixed always returns the same instant.
type Fixed time.Time

// Now implements Clock.
func (f Fixed) Now() time.Time { return time.Time(f) }

// DefaultTimezone is used when a task does not specify one.
const DefaultTimezone = "Europe/Paris"
