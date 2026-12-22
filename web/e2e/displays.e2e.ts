// E-ink display pairing (docs/decisions/0011-appareil-eink.md): the device asks
// for a code, the user types it in the settings, the device gets its token;
// revoking it from the web cuts the device off.
import { expect, test } from './fixtures';

const BASE = process.env.PB_URL ?? 'http://127.0.0.1:8090';

async function post<T>(path: string, body: unknown): Promise<T> {
	const res = await fetch(`${BASE}${path}`, {
		method: 'POST',
		headers: { 'Content-Type': 'application/json' },
		body: JSON.stringify(body)
	});
	if (!res.ok) throw new Error(`${path}: ${res.status}`);
	return (await res.json()) as T;
}

test('pair an e-ink display by code, then revoke it', async ({ loggedIn: page }) => {
	const pairing = await post<{ pairing_id: string; code: string; secret: string }>(
		'/api/display/pair',
		{ name: 'Bureau' }
	);
	const poll = () =>
		post<{ status: string; token?: string }>('/api/display/pair/poll', {
			pairing_id: pairing.pairing_id,
			secret: pairing.secret
		});
	expect((await poll()).status).toBe('pending');

	await page.getByRole('button', { name: 'Réglages' }).click();
	const section = page.getByRole('region', { name: 'Écrans e-ink' });
	await expect(section.getByText('Aucun écran associé.')).toBeVisible();
	// Typed the way it reads on the screen, with a dash and in lower case.
	await section
		.getByLabel('Code affiché sur l’écran')
		.fill(`${pairing.code.slice(0, 3)}-${pairing.code.slice(3)}`.toLowerCase());
	await section.getByRole('button', { name: 'Associer' }).click();
	await expect(section.getByText('« Bureau » est associé.')).toBeVisible();
	await expect(section.getByTestId('display')).toContainText('Bureau');

	const paired = await poll();
	expect(paired.status).toBe('paired');
	const today = () =>
		fetch(`${BASE}/api/display/today`, { headers: { Authorization: `Display ${paired.token}` } });
	expect((await today()).status).toBe(200);

	page.once('dialog', (d) => void d.accept());
	await section.getByRole('button', { name: 'Révoquer' }).click();
	await expect(section.getByText('Aucun écran associé.')).toBeVisible();
	expect((await today()).status).toBe(401);
});
