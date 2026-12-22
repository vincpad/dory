// Phone layout: the sidebar is a drawer behind ☰, nothing overflows sideways.
import { expect, test } from './fixtures';

test.use({ viewport: { width: 390, height: 844 } });

test('phone: menu drawer and no horizontal overflow', async ({ loggedIn: page }) => {
	const menu = page.getByRole('button', { name: 'Ouvrir le menu' });
	await expect(menu).toBeVisible();
	await expect(page.getByRole('link', { name: 'À venir' })).toBeHidden();
	expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(390);

	await menu.click();
	await expect(menu).toHaveAttribute('aria-expanded', 'true');
	await page.getByRole('link', { name: 'À venir' }).click();
	await expect(page.getByRole('heading', { level: 1, name: 'À venir' })).toBeVisible();
	await expect(page.getByRole('link', { name: 'À venir' })).toBeHidden();

	// Escape and the scrim close it too.
	await menu.click();
	await page.keyboard.press('Escape');
	await expect(page.getByRole('link', { name: 'Toutes les tâches' })).toBeHidden();
	await menu.click();
	await page
		.getByRole('button', { name: 'Fermer le menu' })
		.click({ position: { x: 370, y: 400 } });
	await expect(page.getByRole('link', { name: 'Toutes les tâches' })).toBeHidden();
});
