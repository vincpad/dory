// Multiple selection: one date for several tasks, then grouping them under
// a new task as its subtasks.
import { expect, parisDate, test } from './fixtures';

test('select several tasks, set their date, group them under a new task', async ({
	loggedIn: page,
	api
}) => {
	const inbox = await api.inbox();
	for (const title of ['Farine', 'Oeufs', 'Lait'])
		await api.createTask({ project_id: inbox, title });
	await page.goto(`/project/${inbox}`);

	// Ctrl + click selects (and turns selection mode on).
	await page
		.getByRole('button', { name: 'Modifier « Farine »' })
		.click({ modifiers: ['ControlOrMeta'] });
	const bar = page.getByTestId('bulk-bar');
	await expect(bar).toContainText('1 tâche sélectionnée');
	// In selection mode a plain click selects too.
	await page.getByRole('button', { name: 'Sélectionner « Oeufs »' }).click();
	await page.getByRole('button', { name: 'Sélectionner « Lait »' }).click();
	await expect(bar).toContainText('3 tâches sélectionnées');

	// One date for the three.
	await bar.getByTestId('due-field').click();
	await bar.getByRole('button', { name: /^Demain/ }).click();
	for (const title of ['Farine', 'Oeufs', 'Lait']) {
		await expect.poll(async () => (await api.findTask(title)).due_date).toBe(parisDate(1));
	}
	await page.screenshot({ path: 'test-results/bulk.png' });

	// Lait is not part of the group.
	await page.getByRole('button', { name: 'Sélectionner « Lait »' }).click();
	await bar.getByRole('button', { name: 'Regrouper sous une tâche…' }).click();
	const dialog = page.getByRole('dialog', { name: 'Regrouper la sélection' });
	await dialog.getByLabel('Sous une nouvelle tâche').check();
	await dialog.getByLabel('Titre de la nouvelle tâche').fill('Faire une crêpe');
	await dialog.getByRole('button', { name: 'Regrouper' }).click();
	await expect(bar).toHaveCount(0);

	const parent = await api.findTask('Faire une crêpe');
	await expect.poll(async () => (await api.findTask('Farine')).parent_id).toBe(parent.id);
	await expect.poll(async () => (await api.findTask('Oeufs')).parent_id).toBe(parent.id);
	expect((await api.findTask('Lait')).parent_id).toBe('');
	const row = page.locator('[data-title="Faire une crêpe"]');
	await expect(row.getByTestId('progress').first()).toHaveText('☑ 0/2');
});
