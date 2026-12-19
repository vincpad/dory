// Test fixtures: every test gets its own throw-away user (with its signup
// defaults), an API client authenticated as that user, and a logged-in page.
import { test as base, expect, type Page } from '@playwright/test';

const BASE = process.env.PB_URL ?? 'http://127.0.0.1:8090';

export interface TestUser {
	id: string;
	email: string;
	password: string;
	token: string;
}

async function call<T>(method: string, path: string, token: string, body?: unknown): Promise<T> {
	const res = await fetch(`${BASE}${path}`, {
		method,
		headers: { 'Content-Type': 'application/json', Authorization: token },
		body: body === undefined ? undefined : JSON.stringify(body)
	});
	if (!res.ok) throw new Error(`${method} ${path}: ${res.status} ${await res.text()}`);
	return (res.status === 204 ? undefined : await res.json()) as T;
}

export class Api {
	constructor(readonly user: TestUser) {}

	/** Inbox of one of the user's spaces (Perso by default). */
	async inbox(space: 'Perso' | 'Pro' = 'Perso'): Promise<string> {
		const filter = encodeURIComponent(
			`user_id="${this.user.id}" && project_id.is_inbox=true && space_id.name="${space}"`
		);
		const res = await call<{ items: { project_id: string }[] }>(
			'GET',
			`/api/collections/project_members/records?filter=${filter}`,
			this.user.token
		);
		return res.items[0].project_id;
	}

	createTask(data: Record<string, unknown>) {
		return call<{ id: string }>('POST', '/api/collections/tasks/records', this.user.token, data);
	}

	/** The user's task with this exact title (fails if absent). */
	async findTask(title: string) {
		const filter = encodeURIComponent(`title="${title.replaceAll('"', '\\"')}"`);
		const res = await call<{ items: Record<string, unknown>[] }>(
			'GET',
			`/api/collections/tasks/records?filter=${filter}`,
			this.user.token
		);
		if (res.items.length !== 1) throw new Error(`task "${title}": ${res.items.length} found`);
		return res.items[0] as Record<string, unknown> & { id: string };
	}

	async count(collection: string, filter: string): Promise<number> {
		const res = await call<{ totalItems: number }>(
			'GET',
			`/api/collections/${collection}/records?perPage=1&filter=${encodeURIComponent(filter)}`,
			this.user.token
		);
		return res.totalItems;
	}

	list(collection: string, filter: string) {
		return call<{ items: Record<string, unknown>[] }>(
			'GET',
			`/api/collections/${collection}/records?filter=${encodeURIComponent(filter)}`,
			this.user.token
		).then((r) => r.items);
	}

	getTask(id: string) {
		return call<Record<string, unknown>>(
			'GET',
			`/api/collections/tasks/records/${id}`,
			this.user.token
		);
	}
}

/** Today's date in Europe/Paris (YYYY-MM-DD), with an offset in days. */
export function parisDate(offsetDays = 0): string {
	const d = new Date(Date.now() + offsetDays * 86_400_000);
	return new Intl.DateTimeFormat('en-CA', { timeZone: 'Europe/Paris' }).format(d);
}

/** Titles of the task rows of a section, in display order. */
export function sectionTitles(page: Page, section: string) {
	return page
		.locator(`[data-section="${section}"] > ul > [data-testid="task-row"]`)
		.evaluateAll((els) => els.map((e) => (e as HTMLElement).dataset.title));
}

/** Deletes a user with the superuser token (tests of stale sessions). */
export function deleteUser(id: string) {
	return call('DELETE', `/api/collections/users/records/${id}`, process.env.SU_TOKEN!);
}

/** A throw-away account (with its signup defaults), created by the superuser. */
export async function createUser(name = 'E2E'): Promise<TestUser> {
	const su = process.env.SU_TOKEN!;
	const email = `e2e-${Date.now()}-${Math.random().toString(36).slice(2, 10)}@example.test`;
	const password = `pw-${Math.random().toString(36).slice(2)}-x`;
	const created = await call<{ id: string }>('POST', '/api/collections/users/records', su, {
		email,
		password,
		passwordConfirm: password,
		name
	});
	const auth = await call<{ token: string }>(
		'POST',
		'/api/collections/users/auth-with-password',
		'',
		{
			identity: email,
			password
		}
	);
	return { id: created.id, email, password, token: auth.token };
}

/** Removes an account; a test may already have deleted it. */
export async function dropUser(id: string) {
	await call('DELETE', `/api/collections/users/records/${id}`, process.env.SU_TOKEN!).catch(
		(err: Error) => {
			if (!err.message.includes(': 404 ')) throw err;
		}
	);
}

export const test = base.extend<{ user: TestUser; api: Api; loggedIn: Page }>({
	// eslint-disable-next-line no-empty-pattern
	user: async ({}, use) => {
		const user = await createUser();
		await use(user);
		await dropUser(user.id);
	},

	api: async ({ user }, use) => {
		await use(new Api(user));
	},

	loggedIn: async ({ page, user }, use) => {
		// Surface browser-side errors in the test output.
		page.on('pageerror', (err) => console.error(`[pageerror] ${err.stack ?? err.message}`));
		page.on('console', (msg) => {
			if (msg.type() === 'error') console.error(`[console] ${msg.text()}`);
		});
		await page.goto('/login');
		await page.getByLabel('E-mail').fill(user.email);
		await page.getByLabel('Mot de passe').fill(user.password);
		await page.getByRole('button', { name: 'Se connecter' }).click();
		await expect(page.getByRole('heading', { level: 1, name: "Aujourd'hui" })).toBeVisible();
		await use(page);
	}
});

export { expect };
