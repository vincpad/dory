// Command todo-server runs the self-hosted task manager backend:
// PocketBase used as a Go framework, serving the API and the web build.
package main

import (
	"log"
	"os"
	"path/filepath"

	"github.com/pocketbase/pocketbase"
	"github.com/pocketbase/pocketbase/plugins/migratecmd"
	"github.com/pocketbase/pocketbase/tools/osutils"
	"github.com/spf13/cobra"

	"github.com/todo-kickoff/server/clock"
	"github.com/todo-kickoff/server/parse"
	"github.com/todo-kickoff/server/seed"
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

	// Schema changes are written by hand in server/migrations (no automigrate).
	migratecmd.MustRegister(app, app.RootCmd, migratecmd.Config{Automigrate: false})

	llm, err := parse.NewFromEnv()
	if err != nil {
		log.Fatal(err)
	}
	configure(app, &publicDir, clock.System, llm, newDispatcher(app))

	var seedPassword string
	seedCmd := &cobra.Command{
		Use:   "seed",
		Short: "Create development data (2 users, a shared project, sample tasks)",
		RunE: func(cmd *cobra.Command, args []string) error {
			return seed.Run(app, clock.System.Now(), seedPassword, cmd.OutOrStdout())
		},
	}
	seedCmd.Flags().StringVar(&seedPassword, "password", seed.DefaultPassword, "password of the seeded users")
	app.RootCmd.AddCommand(seedCmd)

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
