package display

import (
	"bytes"
	"crypto/sha256"
	"encoding/binary"
	"encoding/hex"
	"errors"
	"io"
	"net/http"
	"os"
	"path/filepath"
	"sync"
	"time"

	"github.com/pocketbase/pocketbase/core"
)

// Firmware updates (OTA) for the e-ink display: the server offers the image
// found at pb_data/firmware/farouk.bin (put there by `make firmware-publish`, or
// copied by hand in production). Its version is read from the ESP-IDF
// application descriptor inside the image, so no manifest is needed.

const firmwareFile = "farouk.bin"

// Firmware describes the offered image (GET /api/display/firmware).
type Firmware struct {
	Version string `json:"version"`
	Size    int64  `json:"size"`
	SHA256  string `json:"sha256"`
	BuiltAt string `json:"built_at,omitempty"`
}

var errNotFirmware = errors.New("not a Farouk ESP32 image")

// ESP-IDF image layout: a 24-byte image header, an 8-byte segment header,
// then esp_app_desc_t (magic, secure_version, reserved[2], version[32],
// project_name[32], time[16], date[16], ...).
const (
	imageMagic   = 0xE9
	appDescMagic = 0xABCD5432
	appDescAt    = 24 + 8
)

// ReadFirmwareInfo parses the version from an ESP-IDF application image.
func ReadFirmwareInfo(head []byte) (version, builtAt string, err error) {
	if len(head) < appDescAt+112 || head[0] != imageMagic ||
		binary.LittleEndian.Uint32(head[appDescAt:]) != appDescMagic {
		return "", "", errNotFirmware
	}
	str := func(b []byte) string {
		if i := bytes.IndexByte(b, 0); i >= 0 {
			b = b[:i]
		}
		return string(b)
	}
	d := head[appDescAt:]
	// "dory": images built before the project was renamed.
	if p := str(d[48:80]); p != "farouk" && p != "dory" {
		return "", "", errNotFirmware
	}
	return str(d[16:48]), str(d[96:112]) + " " + str(d[80:96]), nil
}

var firmwareCache struct {
	sync.Mutex
	path    string
	modTime time.Time
	size    int64
	info    Firmware
}

func firmwarePath(app core.App) string { return filepath.Join(app.DataDir(), "firmware", firmwareFile) }

// firmwareInfo reads (and caches, by modification time) the offered image.
func firmwareInfo(path string) (Firmware, error) {
	st, err := os.Stat(path)
	if err != nil {
		return Firmware{}, err
	}
	c := &firmwareCache
	c.Lock()
	defer c.Unlock()
	if c.path == path && c.modTime.Equal(st.ModTime()) && c.size == st.Size() {
		return c.info, nil
	}
	f, err := os.Open(path)
	if err != nil {
		return Firmware{}, err
	}
	defer f.Close()
	head := make([]byte, 256)
	n, _ := io.ReadFull(f, head)
	version, builtAt, err := ReadFirmwareInfo(head[:n])
	if err != nil {
		return Firmware{}, err
	}
	h := sha256.New()
	if _, err := f.Seek(0, io.SeekStart); err != nil {
		return Firmware{}, err
	}
	if _, err := io.Copy(h, f); err != nil {
		return Firmware{}, err
	}
	info := Firmware{Version: version, Size: st.Size(), SHA256: hex.EncodeToString(h.Sum(nil)), BuiltAt: builtAt}
	c.path, c.modTime, c.size, c.info = path, st.ModTime(), st.Size(), info
	return info, nil
}

func (s *Service) firmware(e *core.RequestEvent) error {
	info, err := firmwareInfo(firmwarePath(e.App))
	if err != nil {
		return e.NotFoundError("No firmware offered.", nil)
	}
	return e.JSON(http.StatusOK, info)
}

func (s *Service) firmwareBinary(e *core.RequestEvent) error {
	path := firmwarePath(e.App)
	if _, err := firmwareInfo(path); err != nil {
		return e.NotFoundError("No firmware offered.", nil)
	}
	f, err := os.Open(path)
	if err != nil {
		return e.NotFoundError("No firmware offered.", nil)
	}
	defer f.Close()
	st, err := f.Stat()
	if err != nil {
		return err
	}
	e.Response.Header().Set("Content-Type", "application/octet-stream")
	http.ServeContent(e.Response, e.Request, firmwareFile, st.ModTime(), f)
	return nil
}
