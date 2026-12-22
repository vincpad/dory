// « Terminées » (reopen a completed task) and « Corbeille » (size, restore
// with subtasks, empty for good).
import { expect, test } from './fixtures';

test('completed tasks are listed and can be reopened', async ({ loggedIn: page, api }) => {
	const inbox = await api.inbox();
	await api.createTask({ project_id: inbox, title: 'Payer la cantine' });
	await page.goto(`/project/${inbox}`);
	await page.getByRole('checkbox', { name: 'Terminer « Payer la cantine »' }).click();
	await expect.poll(async () => (await api.findTask('Payer la cantine')).status).toBe('done');

	await page.getByRole('link', { name: /Terminées/ }).click();
	const day = page.getByTestId('done-day').first();
	await expect(day).toContainText("Aujourd'hui");
	await expect(day).toContainText('Payer la cantine');
	await day
		.locator('[data-title="Payer la cantine"]')
		.getByRole('button', { name: 'Rouvrir' })
		.click();
	await expect.poll(async () => (await api.findTask('Payer la cantine')).status).toBe('open');
	await expect(page.getByText('Aucune tâche terminée.')).toBeVisible();
});

test('trash: size, restore with subtasks, empty for good', async ({ loggedIn: page, api }) => {
	const inbox = await api.inbox();
	const parent = await api.createTask({ project_id: inbox, title: 'Ranger le garage' });
	await api.createTask({ project_id: inbox, parent_id: parent.id, title: 'Trier les outils' });
	await page.goto(`/project/${inbox}`);
	await page.getByRole('button', { name: 'Modifier « Ranger le garage »' }).click();
	page.once('dialog', (d) => d.accept());
	await page.getByRole('dialog').getByRole('button', { name: 'Supprimer' }).click();
	await expect(page.locator('[data-title="Ranger le garage"]')).toHaveCount(0);

	await page.getByRole('link', { name: /Corbeille/ }).click();
	await expect(page.getByTestId('trash-summary')).toContainText('2 tâches');
	const item = page.locator('[data-title="Ranger le garage"]');
	await expect(item).toContainText('avec 1 sous-tâche');
	await page.screenshot({ path: 'test-results/trash.png' });

	// Restore: back in the project, with its subtask.
	await item.getByRole('button', { name: 'Restaurer' }).click();
	await expect(page.getByText('La corbeille est vide.')).toBeVisible();
	expect((await api.findTask('Trier les outils')).deleted_at).toBe('');

	// Delete again, then empty the trash: gone for good.
	await page.goto(`/project/${inbox}`);
	await page.getByRole('button', { name: 'Modifier « Ranger le garage »' }).click();
	page.once('dialog', (d) => d.accept());
	await page.getByRole('dialog').getByRole('button', { name: 'Supprimer' }).click();
	await page.getByRole('link', { name: /Corbeille/ }).click();
	page.once('dialog', (d) => d.accept());
	await page.getByRole('button', { name: 'Vider la corbeille' }).click();
	await expect(page.getByText('La corbeille est vide.')).toBeVisible();
	expect(await api.count('tasks', 'title = "Ranger le garage"')).toBe(0);
});
