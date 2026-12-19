import { defineConfig, devices } from '@playwright/test';

// Runs against the dev stack (make dev), from the Playwright container on the
// compose network: see scripts/e2e.sh.
export default defineConfig({
	testDir: 'e2e',
	testMatch: '**/*.e2e.ts',
	outputDir: 'test-results/artifacts',
	globalSetup: './e2e/global-setup.ts',
	fullyParallel: true,
	retries: process.env.CI ? 1 : 0,
	reporter: [['list']],
	use: {
		baseURL: process.env.PB_URL ?? 'http://127.0.0.1:8090',
		locale: 'fr-FR',
		timezoneId: 'Europe/Paris',
		trace: 'retain-on-failure',
		screenshot: 'only-on-failure'
	},
	projects: [{ name: 'chromium', use: { ...devices['Desktop Chrome'] } }]
});
