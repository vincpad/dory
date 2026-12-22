import { deleteUser, expect, parisDate, sectionTitles, test } from './fixtures';

const SCREENSHOT = process.env.SCREENSHOT_PATH ?? 'test-results/today.png';

test('login, create tasks and Today default order', async ({ loggedIn: page, api }) => {
	const inbox = await api.inbox();
	await api.createTask({
		project_id: inbox,
		title: 'Facture en retard',
		due_date: parisDate(-2),
		position: 'a0'
	});
	await api.createTask({
		project_id: inbox,
		title: 'Demain',
		due_date: parisDate(1),
		position: 'a1'
	});
	await page.reload();

	// Create three tasks due today through the UI.
	await page.getByRole('button', { name: 'Ajouter une tâche' }).click();
	const form = page.getByRole('form', { name: 'Ajouter une tâche' });
	const add = async (title: string, opts: { time?: string; priority?: string } = {}) => {
		await form.getByLabel('Titre').fill(title);
		await form.getByLabel('Heure').fill(opts.time ?? '');
		await form.getByLabel('Priorité').selectOption(opts.priority ?? '4');
		await form.getByRole('button', { name: 'Ajouter une tâche' }).click();
		await expect(page.locator(`[data-title="${title}"]`)).toBeVisible();
	};
	await add('Appeler le client', { priority: '1' });
	await add('Réunion équipe', { time: '14:00' });
	await add('Relire le courrier', { time: '09:00' });
	await add('Arroser les plantes');
	await form.getByRole('button', { name: 'Annuler' }).click();

	expect(await sectionTitles(page, 'overdue')).toEqual(['Facture en retard']);
	expect(await sectionTitles(page, 'today')).toEqual([
		'Relire le courrier',
		'Réunion équipe',
		'Appeler le client',
		'Arroser les plantes'
	]);
	await expect(page.locator('[data-title="Demain"]')).toHaveCount(0);
	await expect(page.getByTestId('today-count')).toHaveText('5');

	await page.screenshot({ path: SCREENSHOT, fullPage: true });

	// Upcoming shows tomorrow's task under a day heading.
	await page.getByRole('link', { name: 'À venir' }).click();
	await expect(page.locator('[data-title="Demain"]')).toBeVisible();
	await expect(page.locator('[data-testid="section"] h2').first()).toContainText('Demain');
});

test('complete and reopen a task', async ({ loggedIn: page, api }) => {
	const inbox = await api.inbox();
	const task = await api.createTask({
		project_id: inbox,
		title: 'Payer le loyer',
		due_date: parisDate()
	});
	await page.reload();

	await page.getByRole('checkbox', { name: 'Terminer « Payer le loyer »' }).click();
	await expect(page.locator('[data-title="Payer le loyer"]')).toHaveCount(0);
	await expect.poll(async () => (await api.getTask(task.id)).status).toBe('done');
	await expect(page.getByText('Rien à faire ici.')).toBeVisible();
});

test('subtasks with progress, and completing the parent completes them', async ({
	loggedIn: page,
	api
}) => {
	const inbox = await api.inbox();
	await api.createTask({ project_id: inbox, title: 'Courses' });
	await page.goto(`/project/${inbox}`);
	await page.getByRole('button', { name: 'Modifier « Courses »' }).click();

	const dialog = page.getByRole('dialog');
	await dialog.getByRole('button', { name: 'Ajouter une sous-tâche' }).click();
	const subForm = dialog.getByRole('form', { name: 'Ajouter une sous-tâche' });
	for (const title of ['Lait', 'Pain', 'Fruits']) {
		await subForm.getByLabel('Titre').fill(title);
		await subForm.getByRole('button', { name: 'Ajouter une sous-tâche' }).click();
		await expect(dialog.getByText(title, { exact: true })).toBeVisible();
	}
	await dialog.getByRole('checkbox', { name: 'Terminer « Pain »' }).check();

	// A subtask opens from the parent's editor and can be edited.
	await subForm.getByRole('button', { name: 'Annuler' }).click();
	await dialog.getByRole('button', { name: 'Modifier « Fruits »' }).click();
	await expect(page.getByRole('dialog').getByLabel('Titre')).toHaveValue('Fruits');
	await page.getByRole('dialog').getByLabel('Titre').fill('Fruits de saison');
	await page.getByRole('dialog').getByRole('button', { name: 'Enregistrer' }).click();
	await expect(page.getByRole('dialog')).toHaveCount(0);

	const parent = page.locator('[data-title="Courses"]');
	await expect(parent.getByTestId('progress').first()).toHaveText('☑ 1/3');
	// Subtasks are nested under the parent, in manual order.
	await expect(parent.locator('.children [data-testid="task-row"]')).toHaveCount(3);
	expect(
		await parent
			.locator('.children [data-testid="task-row"]')
			.evaluateAll((els) => els.map((e) => (e as HTMLElement).dataset.title))
	).toEqual(['Lait', 'Pain', 'Fruits de saison']);

	await page.screenshot({ path: SCREENSHOT.replace('today.png', 'project.png'), fullPage: true });

	// A subtask cannot get its own subtasks (2 levels max).
	await page.getByRole('button', { name: 'Modifier « Lait »' }).click();
	await expect(
		page.getByRole('dialog').getByRole('button', { name: 'Ajouter une sous-tâche' })
	).toHaveCount(0);
	await page.getByRole('dialog').getByRole('button', { name: 'Annuler' }).click();

	page.once('dialog', (d) => d.accept());
	await page.getByRole('checkbox', { name: 'Terminer « Courses »' }).click();
	await expect(parent).toHaveCount(0);
	await expect(page.getByText('Rien à faire ici.')).toBeVisible();
});

test('drag and drop reorders a project and persists', async ({ loggedIn: page, api }) => {
	const inbox = await api.inbox();
	for (const [title, position] of [
		['Alpha', 'a0'],
		['Bravo', 'a1'],
		['Charlie', 'a2']
	]) {
		await api.createTask({ project_id: inbox, title, position });
	}
	await page.goto(`/project/${inbox}`);
	const titles = () =>
		page
			.locator('[data-testid="section"] > ul > [data-testid="task-row"]')
			.evaluateAll((els) => els.map((e) => (e as HTMLElement).dataset.title));
	await expect.poll(titles).toEqual(['Alpha', 'Bravo', 'Charlie']);

	const row = (title: string) => page.locator(`[data-title="${title}"] > .row`);
	await row('Charlie').dragTo(row('Alpha'), { targetPosition: { x: 40, y: 4 } });
	await expect.poll(titles).toEqual(['Charlie', 'Alpha', 'Bravo']);

	await page.reload();
	await expect.poll(titles).toEqual(['Charlie', 'Alpha', 'Bravo']);
});

test('view options are remembered per view', async ({ loggedIn: page, api }) => {
	const inbox = await api.inbox();
	await api.createTask({ project_id: inbox, title: 'Urgent', due_date: parisDate(), priority: 1 });
	await api.createTask({
		project_id: inbox,
		title: 'Plus tard',
		due_date: parisDate(),
		priority: 3
	});
	await page.reload();

	await page.getByText('Affichage').click();
	await page.getByLabel('Regrouper par').selectOption('priority');
	await expect(page.locator('[data-testid="section"] h2')).toHaveText(['P1', 'P3']);

	await page.reload();
	await expect(page.locator('[data-testid="section"] h2')).toHaveText(['P1', 'P3']);

	// Upcoming keeps its own default (grouped by day).
	await page.getByRole('link', { name: 'À venir' }).click();
	await page.getByText('Affichage').click();
	await expect(page.getByLabel('Regrouper par')).toHaveValue('day');
});

test('logout returns to the login page', async ({ loggedIn: page }) => {
	await page.getByRole('button', { name: 'Se déconnecter' }).click();
	await expect(page.getByRole('button', { name: 'Se connecter' })).toBeVisible();
	await page.goto('/today');
	await expect(page).toHaveURL(/\/login$/);
});

test('all tasks view, filtered by space', async ({ loggedIn: page, api }) => {
	const perso = await api.inbox();
	const pro = await api.inbox('Pro');
	await api.createTask({ project_id: pro, title: 'Devis client' });
	await api.createTask({ project_id: pro, title: 'Relancer facture', due_date: parisDate(10) });
	await api.createTask({ project_id: perso, title: 'Réparer le vélo' });
	await page.getByRole('link', { name: 'Toutes les tâches' }).click();
	await expect(page.getByRole('heading', { level: 1, name: 'Toutes les tâches' })).toBeVisible();

	const visible = () =>
		page
			.locator('[data-testid="task-row"]')
			.evaluateAll((els) => els.map((e) => (e as HTMLElement).dataset.title).sort());
	await expect.poll(visible).toEqual(['Devis client', 'Relancer facture', 'Réparer le vélo']);

	await page.getByRole('radio', { name: 'Pro' }).click();
	await expect.poll(visible).toEqual(['Devis client', 'Relancer facture']);

	await page.getByRole('radio', { name: 'Perso' }).click();
	await expect.poll(visible).toEqual(['Réparer le vélo']);

	await page.getByRole('radio', { name: 'Tous' }).click();
	await expect.poll(visible).toEqual(['Devis client', 'Relancer facture', 'Réparer le vélo']);
	await expect(page.getByTestId('all-count')).toHaveText('3');
	await page.screenshot({ path: SCREENSHOT.replace('today.png', 'all.png'), fullPage: true });
});

test('a session whose account no longer exists goes back to login', async ({
	loggedIn: page,
	user
}) => {
	// E.g. after the dev database was reset: the token is still in localStorage
	// and not expired, but the server no longer knows the account.
	await deleteUser(user.id);
	await page.reload();
	await expect(page).toHaveURL(/\/login$/);
	await expect(page.getByRole('button', { name: 'Se connecter' })).toBeVisible();
	expect(await page.evaluate(() => localStorage.getItem('pocketbase_auth'))).toBeNull();
});
