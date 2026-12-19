// Continuous voice session: several tasks dictated in a row appear as cards
// while the user speaks (fake LLM provider on the dev stack).
import type { Page } from '@playwright/test';
import { expect, parisDate, test, type TestUser } from './fixtures';

/** Replaces the Web Speech API with a recognizer the test drives. */
async function fakeSpeech(page: Page) {
	await page.addInitScript(() => {
		const w = window as unknown as Record<string, unknown>;
		class FakeRecognition {
			lang = '';
			continuous = false;
			interimResults = false;
			onresult: ((e: unknown) => void) | null = null;
			onerror: ((e: unknown) => void) | null = null;
			onend: (() => void) | null = null;
			results: (Array<{ transcript: string }> & { isFinal: boolean })[] = [];
			start() {
				w.__rec = this;
				w.__starts = ((w.__starts as number) ?? 0) + 1;
				this.results = [];
			}
			stop() {
				this.onend?.();
			}
			emit(text: string, isFinal: boolean) {
				const result = Object.assign([{ transcript: text }], { isFinal });
				if (isFinal) {
					this.results.push(result);
					this.onresult?.({ resultIndex: this.results.length - 1, results: this.results });
				} else {
					this.onresult?.({ resultIndex: this.results.length, results: [...this.results, result] });
				}
			}
		}
		w.SpeechRecognition = FakeRecognition;
		w.webkitSpeechRecognition = FakeRecognition;
	});
}

const say = (page: Page, text: string, isFinal = true) =>
	page.evaluate(
		([t, f]) =>
			(window as unknown as { __rec: { emit: (t: string, f: boolean) => void } }).__rec.emit(
				t as string,
				f as boolean
			),
		[text, isFinal]
	);

async function login(page: Page, user: TestUser) {
	await page.goto('/login');
	await page.getByLabel('E-mail').fill(user.email);
	await page.getByLabel('Mot de passe').fill(user.password);
	await page.getByRole('button', { name: 'Se connecter' }).click();
	await expect(page.getByRole('heading', { level: 1, name: "Aujourd'hui" })).toBeVisible();
}

const cardTitles = (page: Page) =>
	page
		.getByTestId('voice-card')
		.evaluateAll((els) =>
			els.map((e) => e.querySelector<HTMLInputElement>('input')?.value ?? e.textContent?.trim())
		);

test('voice session: tasks appear while speaking, then are saved together', async ({
	page,
	user,
	api
}) => {
	await fakeSpeech(page);
	await login(page, user);

	await page.getByRole('button', { name: 'Dicter plusieurs tâches' }).click();
	const session = page.getByRole('dialog', { name: 'Ajout vocal' });
	await expect(session.getByTestId('voice-state')).toHaveText('Je vous écoute…');
	const rec = await page.evaluate(() => {
		const r = (window as unknown as { __rec: { lang: string; continuous: boolean } }).__rec;
		return { lang: r.lang, continuous: r.continuous };
	});
	expect(rec).toEqual({ lang: 'fr-FR', continuous: true });

	// Live transcript while speaking.
	await say(page, 'acheter du', false);
	await expect(session.getByRole('status')).toContainText('acheter du');

	await say(page, 'acheter du pain demain');
	await expect.poll(() => cardTitles(page)).toEqual(['Acheter du pain']);
	await expect(session.getByTestId('voice-card').first()).toContainText('Demain');

	// One passage holding two tasks.
	await say(page, 'appeler maman puis ranger le garage samedi');
	await expect
		.poll(() => cardTitles(page))
		.toEqual(['Acheter du pain', 'Appeler maman', 'Ranger le garage']);
	await page.waitForTimeout(500); // let the cards' fade-in finish
	await page.screenshot({ path: 'test-results/voice.png' });

	// A silence ends recognition: the session restarts it.
	await page.evaluate(() => (window as unknown as { __rec: { stop: () => void } }).__rec.stop());
	await expect
		.poll(() => page.evaluate(() => (window as unknown as { __starts: number }).__starts))
		.toBe(2);
	await expect(session.getByTestId('voice-state')).toHaveText('Je vous écoute…');

	// Pause stops listening.
	await session.getByRole('button', { name: 'Mettre en pause' }).click();
	await expect(session.getByTestId('voice-state')).toHaveText('En pause');

	await session.getByRole('button', { name: 'Retirer « Ranger le garage »' }).click();
	await session.getByRole('button', { name: 'Enregistrer les 2 tâches' }).click();
	await expect(session).toHaveCount(0);
	await expect(page.getByRole('status')).toContainText('2 tâches ajoutées.');

	const bread = await api.findTask('Acheter du pain');
	expect(bread.due_date).toBe(parisDate(1));
	expect(bread.raw_input).toBe('acheter du pain demain');
	await api.findTask('Appeler maman');
	expect(await api.count('tasks', 'title="Ranger le garage"')).toBe(0);
});

test('voice session without speech recognition: typing, fallback and cancel', async ({
	page,
	user,
	api
}) => {
	await page.addInitScript(() => {
		const w = window as unknown as Record<string, unknown>;
		delete w.SpeechRecognition;
		delete w.webkitSpeechRecognition;
	});
	await login(page, user);

	await page.getByRole('button', { name: 'Dicter plusieurs tâches' }).click();
	const session = page.getByRole('dialog', { name: 'Ajout vocal' });
	await expect(session.getByRole('status')).toContainText('pas disponible dans ce navigateur');
	await expect(session.getByRole('button', { name: 'Mettre en pause' })).toHaveCount(0);

	const typed = session.getByRole('textbox', { name: 'Saisie au clavier' });
	await typed.fill('lire un livre');
	await typed.press('Enter');
	await typed.fill('__fail__ appeler la banque');
	await typed.press('Enter');
	await expect(session.getByTestId('voice-card')).toHaveCount(2);
	await expect(session.getByTestId('voice-card').nth(1)).toContainText('À analyser');

	await session.getByRole('button', { name: 'Enregistrer les 2 tâches' }).click();
	await expect(page.getByRole('status')).toContainText('2 tâches ajoutées.');
	expect((await api.findTask('Lire un livre')).status).toBe('open');
	expect((await api.findTask('__fail__ appeler la banque')).status).toBe('to_parse');

	// Cancelling asks before discarding the cards.
	await page.getByRole('button', { name: 'Dicter plusieurs tâches' }).click();
	await typed.fill('arroser les plantes');
	await typed.press('Enter');
	await expect(session.getByTestId('voice-card')).toHaveCount(1);
	page.once('dialog', (d) => d.accept());
	await session.getByRole('button', { name: 'Abandonner' }).click();
	await expect(session).toHaveCount(0);
	expect(await api.count('tasks', 'title="Arroser les plantes"')).toBe(0);
});
