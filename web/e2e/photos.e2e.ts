// Photos of a task (web): add through the file field, thumbnail shown with a
// file token, then removed.
import { expect, test } from './fixtures';

const PNG = Buffer.from(
	'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==',
	'base64'
);

test('add a photo to a task, see it, remove it', async ({ loggedIn: page, api }) => {
	const inbox = await api.inbox();
	await api.createTask({ project_id: inbox, title: 'Ticket de caisse' });
	await page.goto(`/project/${inbox}`);
	await page.getByRole('button', { name: 'Modifier « Ticket de caisse »' }).click();

	const dialog = page.getByRole('dialog');
	await dialog
		.getByTestId('photo-input')
		.setInputFiles({ name: 'ticket.png', mimeType: 'image/png', buffer: PNG });
	const thumb = dialog.getByRole('link', { name: 'Ouvrir la photo' }).locator('img');
	await expect(thumb).toBeVisible();
	// The protected file loads with the file token.
	await expect
		.poll(() => thumb.evaluate((img: HTMLImageElement) => img.naturalWidth))
		.toBeGreaterThan(0);
	expect(((await api.findTask('Ticket de caisse')).photos as string[]).length).toBe(1);

	await dialog.getByRole('button', { name: 'Annuler' }).last().click();
	await expect(page.locator('[data-title="Ticket de caisse"]')).toContainText('📷 1');

	await page.getByRole('button', { name: 'Modifier « Ticket de caisse »' }).click();
	page.once('dialog', (d) => d.accept());
	await page.getByRole('dialog').getByRole('button', { name: 'Retirer la photo' }).click();
	await expect
		.poll(async () => ((await api.findTask('Ticket de caisse')).photos as string[]).length)
		.toBe(0);
});
