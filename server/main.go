// Command todo-server runs the self-hosted task manager backend:
// PocketBase used as a Go framework, serving the API and the web build.
package main

import (
	"log"
	"os"
	"path/filepath"

	"github.com/pocketbase/pocketbase"
	"github.com/pocketbase/pocketbase/tools/osutils"
)

func main() {
	app := pocketbase.New()

	var publicDir string
	app.RootCmd.PersistentFlags().StringVar(
		&publicDir,
		"publicDir",
		defaultPublicDir(),
		"the directory to serve static files from (web build)",
	)

	configure(app, &publicDir)

	if err := app.Start(); err != nil {
		log.Fatal(err)
	}
}

// defaultPublicDir returns pb_public next to the executable
// (or in the working directory when using `go run`).
func defaultPublicDir() string {
	if osutils.IsProbablyGoRun() {
		return "./pb_public"
	}
	return filepath.Join(filepath.Dir(os.Args[0]), "pb_public")
}
