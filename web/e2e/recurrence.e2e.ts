// Completing a recurring task (server-side, POST /api/tasks/{id}/complete).
import { expect, parisDate, test } from './fixtures';

const CODES = ['SU', 'MO', 'TU', 'WE', 'TH', 'FR', 'SA'];
const PLURALS = ['dimanches', 'lundis', 'mardis', 'mercredis', 'jeudis', 'vendredis', 'samedis'];

test('completing a recurring task moves it to its next occurrence', async ({
	loggedIn: page,
	api
}) => {
	const today = parisDate();
	const weekday = new Date(`${today}T12:00:00Z`).getUTCDay();
	const inbox = await api.inbox();
	const task = await api.createTask({
		project_id: inbox,
		title: 'Sortir les poubelles',
		due_date: today,
		due_time: '20:00',
		rrule: `FREQ=WEEKLY;BYDAY=${CODES[weekday]}`
	});
	await api.createTask({ project_id: inbox, parent_id: task.id, title: 'Tri', status: 'done' });
	await page.reload();

	// The editor explains the rule and previews the following occurrence.
	await page.getByRole('button', { name: 'Modifier « Sortir les poubelles »' }).click();
	const details = page.getByRole('dialog').getByTestId('recurrence-details');
	await expect(details).toContainText(`Tous les ${PLURALS[weekday]}`);
	await expect(details).toContainText('Après celle-ci :');
	await page.getByRole('dialog').getByRole('button', { name: 'Annuler' }).last().click();

	// No "complete the subtasks too?" question for a recurring parent.
	page.once('dialog', () => {
		throw new Error('unexpected confirm() for a recurring task');
	});
	await page.getByRole('checkbox', { name: 'Terminer « Sortir les poubelles »' }).click();
	await expect(page.locator('[data-title="Sortir les poubelles"]')).toHaveCount(0);

	const next = parisDate(7);
	await expect.poll(async () => (await api.getTask(task.id)).due_date).toBe(next);
	const after = await api.getTask(task.id);
	expect(after.status).toBe('open');
	expect(after.due_time).toBe('20:00');
	expect(await api.count('completions', `task_id="${task.id}" && occurrence_date="${today}"`)).toBe(
		1
	);
	expect(await api.count('tasks', `parent_id="${task.id}" && status="open"`)).toBe(1);

	await page.getByRole('link', { name: 'À venir' }).click();
	await expect(page.locator('[data-title="Sortir les poubelles"]')).toBeVisible();
});
