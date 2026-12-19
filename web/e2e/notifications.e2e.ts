// Web Push opt-in from the settings dialog. A headless browser cannot reach a
// real push service, so PushManager is stubbed; the server side of Web Push
// is covered by Go tests (server/notify).
import { expect, test } from './fixtures';

test('enable notifications on this device and choose what to receive', async ({
	page,
	context,
	user,
	api
}) => {
	page.on('pageerror', (err) => console.error(`[pageerror] ${err.message}`));
	page.on('console', (msg) => {
		if (msg.type() === 'error') console.error(`[console] ${msg.text()}`);
	});
	await context.grantPermissions(['notifications']);
	await page.addInitScript(() => {
		// Headless Chromium always reports notifications as denied.
		Object.defineProperty(Notification, 'permission', { get: () => 'granted' });
		Notification.requestPermission = () => Promise.resolve('granted');
		let current: unknown = null;
		const endpoint = `https://push.example/e2e-${Math.random().toString(36).slice(2)}`;
		const fake = {
			endpoint,
			toJSON: () => ({ endpoint, keys: { p256dh: 'test-p256dh', auth: 'test-auth' } }),
			unsubscribe: () => {
				current = null;
				return Promise.resolve(true);
			}
		};
		PushManager.prototype.subscribe = function () {
			current = fake;
			return Promise.resolve(fake as unknown as PushSubscription);
		};
		PushManager.prototype.getSubscription = function () {
			return Promise.resolve(current as PushSubscription | null);
		};
	});

	await page.goto('/login');
	await page.getByLabel('E-mail').fill(user.email);
	await page.getByLabel('Mot de passe').fill(user.password);
	await page.getByRole('button', { name: 'Se connecter' }).click();
	await expect(page.getByRole('heading', { level: 1, name: "Aujourd'hui" })).toBeVisible();

	// The PWA pieces are served and the service worker is registered.
	const manifest = await page.request.get('/manifest.webmanifest');
	expect(((await manifest.json()) as { name: string }).name).toBe('Tâches');
	await expect
		.poll(() => page.evaluate(async () => !!(await navigator.serviceWorker.getRegistration())))
		.toBe(true);

	await page.getByRole('button', { name: 'Réglages' }).click();
	const dialog = page.getByRole('dialog', { name: 'Réglages' });
	await expect(dialog.getByTestId('push-state')).toHaveText('Désactivées sur cet appareil.');
	await dialog.getByRole('button', { name: 'Activer' }).click();
	await expect(dialog.getByTestId('push-state')).toHaveText('Activées sur cet appareil.');

	const [device] = await api.list('devices', `user_id="${user.id}"`);
	expect(device.platform).toBe('web');
	expect((device.web_push as { endpoint: string }).endpoint).toMatch(
		/^https:\/\/push\.example\/e2e-/
	);

	// Per-kind preferences are saved in the user's settings.
	await dialog.getByLabel('Quand on m’assigne une tâche').uncheck();
	await dialog.getByLabel('minutes avant').fill('30');
	await dialog.getByLabel('minutes avant').press('Tab');
	await expect
		.poll(async () => {
			const [s] = await api.list('settings', `user_id="${user.id}"`);
			return [
				(s.notification_prefs as Record<string, boolean>)?.assigned,
				s.default_reminder_minutes
			];
		})
		.toEqual([false, 30]);

	await dialog.getByRole('button', { name: 'Désactiver' }).click();
	await expect(dialog.getByTestId('push-state')).toHaveText('Désactivées sur cet appareil.');
	const [after] = await api.list('devices', `user_id="${user.id}"`);
	expect(after.web_push).toBeNull();
});
