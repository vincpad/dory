// Natural-language quick add, against the dev stack's fake LLM provider
// (compose.dev.yml forces LLM_PROVIDER=fake).
import { expect, parisDate, test } from './fixtures';

test.use({ locale: 'en-US' });

test('quick add: editable preview, then save', async ({ loggedIn: page, api }) => {
	await page
		.getByRole('textbox', { name: 'Ajout rapide' })
		.fill('appeler le plombier demain 9h urgent');
	await page.getByRole('button', { name: 'Analyser' }).click();

	const preview = page.getByRole('region', { name: 'Aperçu de la tâche' });
	await expect(preview.getByLabel('Titre')).toHaveValue('Appeler le plombier');
	// French date and 24 h time whatever the browser's language (en-US here).
	await expect(preview.getByTestId('due-field')).toHaveText('📅 Demain');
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
	const analyze = page.getByRole('button', { name: 'Analyser' });
	await input.fill('tous les lundis sortir les poubelles');
	await analyze.click();
	const preview = page.getByRole('region', { name: 'Aperçu de la tâche' });
	await expect(preview.getByTestId('recurrence-chip')).toContainText('Tous les lundis');
	await preview.getByRole('button', { name: 'Enregistrer' }).click();
	await expect(page.getByRole('status')).toContainText('ajoutée');
	const weekly = await api.findTask('Sortir les poubelles');
	expect(weekly.rrule).toBe('FREQ=WEEKLY;BYDAY=MO');
	expect(weekly.recurrence_mode).toBe('fixed');

	await input.fill('préparer la valise : passeport, chargeur et maillot');
	await analyze.click();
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

test('quick add: the text as typed, with a date and a priority, without the LLM', async ({
	loggedIn: page,
	api
}) => {
	const form = page.getByRole('form', { name: 'Ajout rapide' });
	await form.getByRole('textbox', { name: 'Ajout rapide' }).fill('rappeler le garage demain');
	await form.getByTestId('due-field').click();
	await form.getByRole('button', { name: /^Demain/ }).click();
	await form.getByLabel('Priorité').selectOption('2');
	await form.getByRole('textbox', { name: 'Ajout rapide' }).press('Enter');
	await expect(page.getByRole('status')).toContainText('« rappeler le garage demain » ajoutée.');
	await expect(page.getByRole('region', { name: 'Aperçu de la tâche' })).toHaveCount(0);
	// The choices are reset for the next one.
	await expect(form.getByTestId('due-field')).not.toContainText('Demain');

	const task = await api.findTask('rappeler le garage demain');
	expect(task.due_date).toBe(parisDate(1));
	expect(task.priority).toBe(2);
	expect(task.raw_input).toBe('');
	expect(task.status).not.toBe('to_parse');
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
