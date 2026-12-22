// Package order implements fractional indexing for manual ordering: a key
// strictly between two keys, so moving an item rewrites only its own
// `position`.
//
// Go port of the npm package `fractional-indexing` 4.0.0 (CC0 1.0, public
// domain), default alphabet only, like web/src/lib/order.ts and the Android
// FractionalIndex. Checked against shared/fixtures/fractional_index.json. Keys
// are ASCII, so Go's byte-wise string comparison matches the clients'.
package order

import (
	"errors"
	"fmt"
	"strings"
)

const (
	digits    = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz"
	intDigits = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz"
	zero      = '0'
)

var smallestInteger = string(intDigits[0]) + strings.Repeat("0", len(intDigits)/2)

// ErrInvalidKey reports a malformed key or an impossible request.
var ErrInvalidKey = errors.New("invalid order key")

func invalid(format string, args ...any) error {
	return fmt.Errorf("%w: %s", ErrInvalidKey, fmt.Sprintf(format, args...))
}

// KeyBetween returns a key strictly between a and b ("" = open end), in either
// order.
func KeyBetween(a, b string) (string, error) {
	if a != "" {
		if err := validateOrderKey(a); err != nil {
			return "", err
		}
	}
	if b != "" {
		if err := validateOrderKey(b); err != nil {
			return "", err
		}
	}
	if a != "" && b != "" && a > b {
		a, b = b, a
	}
	if a == "" {
		if b == "" {
			return string(intDigits[len(intDigits)/2]) + string(zero), nil
		}
		ib, err := integerPart(b)
		if err != nil {
			return "", err
		}
		fb := b[len(ib):]
		if ib == smallestInteger {
			m, err := midpoint("", fb, true)
			return ib + m, err
		}
		if ib < b {
			return ib, nil
		}
		d, ok, err := decrementInteger(ib)
		if err != nil {
			return "", err
		}
		if !ok {
			return "", invalid("cannot decrement any more")
		}
		return d, nil
	}
	ia, err := integerPart(a)
	if err != nil {
		return "", err
	}
	fa := a[len(ia):]
	if b == "" {
		i, ok, err := incrementInteger(ia)
		if err != nil {
			return "", err
		}
		if ok {
			return i, nil
		}
		m, err := midpoint(fa, "", false)
		return ia + m, err
	}
	ib, err := integerPart(b)
	if err != nil {
		return "", err
	}
	fb := b[len(ib):]
	if ia == ib {
		m, err := midpoint(fa, fb, true)
		return ia + m, err
	}
	i, ok, err := incrementInteger(ia)
	if err != nil {
		return "", err
	}
	if !ok {
		return "", invalid("cannot increment any more")
	}
	if i < b {
		return i, nil
	}
	m, err := midpoint(fa, "", false)
	return ia + m, err
}

// KeyAfterLast returns a key after the greatest of positions (empty ones are
// ignored), for appending at the end of a list.
func KeyAfterLast(positions []string) (string, error) {
	last := ""
	for _, p := range positions {
		if p != "" && p > last {
			last = p
		}
	}
	return KeyBetween(last, "")
}

func digit(c byte) int { return strings.IndexByte(digits, c) }

// midpoint of fractional parts a and b; hasB false means an open upper end.
func midpoint(a, b string, hasB bool) (string, error) {
	if hasB && a >= b {
		return "", invalid("%s >= %s", a, b)
	}
	if (a != "" && a[len(a)-1] == zero) || (hasB && b != "" && b[len(b)-1] == zero) {
		return "", invalid("trailing zero")
	}
	if hasB && b != "" {
		n := 0
		for n < len(b) {
			ca := byte(zero)
			if n < len(a) {
				ca = a[n]
			}
			if ca != b[n] {
				break
			}
			n++
		}
		if n > 0 {
			rest := ""
			if n < len(a) {
				rest = a[n:]
			}
			m, err := midpoint(rest, b[n:], true)
			return b[:n] + m, err
		}
	}
	digitA := 0
	if a != "" {
		digitA = digit(a[0])
	}
	digitB := len(digits)
	if hasB {
		digitB = 0
		if b != "" {
			digitB = digit(b[0])
		}
	}
	if digitB-digitA > 1 {
		// JavaScript Math.round(0.5 * x) for non-negative x.
		return string(digits[(digitA+digitB+1)/2]), nil
	}
	if hasB && len(b) > 1 {
		return b[:1], nil
	}
	rest := ""
	if a != "" {
		rest = a[1:]
	}
	m, err := midpoint(rest, "", false)
	return string(digits[digitA]) + m, err
}

func integerLength(head byte) (int, error) {
	i := strings.IndexByte(intDigits, head)
	if i < 0 {
		return 0, invalid("invalid order key head: %c", head)
	}
	half := len(intDigits) / 2
	if i < half {
		return half - i + 1, nil
	}
	return i - half + 2, nil
}

func integerPart(key string) (string, error) {
	n, err := integerLength(key[0])
	if err != nil {
		return "", err
	}
	if n > len(key) {
		return "", invalid("invalid order key: %s", key)
	}
	return key[:n], nil
}

func validateOrderKey(key string) error {
	if key == smallestInteger {
		return invalid("invalid order key: %s", key)
	}
	i, err := integerPart(key)
	if err != nil {
		return err
	}
	f := key[len(i):]
	if f != "" && f[len(f)-1] == zero {
		return invalid("invalid order key: %s", key)
	}
	return nil
}

func validateInteger(x string) error {
	n, err := integerLength(x[0])
	if err != nil {
		return err
	}
	if len(x) != n {
		return invalid("invalid integer part of order key: %s", x)
	}
	return nil
}

func incrementInteger(x string) (string, bool, error) {
	if err := validateInteger(x); err != nil {
		return "", false, err
	}
	head := x[0]
	trailing := ""
	for i := len(x) - 1; i >= 1; i-- {
		d := digit(x[i]) + 1
		if d == len(digits) {
			trailing = string(zero) + trailing
		} else {
			return string(head) + x[1:i] + string(digits[d]) + trailing, true, nil
		}
	}
	hi := strings.IndexByte(intDigits, head)
	if hi == len(intDigits)-1 {
		return "", false, nil
	}
	h := intDigits[hi+1]
	return string(h) + resize(trailing, h, head, zero), true, nil
}

func decrementInteger(x string) (string, bool, error) {
	if err := validateInteger(x); err != nil {
		return "", false, err
	}
	head := x[0]
	last := digits[len(digits)-1]
	trailing := ""
	for i := len(x) - 1; i >= 1; i-- {
		d := digit(x[i]) - 1
		if d == -1 {
			trailing = string(last) + trailing
		} else {
			return string(head) + x[1:i] + string(digits[d]) + trailing, true, nil
		}
	}
	hi := strings.IndexByte(intDigits, head)
	if hi == 0 {
		return "", false, nil
	}
	h := intDigits[hi-1]
	return string(h) + resize(trailing, h, head, last), true, nil
}

// resize adapts the digits after a head change to the new integer length.
func resize(trailing string, newHead, oldHead, pad byte) string {
	n, _ := integerLength(newHead)
	o, _ := integerLength(oldHead)
	switch delta := n - o; {
	case delta > 0:
		return trailing + string(pad)
	case delta < 0:
		if trailing == "" {
			return ""
		}
		return trailing[1:]
	default:
		return trailing
	}
}
