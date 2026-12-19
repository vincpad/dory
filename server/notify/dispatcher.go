package notify

import (
	"context"
	"encoding/json"
	"strings"
	"time"

	"github.com/pocketbase/dbx"
	"github.com/pocketbase/pocketbase/core"
	"github.com/pocketbase/pocketbase/tools/types"
)

// Dispatcher routes a notification to the user's channels according to their
// preferences (settings.notification_prefs, every kind on by default).
type Dispatcher struct {
	App  core.App
	Push Pusher // nil: Web Push disabled
	Ntfy *Ntfy  // nil: ntfy disabled
	// NtfyPublicURL (NTFY_BASE_URL): UnifiedPush endpoints under it are
	// delivered through Ntfy.URL, inside the Compose network, rather than
	// out and back through the tunnel.
	NtfyPublicURL string
	// Async sends in the background so requests are never slowed down;
	// tests turn it off.
	Async bool
}

// Send delivers n. Errors are logged, never returned to the caller: a failing
// push service must not break a task update.
func (d *Dispatcher) Send(n Notification) {
	if d.Async {
		go d.send(n)
		return
	}
	d.send(n)
}

func (d *Dispatcher) send(n Notification) {
	if !d.Enabled(n.UserID, n.Kind) {
		return
	}
	ctx, cancel := context.WithTimeout(context.Background(), 30*time.Second)
	defer cancel()

	// Reminders: an Android device that rings them locally takes precedence
	// over Web Push (docs/SPECS.md § Rappels). Android devices themselves get
	// sharing notifications only, through UnifiedPush: their web_push holds
	// the distributor's endpoint (self-hosted ntfy) and the app's keys.
	if d.Push != nil && !(n.Kind == KindReminder && d.androidHandlesReminders(n.UserID)) {
		d.webPush(ctx, n)
	}
	// ntfy carries sharing notifications to Android (reminders are local).
	if d.Ntfy != nil && n.Kind != KindReminder {
		if err := d.Ntfy.Publish(ctx, Topic(n.UserID), n); err != nil {
			d.App.Logger().Warn("ntfy publish", "user", n.UserID, "kind", n.Kind, "error", err)
		}
	}
}

// Enabled reads the user's preference for kind (default on).
func (d *Dispatcher) Enabled(userID, kind string) bool {
	settings, err := d.App.FindFirstRecordByData("settings", "user_id", userID)
	if err != nil {
		return true
	}
	var prefs map[string]bool
	if err := json.Unmarshal([]byte(settings.GetString("notification_prefs")), &prefs); err != nil {
		return true
	}
	enabled, set := prefs[kind]
	return !set || enabled
}

// AndroidSeenWithin: a phone silent for longer (uninstalled, lost) no longer
// takes the reminders away from the browsers.
const AndroidSeenWithin = 7 * 24 * time.Hour

func (d *Dispatcher) androidHandlesReminders(userID string) bool {
	since := types.NowDateTime().Add(-AndroidSeenWithin)
	n, err := d.App.CountRecords("devices",
		dbx.HashExp{"user_id": userID, "platform": "android", "handles_reminders": true, "deleted_at": ""},
		dbx.NewExp("last_seen_at >= {:since}", dbx.Params{"since": since.String()}))
	return err == nil && n > 0
}

func (d *Dispatcher) webPush(ctx context.Context, n Notification) {
	platforms := "platform = 'web'"
	if n.Kind != KindReminder {
		platforms = "(platform = 'web' || platform = 'android')"
	}
	devices, err := d.App.FindRecordsByFilter("devices",
		"user_id = {:u} && "+platforms+" && deleted_at = '' && web_push != null && web_push != ''",
		"", 0, 0, dbx.Params{"u": n.UserID})
	if err != nil {
		d.App.Logger().Warn("web push devices", "error", err)
		return
	}
	payload, _ := json.Marshal(map[string]string{
		"title": n.Title, "body": n.Body, "url": n.URL, "tag": n.Tag, "kind": n.Kind,
	})
	for _, device := range devices {
		var sub Subscription
		if err := json.Unmarshal([]byte(device.GetString("web_push")), &sub); err != nil || sub.Endpoint == "" {
			continue
		}
		sub.Endpoint = d.internalEndpoint(sub.Endpoint)
		gone, err := d.Push.Push(ctx, sub, payload)
		switch {
		case gone:
			// Unsubscribed or expired: stop trying.
			device.Set("web_push", nil)
			if err := d.App.Save(device); err != nil {
				d.App.Logger().Warn("forget web push subscription", "device", device.Id, "error", err)
			}
		case err != nil:
			d.App.Logger().Warn("web push", "device", device.Id, "kind", n.Kind, "error", err)
		}
	}
}

func (d *Dispatcher) internalEndpoint(endpoint string) string {
	base := strings.TrimSuffix(d.NtfyPublicURL, "/")
	if d.Ntfy == nil || base == "" || !strings.HasPrefix(endpoint, base+"/") {
		return endpoint
	}
	return d.Ntfy.URL + strings.TrimPrefix(endpoint, base)
}
