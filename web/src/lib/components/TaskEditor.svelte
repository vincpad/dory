<script lang="ts">
	import DueField from './DueField.svelte';
	import TaskPhotos from './TaskPhotos.svelte';
	import AddTask from './AddTask.svelte';
	import { formatDue } from '#lib/dates.ts';
	import { nextOccurrence } from '#lib/occurrence.ts';
	import { describeRRule } from '#lib/recurrence.ts';
	import { t } from '#lib/i18n/fr.ts';
	import { store } from '#lib/store.svelte.ts';
	import type { Priority, Task } from '#lib/types.ts';

	interface Props {
		taskId: string;
		onclose: () => void;
		/** Opens another task in the editor (a subtask). */
		onopen?: (taskId: string) => void;
	}

	let { taskId, onclose, onopen }: Props = $props();

	let dialog = $state<HTMLDialogElement>();
	let busy = $state(false);

	// Editable copy, initialised once: the parent re-creates the editor
	// ({#key}) for each task.
	// svelte-ignore state_referenced_locally
	const initial = store.task(taskId);
	let title = $state(initial?.title ?? '');
	let description = $state(initial?.description ?? '');
	let dueDate = $state(initial?.due_date ?? '');
	let dueTime = $state(initial?.due_time ?? '');
	let priority = $state<Priority>(initial?.priority ?? 4);
	let projectId = $state(initial?.project_id ?? '');
	let assigneeId = $state(initial?.assignee_id ?? '');
	let rrule = $state(initial?.rrule ?? '');
	let recurrenceMode = $state(initial?.recurrence_mode ?? 'fixed');
	let catchUp = $state(initial?.catch_up ?? false);

	// Preview of the occurrence that follows the current one (shared logic
	// with the server: web/src/lib/occurrence.ts).
	const recurrencePreview = $derived.by(() => {
		if (!rrule.trim() || !dueDate) return { label: '', next: '', error: false };
		try {
			const label = describeRRule(rrule.trim().toUpperCase(), recurrenceMode);
			const next = nextOccurrence({
				rrule: rrule.trim().toUpperCase(),
				mode: recurrenceMode,
				catchUp,
				dueDate,
				completedOn: dueDate,
				today: store.today
			});
			return {
				label,
				next: next.ended
					? t.task.seriesEnds
					: t.task.nextAfter(formatDue(next.nextDueDate, store.today)),
				error: false
			};
		} catch {
			return { label: '', next: '', error: true };
		}
	});

	const task = $derived(store.task(taskId));
	const subtasks = $derived(store.children(taskId).filter((c) => !c.deleted_at));
	const members = $derived(store.membersOf(projectId));
	const isSubtask = $derived(!!task?.parent_id);

	$effect(() => {
		dialog?.showModal();
	});

	async function save(event: SubmitEvent) {
		event.preventDefault();
		if (await persist()) close();
	}

	/** Saves the form; false when invalid or refused. */
	async function persist(): Promise<boolean> {
		if (!task || !title.trim()) return false;
		busy = true;
		try {
			const patch: Partial<Task> = {
				title: title.trim(),
				description,
				due_date: dueDate,
				due_time: dueDate ? dueTime : '',
				priority,
				assignee_id: members.some((m) => m.id === assigneeId) ? assigneeId : '',
				rrule: rrule.trim().toUpperCase(),
				recurrence_mode: recurrenceMode,
				catch_up: catchUp
			};
			if (!isSubtask) patch.project_id = projectId;
			await store.updateTask(task.id, patch);
			return true;
		} catch (err) {
			console.error(err);
			alert(t.errors.generic);
			return false;
		} finally {
			busy = false;
		}
	}

	/** Keeps this task's edits, then edits the subtask. */
	async function openSubtask(id: string) {
		if (await persist()) onopen?.(id);
	}

	async function remove() {
		if (!task) return;
		const message = subtasks.length
			? t.task.confirmDeleteWithSubtasks(subtasks.length)
			: t.task.confirmDelete;
		if (!confirm(message)) return;
		await store.deleteTask(task);
		close();
	}

	function close() {
		dialog?.close();
	}
</script>

<dialog bind:this={dialog} {onclose} aria-label={t.task.edit}>
	{#if task}
		<form onsubmit={save}>
			<input class="title" bind:value={title} aria-label={t.task.title} required />
			<textarea
				bind:value={description}
				aria-label={t.task.description}
				placeholder={t.task.description}
				rows="3"></textarea>
			<div class="grid">
				<div class="due-cell">
					<span>{t.task.dueDate}</span>
					<DueField bind:date={dueDate} bind:time={dueTime} />
				</div>
				<label>
					<span>{t.task.priority}</span>
					<select bind:value={priority}>
						{#each [1, 2, 3, 4] as p (p)}<option value={p}>P{p}</option>{/each}
					</select>
				</label>
				{#if !isSubtask}
					<label>
						<span>{t.task.project}</span>
						<select bind:value={projectId}>
							{#each store.myProjects as p (p.id)}
								<option value={p.id}>
									{p.name}{p.is_inbox
										? ` · ${store.context.spaceNames.get(store.projectSpace.get(p.id) ?? '')}`
										: ''}
								</option>
							{/each}
						</select>
					</label>
				{/if}
				{#if !isSubtask}
					<label class="wide">
						<span>{t.task.recurrence}</span>
						<input
							bind:value={rrule}
							placeholder={t.task.noRecurrence}
							aria-label={t.task.rrule}
							class="mono"
						/>
					</label>
				{/if}
				{#if members.length > 1}
					<label>
						<span>{t.task.assignee}</span>
						<select bind:value={assigneeId}>
							<option value="">{t.task.nobody}</option>
							{#each members as m (m.id)}<option value={m.id}>{m.name || m.email}</option>{/each}
						</select>
					</label>
				{/if}
			</div>

			{#if rrule.trim()}
				<div class="recurrence" data-testid="recurrence-details">
					{#if recurrencePreview.error}
						<span class="error">{t.task.invalidRule}</span>
					{:else}
						<span>↻ {recurrencePreview.label}</span>
						{#if recurrencePreview.next}<span class="muted">{recurrencePreview.next}</span>{/if}
					{/if}
					<select bind:value={recurrenceMode} aria-label={t.task.recurrence}>
						<option value="fixed">{t.task.modeFixed}</option>
						<option value="after_completion">{t.task.modeAfter}</option>
					</select>
					<label class="inline">
						<input type="checkbox" bind:checked={catchUp} />
						{t.task.catchUp}
					</label>
				</div>
			{/if}

			{#if task}<TaskPhotos {task} />{/if}

			{#if !isSubtask}
				<section aria-label={t.task.subtasks}>
					<h3>{t.task.subtasks}</h3>
					<ul>
						{#each subtasks as sub (sub.id)}
							<li>
								<div class="sub">
									<input
										type="checkbox"
										checked={sub.status === 'done'}
										aria-label="{sub.status === 'done'
											? t.task.reopen
											: t.task.complete} « {sub.title} »"
										onchange={() => store.toggleComplete(sub)}
									/>
									<button
										type="button"
										class="sub-title"
										class:done={sub.status === 'done'}
										aria-label="{t.task.edit} « {sub.title} »"
										onclick={() => openSubtask(sub.id)}
									>
										{sub.title}
									</button>
								</div>
							</li>
						{/each}
					</ul>
					<AddTask projectId={task.project_id} parentId={task.id} label={t.task.addSubtask} />
				</section>
			{/if}

			<div class="actions">
				<button type="button" class="btn danger" onclick={remove}>{t.common.delete}</button>
				<span class="spacer"></span>
				<button type="button" class="btn" onclick={close}>{t.common.cancel}</button>
				<button type="submit" class="btn primary" disabled={busy}>{t.common.save}</button>
			</div>
		</form>
	{/if}
</dialog>

<style>
	dialog {
		border: 1px solid var(--border);
		border-radius: 12px;
		padding: 20px;
		width: min(560px, 94vw);
		background: var(--bg);
		color: var(--text);
		box-shadow: var(--shadow);
	}

	dialog::backdrop {
		background: rgb(0 0 0 / 0.3);
	}

	form {
		display: flex;
		flex-direction: column;
		gap: 12px;
	}

	.title {
		font-size: 1.15rem;
		font-weight: 600;
		border: none;
		padding: 4px 0;
	}

	.due-cell {
		grid-column: span 2;
		display: flex;
		flex-direction: column;
		gap: 4px;
	}

	.grid {
		display: grid;
		grid-template-columns: repeat(auto-fill, minmax(140px, 1fr));
		gap: 10px;
	}

	label {
		display: flex;
		flex-direction: column;
		gap: 4px;
		font-size: 0.85rem;
		color: var(--text-muted);
	}

	h3 {
		font-size: 0.9rem;
		margin: 8px 0 4px;
	}

	ul {
		list-style: none;
		margin: 0;
		padding: 0;
	}

	.sub {
		display: flex;
		flex-direction: row;
		align-items: center;
		gap: 8px;
		color: var(--text);
		font-size: 0.95rem;
		padding: 4px 0;
	}

	.sub-title {
		border: none;
		background: none;
		color: inherit;
		font: inherit;
		text-align: left;
		padding: 2px 4px;
		border-radius: 4px;
		cursor: pointer;
	}

	.sub-title:hover,
	.sub-title:focus-visible {
		background: var(--bg-hover);
	}

	.done {
		text-decoration: line-through;
		color: var(--text-muted);
	}

	.actions {
		display: flex;
		gap: 8px;
	}

	.wide {
		grid-column: 1 / -1;
	}

	.mono {
		font-family: ui-monospace, monospace;
		font-size: 0.85rem;
	}

	.recurrence {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		gap: 6px 12px;
		font-size: 0.9rem;
	}

	.recurrence .muted {
		color: var(--text-muted);
	}

	.recurrence .error {
		color: var(--danger);
	}

	.inline {
		flex-direction: row;
		align-items: center;
		gap: 6px;
		color: var(--text);
	}

	.spacer {
		flex: 1;
	}
</style>
