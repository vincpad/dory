// Natural-language quick add, against the dev stack's fake LLM provider
// (compose.dev.yml forces LLM_PROVIDER=fake).
import { expect, parisDate, test } from './fixtures';

test('quick add: editable preview, then save', async ({ loggedIn: page, api }) => {
	await page
		.getByRole('textbox', { name: 'Ajout rapide' })
		.fill('appeler le plombier demain 9h urgent');
	await page.getByRole('button', { name: 'Analyser' }).click();

	const preview = page.getByRole('region', { name: 'Aperçu de la tâche' });
	await expect(preview.getByLabel('Titre')).toHaveValue('Appeler le plombier');
	await expect(preview.getByLabel('Date')).toHaveValue(parisDate(1));
	await expect(preview.getByLabel('Heure')).toHaveValue('09:00');
	await expect(preview.getByLabel('Priorité')).toHaveValue('1');
	// Default reminder (settings: 15 min) added to the timed task.
	await expect(preview.getByText('15 min avant')).toBeVisible();
	// The dev stack runs the fake provider: the preview says so.
	await expect(preview.getByTestId('simulated')).toContainText('Analyse simulée');

	await page.screenshot({ path: 'test-results/quickadd.png' });

	// Edit chips before saving.
	await preview.getByLabel('Titre').fill('Appeler le plombier (fuite)');
	await preview.getByLabel('Priorité').selectOption('2');
	await preview.getByRole('button', { name: 'Retirer le rappel 15 min avant' }).click();
	await preview.getByRole('button', { name: 'Enregistrer' }).click();

	await expect(page.getByRole('status')).toContainText('« Appeler le plombier (fuite) » ajoutée.');
	await expect(preview).toHaveCount(0);

	await page.getByRole('link', { name: 'À venir' }).click();
	const row = page.locator('[data-title="Appeler le plombier (fuite)"]');
	await expect(row).toBeVisible();
	await expect(row).toContainText('Demain 09:00');

	const task = await api.findTask('Appeler le plombier (fuite)');
	expect(task.priority).toBe(2);
	expect(task.raw_input).toBe('appeler le plombier demain 9h urgent');
	expect(await api.count('reminders', `task_id="${task.id}"`)).toBe(0);
});

test('quick add: recurrence and subtasks from one sentence', async ({ loggedIn: page, api }) => {
	const input = page.getByRole('textbox', { name: 'Ajout rapide' });
	await input.fill('tous les lundis sortir les poubelles');
	await input.press('Enter');
	const preview = page.getByRole('region', { name: 'Aperçu de la tâche' });
	await expect(preview.getByTestId('recurrence-chip')).toContainText('Tous les lundis');
	await preview.getByRole('button', { name: 'Enregistrer' }).click();
	await expect(page.getByRole('status')).toContainText('ajoutée');
	const weekly = await api.findTask('Sortir les poubelles');
	expect(weekly.rrule).toBe('FREQ=WEEKLY;BYDAY=MO');
	expect(weekly.recurrence_mode).toBe('fixed');

	await input.fill('préparer la valise : passeport, chargeur et maillot');
	await input.press('Enter');
	const subtasks = preview.getByRole('list', { name: 'Sous-tâches' });
	await expect(subtasks.getByRole('textbox')).toHaveCount(3);
	await preview.getByRole('button', { name: 'Retirer la sous-tâche Chargeur' }).click();
	await expect(subtasks.getByRole('textbox')).toHaveCount(2);
	await preview.getByRole('button', { name: 'Enregistrer' }).click();
	await expect(page.getByRole('status')).toContainText('« Préparer la valise » ajoutée.');

	await page.goto(`/project/${await api.inbox()}`);
	const parent = page.locator('[data-title="Préparer la valise"]');
	await expect(parent.getByTestId('progress').first()).toHaveText('☑ 0/2');
	await expect(parent.locator('.children [data-testid="task-row"]')).toHaveCount(2);
});

test('quick add: provider failure saves the raw text as to_parse', async ({
	loggedIn: page,
	api
}) => {
	await page.getByRole('textbox', { name: 'Ajout rapide' }).fill('__fail__ appeler la banque');
	await page.getByRole('button', { name: 'Analyser' }).click();
	await expect(page.getByRole('status')).toContainText('Analyse indisponible');
	await expect(page.getByRole('region', { name: 'Aperçu de la tâche' })).toHaveCount(0);

	const task = await api.findTask('__fail__ appeler la banque');
	expect(task.status).toBe('to_parse');
	expect(task.raw_input).toBe('__fail__ appeler la banque');

	await page.getByRole('link', { name: 'Toutes les tâches' }).click();
	await expect(page.locator('[data-title="__fail__ appeler la banque"]')).toContainText(
		'À analyser'
	);
});

test('quick add: dictation fills the field and analyses it', async ({ page, user }) => {
	// Fake Web Speech API: emits one final French transcript.
	await page.addInitScript(() => {
		class FakeRecognition {
			lang = '';
			interimResults = false;
			continuous = false;
			onresult: ((e: unknown) => void) | null = null;
			onerror: ((e: unknown) => void) | null = null;
			onend: (() => void) | null = null;
			start() {
				(window as unknown as { __speechLang: string }).__speechLang = this.lang;
				setTimeout(() => {
					const result = Object.assign([{ transcript: 'acheter du pain demain' }], {
						isFinal: true
					});
					this.onresult?.({ resultIndex: 0, results: [result] });
					this.onend?.();
				}, 50);
			}
			stop() {
				this.onend?.();
			}
		}
		// Recent Chromium also exposes the unprefixed API: replace both.
		const w = window as unknown as Record<string, unknown>;
		w.SpeechRecognition = FakeRecognition;
		w.webkitSpeechRecognition = FakeRecognition;
	});
	await page.goto('/login');
	await page.getByLabel('E-mail').fill(user.email);
	await page.getByLabel('Mot de passe').fill(user.password);
	await page.getByRole('button', { name: 'Se connecter' }).click();

	await page.getByRole('button', { name: 'Dicter' }).click();
	const preview = page.getByRole('region', { name: 'Aperçu de la tâche' });
	await expect(preview.getByLabel('Titre')).toHaveValue('Acheter du pain');
	await expect(preview.getByLabel('Date')).toHaveValue(parisDate(1));
	expect(
		await page.evaluate(() => (window as unknown as { __speechLang: string }).__speechLang)
	).toBe('fr-FR');
});
