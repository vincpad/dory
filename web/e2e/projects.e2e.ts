// Project management from the sidebar: create in a space, rename, share with
// another account by e-mail, archive and restore, delete.
import { createUser, dropUser, expect, test } from './fixtures';
import { Api } from './fixtures';

test('create, share, archive and delete a project', async ({ loggedIn: page, api }) => {
	const bob = await createUser('Bob');
	try {
		// Create "Vacances" in Perso: the app opens it.
		await page.getByTestId('add-project').click();
		// The colour swatches stay visible in both themes (their radio overlay is transparent).
		for (const scheme of ['light', 'dark'] as const) {
			await page.emulateMedia({ colorScheme: scheme });
			const radios = page.locator('dialog input[name="color"]');
			await expect(radios).toHaveCount(10);
			await expect(radios.first()).toHaveCSS('background-color', 'rgba(0, 0, 0, 0)');
			await page
				.locator('dialog')
				.screenshot({ path: `test-results/project-dialog-${scheme}.png` });
		}
		await page.getByTestId('project-name').fill('Vacances');
		await page.getByTestId('project-space').selectOption({ label: 'Perso' });
		await page.getByRole('button', { name: 'Créer le projet' }).click();
		await expect(page.getByRole('heading', { level: 1, name: 'Vacances' })).toBeVisible();
		const [project] = await api.list('projects', 'name = "Vacances"');
		const projectId = String(project.id);
		const [mine] = await api.list('project_members', `project_id = "${projectId}"`);
		expect(mine.role).toBe('owner');
		const perso = await api.list('spaces', 'name = "Perso"');
		expect(mine.space_id).toBe(perso[0].id);

		// Rename it.
		const nav = page.getByRole('navigation');
		await nav.getByRole('button', { name: 'Actions du projet Vacances' }).click();
		await page.getByRole('menuitem', { name: 'Modifier le projet' }).click();
		await page.getByTestId('project-name').fill('Vacances été');
		await page.getByRole('button', { name: 'Enregistrer' }).click();
		await expect(nav.getByRole('link', { name: 'Vacances été' })).toBeVisible();

		// Share it: unknown address refused, then Bob invited.
		await nav.getByRole('button', { name: 'Actions du projet Vacances été' }).click();
		await page.getByRole('menuitem', { name: 'Partager…' }).click();
		await page.getByTestId('invite-email').fill('nobody-here@example.test');
		await page.getByRole('button', { name: 'Inviter' }).click();
		await expect(page.getByRole('alert')).toHaveText("Impossible d'inviter cette adresse.");
		await page.getByTestId('invite-email').fill(bob.email.toUpperCase());
		await page.getByRole('button', { name: 'Inviter' }).click();
		await expect(page.getByTestId('project-members')).toContainText('Bob');
		await page.getByRole('button', { name: 'Fermer' }).click();
		const bobApi = new Api(bob);
		expect(await bobApi.count('projects', `id = "${projectId}"`)).toBe(1);

		// A task in it, then archive: the task leaves "Toutes les tâches".
		await api.createTask({ project_id: project.id, title: 'Réserver le camping' });
		await page.goto('/all');
		await expect(page.getByText('Réserver le camping')).toBeVisible();
		await nav.getByRole('button', { name: 'Actions du projet Vacances été' }).click();
		await page.getByRole('menuitem', { name: 'Archiver' }).click();
		await expect(page.getByText('Réserver le camping')).toHaveCount(0);
		await page.getByText('Archivés (1)').click();
		await page.getByRole('button', { name: 'Restaurer' }).click();
		await expect(nav.getByRole('link', { name: 'Vacances été' })).toBeVisible();

		// Delete: gone for Bob too, with its task.
		page.once('dialog', (d) => d.accept());
		await nav.getByRole('button', { name: 'Actions du projet Vacances été' }).click();
		await page.getByRole('menuitem', { name: 'Supprimer' }).click();
		await expect(nav.getByRole('link', { name: 'Vacances été' })).toHaveCount(0);
		expect(await bobApi.count('projects', `id = "${projectId}" && deleted_at = ""`)).toBe(0);
		expect(await bobApi.count('tasks', `project_id = "${projectId}" && deleted_at = ""`)).toBe(0);
	} finally {
		await dropUser(bob.id);
	}
});
