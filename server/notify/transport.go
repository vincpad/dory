// Package notify delivers reminders and sharing notifications: Web Push to the
// user's browsers, ntfy to the user's topic (read by the Android app).
package notify

import (
	"bytes"
	"context"
	"encoding/base64"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"os"
	"path/filepath"
	"strings"
	"time"

	webpush "github.com/SherClockHolmes/webpush-go"
)

// Notification is what a user receives.
type Notification struct {
	UserID string
	Kind   string // see Kind* constants
	Title  string
	Body   string
	// URL opened when the notification is clicked (path of the web app).
	URL string
	// Tag groups notifications about the same task (replaces the previous one).
	Tag string
}

// Notification kinds, also the keys of settings.notification_prefs.
const (
	KindReminder        = "reminders"
	KindAssigned        = "assigned"
	KindSharedAdded     = "shared_added"
	KindSharedCompleted = "shared_completed"
)

// Subscription is a browser's Web Push subscription (PushSubscription.toJSON).
type Subscription = webpush.Subscription

// Pusher sends one Web Push message. Gone reports a subscription the push
// service no longer knows (HTTP 404/410): it must be forgotten.
type Pusher interface {
	Push(ctx context.Context, sub Subscription, payload []byte) (gone bool, err error)
	PublicKey() string
}

// WebPusher signs messages with VAPID keys.
type WebPusher struct {
	publicKey, privateKey, subject string
	client                         *http.Client
}

func NewWebPusher(publicKey, privateKey, subject string) *WebPusher {
	return &WebPusher{publicKey: publicKey, privateKey: privateKey, subject: subject,
		client: &http.Client{Timeout: 15 * time.Second}}
}

func (w *WebPusher) PublicKey() string { return w.publicKey }

func (w *WebPusher) Push(ctx context.Context, sub Subscription, payload []byte) (bool, error) {
	resp, err := webpush.SendNotificationWithContext(ctx, payload, &sub, &webpush.Options{
		HTTPClient:      w.client,
		Subscriber:      w.subject,
		VAPIDPublicKey:  w.publicKey,
		VAPIDPrivateKey: w.privateKey,
		TTL:             3600,
		Urgency:         webpush.UrgencyHigh,
	})
	if err != nil {
		return false, err
	}
	defer resp.Body.Close()
	switch {
	case resp.StatusCode == http.StatusNotFound || resp.StatusCode == http.StatusGone:
		return true, nil
	case resp.StatusCode >= 300:
		body, _ := io.ReadAll(io.LimitReader(resp.Body, 512))
		return false, fmt.Errorf("web push: HTTP %d: %s", resp.StatusCode, strings.TrimSpace(string(body)))
	}
	return false, nil
}

// VAPIDKeys come from VAPID_PUBLIC_KEY / VAPID_PRIVATE_KEY when both are set,
// otherwise from <dataDir>/vapid.json, generated on first start. Keeping them
// in the data dir means they are backed up with the database: changing them
// would invalidate every browser subscription.
func VAPIDKeys(dataDir string) (public, private string, err error) {
	if pub, priv := os.Getenv("VAPID_PUBLIC_KEY"), os.Getenv("VAPID_PRIVATE_KEY"); pub != "" && priv != "" {
		if err := ValidVAPIDKeys(pub, priv); err == nil {
			return pub, priv, nil
		} else {
			// e.g. placeholders copied from .env.example: browsers would reject
			// the key, so fall back to the generated pair.
			fmt.Fprintf(os.Stderr, "warning: ignoring VAPID_PUBLIC_KEY/VAPID_PRIVATE_KEY: %v\n", err)
		}
	}
	path := filepath.Join(dataDir, "vapid.json")
	var keys struct {
		Public  string `json:"public_key"`
		Private string `json:"private_key"`
	}
	if raw, err := os.ReadFile(path); err == nil {
		if err := json.Unmarshal(raw, &keys); err != nil {
			return "", "", fmt.Errorf("%s: %w", path, err)
		}
		return keys.Public, keys.Private, nil
	}
	keys.Private, keys.Public, err = webpush.GenerateVAPIDKeys()
	if err != nil {
		return "", "", err
	}
	raw, _ := json.MarshalIndent(keys, "", "  ")
	if err := os.WriteFile(path, raw, 0o600); err != nil {
		return "", "", err
	}
	return keys.Public, keys.Private, nil
}

// ValidVAPIDKeys checks the shape of a key pair: base64url, an uncompressed
// P-256 public key (65 bytes starting with 0x04) and a 32-byte private key.
func ValidVAPIDKeys(public, private string) error {
	pub, err := decodeBase64URL(public)
	if err != nil || len(pub) != 65 || pub[0] != 0x04 {
		return fmt.Errorf("public key is not a base64url P-256 point")
	}
	priv, err := decodeBase64URL(private)
	if err != nil || len(priv) != 32 {
		return fmt.Errorf("private key is not a base64url 32-byte scalar")
	}
	return nil
}

func decodeBase64URL(s string) ([]byte, error) {
	s = strings.TrimRight(s, "=")
	s = strings.NewReplacer("+", "-", "/", "_").Replace(s)
	return base64.RawURLEncoding.DecodeString(s)
}

// Ntfy publishes to a self-hosted ntfy server with a bearer token. With
// auth-default-access deny-all, only the server's token may write todo-*.
type Ntfy struct {
	URL, Token string
	client     *http.Client
}

func NewNtfy(url, token string) *Ntfy {
	return &Ntfy{URL: strings.TrimSuffix(url, "/"), Token: token, client: &http.Client{Timeout: 10 * time.Second}}
}

// Topic of a user.
func Topic(userID string) string { return "todo-" + userID }

func (n *Ntfy) Publish(ctx context.Context, topic string, msg Notification) error {
	body, _ := json.Marshal(map[string]any{
		"topic":   topic,
		"title":   msg.Title,
		"message": msg.Body,
		"tags":    []string{msg.Kind},
		"click":   msg.URL,
	})
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, n.URL, bytes.NewReader(body))
	if err != nil {
		return err
	}
	req.Header.Set("Content-Type", "application/json")
	if n.Token != "" {
		req.Header.Set("Authorization", "Bearer "+n.Token)
	}
	resp, err := n.client.Do(req)
	if err != nil {
		return err
	}
	defer resp.Body.Close()
	if resp.StatusCode >= 300 {
		raw, _ := io.ReadAll(io.LimitReader(resp.Body, 512))
		return fmt.Errorf("ntfy: HTTP %d: %s", resp.StatusCode, strings.TrimSpace(string(raw)))
	}
	return nil
}

// ValidEndpoint guards the URLs the server will POST to (a device's
// web_push.endpoint, set by its owner): HTTPS push services, or the
// self-hosted ntfy (ntfyBaseURL, NTFY_BASE_URL) for UnifiedPush, which may
// be plain HTTP on a home network. Anything else could make the server reach
// internal services.
func ValidEndpoint(endpoint, ntfyBaseURL string) error {
	u, err := url.Parse(endpoint)
	if err != nil || u.Host == "" || u.User != nil {
		return errors.New("invalid push endpoint")
	}
	if base := strings.TrimSuffix(ntfyBaseURL, "/"); base != "" && strings.HasPrefix(endpoint, base+"/") {
		return nil
	}
	if u.Scheme != "https" {
		return errors.New("push endpoint must use https")
	}
	return nil
}
