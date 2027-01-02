package display_test

import (
	"crypto/sha256"
	"encoding/binary"
	"encoding/hex"
	"net/http"
	"os"
	"path/filepath"
	"testing"

	"github.com/pocketbase/pocketbase/tests"

	"github.com/todo-kickoff/server/display"
)

// fakeImage builds the start of an ESP-IDF application image with the given
// project and version in its descriptor, padded to size bytes.
func fakeImage(project, version string, size int) []byte {
	b := make([]byte, size)
	b[0] = 0xE9
	d := b[32:]
	binary.LittleEndian.PutUint32(d, 0xABCD5432)
	copy(d[16:48], version)
	copy(d[48:80], project)
	copy(d[80:96], "21:30:00")
	copy(d[96:112], "Dec 22 2026")
	return b
}

func withFirmware(image []byte) func(t testing.TB) *tests.TestApp {
	return func(t testing.TB) *tests.TestApp {
		app := newApp(t)
		dir := filepath.Join(app.DataDir(), "firmware")
		if err := os.MkdirAll(dir, 0o755); err != nil {
			t.Fatal(err)
		}
		if err := os.WriteFile(filepath.Join(dir, "farouk.bin"), image, 0o644); err != nil {
			t.Fatal(err)
		}
		return app
	}
}

func TestReadFirmwareInfo(t *testing.T) {
	v, built, err := display.ReadFirmwareInfo(fakeImage("farouk", "v0.7.0-3-gabc", 512))
	if err != nil || v != "v0.7.0-3-gabc" || built != "Dec 22 2026 21:30:00" {
		t.Fatalf("got %q %q %v", v, built, err)
	}
	if _, _, err := display.ReadFirmwareInfo(fakeImage("other", "1.0", 512)); err == nil {
		t.Fatal("another project's image must be refused")
	}
	if _, _, err := display.ReadFirmwareInfo([]byte("not an image")); err == nil {
		t.Fatal("garbage must be refused")
	}
}

func TestFirmware(t *testing.T) {
	image := fakeImage("farouk", "v0.7.0-dev", 4096)
	sum := sha256.Sum256(image)
	scenarios := []tests.ApiScenario{
		{
			Name: "no token", Method: http.MethodGet, URL: "/api/display/firmware",
			ExpectedStatus: 401, ExpectedContent: []string{`"data":{}`}, TestAppFactory: withFirmware(image),
		},
		{
			Name: "binary needs a display token too", Method: http.MethodGet, URL: "/api/display/firmware/farouk.bin",
			ExpectedStatus: 401, ExpectedContent: []string{`"data":{}`}, TestAppFactory: withFirmware(image),
		},
		{
			Name: "nothing offered", Method: http.MethodGet, URL: "/api/display/firmware",
			Headers: as(aliceDisplayToken), ExpectedStatus: 404, ExpectedContent: []string{`"data":{}`},
			TestAppFactory: newApp,
		},
		{
			Name: "an image of another project is not offered", Method: http.MethodGet, URL: "/api/display/firmware",
			Headers: as(aliceDisplayToken), ExpectedStatus: 404, ExpectedContent: []string{`"data":{}`},
			TestAppFactory: withFirmware(fakeImage("other", "9.9", 4096)),
		},
		{
			Name: "version, size and hash", Method: http.MethodGet, URL: "/api/display/firmware",
			Headers: as(aliceDisplayToken), ExpectedStatus: 200,
			ExpectedContent: []string{
				`"version":"v0.7.0-dev"`, `"size":4096`, `"sha256":"` + hex.EncodeToString(sum[:]) + `"`,
			},
			TestAppFactory: withFirmware(image),
		},
		{
			Name: "an image built before the rename is still offered", Method: http.MethodGet, URL: "/api/display/firmware",
			Headers: as(aliceDisplayToken), ExpectedStatus: 200, ExpectedContent: []string{`"version":"v0.6.9"`},
			TestAppFactory: withFirmware(fakeImage("dory", "v0.6.9", 4096)),
		},
		{
			Name: "older boards download it at the former name", Method: http.MethodGet, URL: "/api/display/firmware/dory.bin",
			Headers: as(aliceDisplayToken), ExpectedStatus: 200, ExpectedContent: []string{"v0.7.0-dev"},
			TestAppFactory: withFirmware(image),
		},
		{
			Name: "the image itself", Method: http.MethodGet, URL: "/api/display/firmware/farouk.bin",
			Headers: as(bobDisplayToken), ExpectedStatus: 200,
			ExpectedContent: []string{"v0.7.0-dev", "farouk"},
			TestAppFactory:  withFirmware(image),
			AfterTestFunc: func(t testing.TB, _ *tests.TestApp, res *http.Response) {
				if res.Header.Get("Content-Length") != "4096" || res.Header.Get("Content-Type") != "application/octet-stream" {
					t.Fatalf("headers: %v", res.Header)
				}
			},
		},
	}
	for _, s := range scenarios {
		s.Test(t)
	}
}
