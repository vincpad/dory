// Package display serves the e-ink device (docs/decisions/0011-appareil-eink.md):
// pairing by code, device-token authentication and the /api/display/* routes.
package display

import (
	"crypto/rand"
	"crypto/sha256"
	"encoding/base64"
	"encoding/hex"
	"net/http"
	"strings"
	"time"

	"github.com/pocketbase/dbx"
	"github.com/pocketbase/pocketbase/apis"
	"github.com/pocketbase/pocketbase/core"
	"github.com/pocketbase/pocketbase/tools/types"
)

const (
	// Pairing codes avoid 0/O and 1/I, which read alike on e-ink.
	codeAlphabet = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ"
	codeLength   = 6
	pairingTTL   = 10 * time.Minute
	// Pending pairings at once (unauthenticated endpoint).
	maxPendingPairings = 50
)

func randomBytes(n int) []byte {
	b := make([]byte, n)
	if _, err := rand.Read(b); err != nil {
		panic(err) // crypto/rand never fails on supported platforms
	}
	return b
}

func randomCode() string {
	b := randomBytes(codeLength)
	out := make([]byte, codeLength)
	for i, v := range b {
		out[i] = codeAlphabet[int(v)%len(codeAlphabet)]
	}
	return string(out)
}

func randomToken() string { return base64.RawURLEncoding.EncodeToString(randomBytes(32)) }

// Hash is the SHA-256 (hex) stored instead of a token or secret.
func Hash(s string) string {
	sum := sha256.Sum256([]byte(s))
	return hex.EncodeToString(sum[:])
}

// normalizeCode accepts "k7p 4qx", "K7P-4QX"…
func normalizeCode(s string) string {
	s = strings.ToUpper(s)
	return strings.Map(func(r rune) rune {
		if strings.ContainsRune(codeAlphabet, r) {
			return r
		}
		return -1
	}, s)
}

type pairStartInput struct {
	Name string `json:"name"`
}

// POST /api/display/pair (no auth): the device gets a code to show and a
// secret to poll with.
func (s *Service) pairStart(e *core.RequestEvent) error {
	var in pairStartInput
	_ = e.BindBody(&in)
	name := strings.TrimSpace(in.Name)
	if name == "" {
		name = "Écran e-ink"
	}
	if len([]rune(name)) > 60 {
		name = string([]rune(name)[:60])
	}
	now := s.Clock.Now()
	// Expired requests go first; then a cap on pending ones.
	if _, err := e.App.DB().NewQuery("DELETE FROM display_pairings WHERE expires_at < {:now}").
		Bind(dbx.Params{"now": mustDateTime(now).String()}).Execute(); err != nil {
		return e.InternalServerError("", err)
	}
	if n, err := e.App.CountRecords("display_pairings"); err != nil {
		return e.InternalServerError("", err)
	} else if n >= maxPendingPairings {
		return e.TooManyRequestsError("Trop de jumelages en cours, réessayez plus tard.", nil)
	}

	col, err := e.App.FindCachedCollectionByNameOrId("display_pairings")
	if err != nil {
		return e.InternalServerError("", err)
	}
	secret := randomToken()
	expires := now.Add(pairingTTL)
	r := core.NewRecord(col)
	r.Set("secret_hash", Hash(secret))
	r.Set("name", name)
	r.Set("expires_at", expires)
	// A collision on the unique code is unlikely; retry a few times.
	for attempt := 0; ; attempt++ {
		r.Set("code", randomCode())
		if err = e.App.Save(r); err == nil {
			break
		}
		if attempt == 4 {
			return e.InternalServerError("", err)
		}
	}
	return e.JSON(http.StatusOK, map[string]any{
		"pairing_id": r.Id,
		"code":       r.GetString("code"),
		"secret":     secret,
		"expires_at": expires.UTC().Format(time.RFC3339),
	})
}

type pairPollInput struct {
	PairingID string `json:"pairing_id"`
	Secret    string `json:"secret"`
}

// POST /api/display/pair/poll (no auth, secret): "pending", then once the
// code is claimed, the device token (given once: the request is deleted).
func (s *Service) pairPoll(e *core.RequestEvent) error {
	var in pairPollInput
	if err := e.BindBody(&in); err != nil || in.PairingID == "" || in.Secret == "" {
		return e.BadRequestError("pairing_id et secret requis.", err)
	}
	r, err := e.App.FindRecordById("display_pairings", in.PairingID)
	if err != nil || r.GetString("secret_hash") != Hash(in.Secret) ||
		r.GetDateTime("expires_at").Time().Before(s.Clock.Now()) {
		return e.NotFoundError("Jumelage inconnu ou expiré.", nil)
	}
	if r.GetString("display_id") == "" {
		return e.JSON(http.StatusOK, map[string]any{"status": "pending"})
	}
	token := r.GetString("token")
	if err := e.App.Delete(r); err != nil {
		return e.InternalServerError("", err)
	}
	return e.JSON(http.StatusOK, map[string]any{
		"status":     "paired",
		"token":      token,
		"display_id": r.GetString("display_id"),
	})
}

type claimInput struct {
	Code string `json:"code"`
	Name string `json:"name"`
}

// POST /api/displays/claim (user): binds the device showing this code to the
// user's account.
func (s *Service) claim(e *core.RequestEvent) error {
	var in claimInput
	if err := e.BindBody(&in); err != nil {
		return e.BadRequestError("Corps de requête invalide.", err)
	}
	code := normalizeCode(in.Code)
	unknown := e.NotFoundError("Code inconnu ou expiré.", nil)
	if len(code) != codeLength {
		return unknown
	}
	pairing, err := e.App.FindFirstRecordByData("display_pairings", "code", code)
	if err != nil || pairing.GetString("display_id") != "" ||
		pairing.GetDateTime("expires_at").Time().Before(s.Clock.Now()) {
		return unknown
	}
	name := strings.TrimSpace(in.Name)
	if name == "" {
		name = pairing.GetString("name")
	}
	col, err := e.App.FindCachedCollectionByNameOrId("displays")
	if err != nil {
		return e.InternalServerError("", err)
	}
	token := randomToken()
	display := core.NewRecord(col)
	err = e.App.RunInTransaction(func(tx core.App) error {
		display.Set("user_id", e.Auth.Id)
		display.Set("name", name)
		display.Set("token_hash", Hash(token))
		if err := tx.Save(display); err != nil {
			return err
		}
		pairing.Set("display_id", display.Id)
		pairing.Set("token", token)
		return tx.Save(pairing)
	})
	if err != nil {
		return e.BadRequestError("Association impossible.", err)
	}
	return e.JSON(http.StatusOK, map[string]any{"id": display.Id, "name": display.GetString("name")})
}

// displayKey is where requireDisplay stores the authenticated display.
const displayKey = "display"

// requireDisplay authenticates "Authorization: Display <token>" and acts as
// the display's user, so the usual record rules apply.
func (s *Service) requireDisplay(e *core.RequestEvent) error {
	header := e.Request.Header.Get("Authorization")
	token, ok := strings.CutPrefix(header, "Display ")
	if !ok || strings.TrimSpace(token) == "" {
		return e.UnauthorizedError("Jeton d'écran requis.", nil)
	}
	display, err := e.App.FindFirstRecordByData("displays", "token_hash", Hash(strings.TrimSpace(token)))
	if err != nil {
		return e.UnauthorizedError("Écran inconnu ou révoqué.", nil)
	}
	user, err := e.App.FindRecordById("users", display.GetString("user_id"))
	if err != nil {
		return e.UnauthorizedError("Écran inconnu ou révoqué.", nil)
	}
	e.Auth = user
	e.Set(displayKey, display)
	// Last contact, at most every 5 minutes (shown in the web settings).
	now := s.Clock.Now()
	if last := display.GetDateTime("last_seen_at").Time(); now.Sub(last) > 5*time.Minute {
		display.Set("last_seen_at", now)
		if err := e.App.SaveNoValidate(display); err != nil {
			e.App.Logger().Warn("display last seen", "error", err)
		}
	}
	return e.Next()
}

func (s *Service) registerPairing(se *core.ServeEvent) {
	se.Router.POST("/api/display/pair", s.pairStart)
	se.Router.POST("/api/display/pair/poll", s.pairPoll)
	se.Router.POST("/api/displays/claim", s.claim).Bind(apis.RequireAuth("users"))
}

func mustDateTime(t time.Time) types.DateTime {
	d, err := types.ParseDateTime(t)
	if err != nil {
		panic(err) // a time.Time always converts
	}
	return d
}
