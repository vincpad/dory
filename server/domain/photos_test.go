package domain_test

import (
	"bytes"
	"encoding/base64"
	"mime/multipart"
	"net/http"
	"net/textproto"
	"testing"

	"github.com/pocketbase/pocketbase/core"
	"github.com/pocketbase/pocketbase/tests"
	"github.com/pocketbase/pocketbase/tools/filesystem"
)

// A 1x1 PNG: detected as image/png like a real photo.
var tinyPNG, _ = base64.StdEncoding.DecodeString(
	"iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==")

func photoUpload(t testing.TB) (*bytes.Buffer, string) {
	t.Helper()
	body := new(bytes.Buffer)
	w := multipart.NewWriter(body)
	h := make(textproto.MIMEHeader)
	h.Set("Content-Disposition", `form-data; name="photos+"; filename="photo.png"`)
	h.Set("Content-Type", "image/png")
	part, err := w.CreatePart(h)
	if err != nil {
		t.Fatal(err)
	}
	_, _ = part.Write(tinyPNG)
	_ = w.Close()
	return body, w.FormDataContentType()
}

// withPhoto: alice's private task already holds one photo.
func withPhoto(t testing.TB) (*tests.TestApp, string) {
	app := newApp(t)
	task, err := app.FindRecordById("tasks", aliceTaskID)
	if err != nil {
		t.Fatal(err)
	}
	f, _ := filesystem.NewFileFromBytes(tinyPNG, "photo.png")
	task.Set("photos+", f)
	if err := app.Save(task); err != nil {
		t.Fatal(err)
	}
	return app, task.GetStringSlice("photos")[0]
}

func fileToken(t testing.TB, app core.App, userID string) string {
	user, err := app.FindRecordById("users", userID)
	if err != nil {
		t.Fatal(err)
	}
	token, err := user.NewFileToken()
	if err != nil {
		t.Fatal(err)
	}
	return token
}

func TestTaskPhotos(t *testing.T) {
	url := api + "tasks/records/" + aliceTaskID
	upload := func(name, token string, status int, expected ...string) tests.ApiScenario {
		body, contentType := photoUpload(t)
		return tests.ApiScenario{
			Name: name, Method: http.MethodPatch, URL: url, Body: body,
			Headers:         map[string]string{"Authorization": token, "Content-Type": contentType},
			ExpectedStatus:  status,
			ExpectedContent: expected,
			TestAppFactory:  newApp,
		}
	}
	runAll(t, []tests.ApiScenario{
		upload("the owner adds a photo", fx.aliceToken, http.StatusOK, `"photos":["photo_`),
		upload("another user cannot", fx.bobToken, http.StatusNotFound, `"status":404`),
	})

	// Reading a photo: protected file, token of a user who can view the task.
	// The file name is random: the URL is set once the app (and file) exist.
	for _, c := range []struct {
		name   string
		user   string
		status int
		body   string
	}{
		{"without a token", "", http.StatusNotFound, "wasn't found"},
		{"with the owner's file token", aliceID, http.StatusOK, "PNG"},
		{"with another user's file token", bobID, http.StatusNotFound, "wasn't found"},
	} {
		s := &tests.ApiScenario{
			Name: "photo " + c.name, Method: http.MethodGet,
			ExpectedStatus: c.status, ExpectedContent: []string{c.body},
		}
		s.TestAppFactory = func(t testing.TB) *tests.TestApp {
			app, file := withPhoto(t)
			s.URL = "/api/files/tasks/" + aliceTaskID + "/" + file
			if c.user != "" {
				s.URL += "?token=" + fileToken(t, app, c.user)
			}
			return app
		}
		s.Test(t)
	}
}
