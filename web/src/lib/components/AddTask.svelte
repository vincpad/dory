<script lang="ts">
	import { t } from '#lib/i18n/fr.ts';
	import { store } from '#lib/store.svelte.ts';
	import type { Priority } from '#lib/types.ts';

	interface Props {
		/** Default project (else the default inbox). */
		projectId?: string;
		/** Creates subtasks of this task. */
		parentId?: string;
		defaultDate?: string;
		label?: string;
	}

	let { projectId = '', parentId = '', defaultDate = '', label = t.task.add }: Props = $props();

	let open = $state(false);
	let title = $state('');
	let dueDate = $state('');
	let dueTime = $state('');
	let priority = $state<Priority>(4);
	let project = $state('');
	let busy = $state(false);
	let titleInput = $state<HTMLInputElement>();

	function start() {
		dueDate = defaultDate;
		dueTime = '';
		priority = 4;
		project = projectId || store.defaultProjectId();
		open = true;
		queueMicrotask(() => titleInput?.focus());
	}

	async function submit(event: SubmitEvent) {
		event.preventDefault();
		if (!title.trim()) return;
		busy = true;
		try {
			await store.createTask({
				title: title.trim(),
				due_date: dueDate,
				due_time: dueTime,
				priority,
				project_id: parentId ? projectId : project,
				parent_id: parentId
			});
			title = '';
			titleInput?.focus();
		} catch (err) {
			console.error(err);
			alert(t.errors.generic);
		} finally {
			busy = false;
		}
	}
</script>

{#if !open}
	<button class="add" onclick={start}><span aria-hidden="true">＋</span> {label}</button>
{:else}
	<form onsubmit={submit} aria-label={label}>
		<input
			bind:this={titleInput}
			bind:value={title}
			class="title"
			placeholder={t.task.titlePlaceholder}
			aria-label={t.task.title}
			required
		/>
		<div class="fields">
			<input type="date" bind:value={dueDate} aria-label={t.task.dueDate} />
			<input type="time" bind:value={dueTime} aria-label={t.task.dueTime} disabled={!dueDate} />
			<select bind:value={priority} aria-label={t.task.priority}>
				{#each [1, 2, 3, 4] as p (p)}<option value={p}>P{p}</option>{/each}
			</select>
			{#if !parentId}
				<select bind:value={project} aria-label={t.task.project}>
					{#each store.myProjects as p (p.id)}
						<option value={p.id}>
							{p.name}{p.is_inbox
								? ` · ${store.context.spaceNames.get(store.projectSpace.get(p.id) ?? '')}`
								: ''}
						</option>
					{/each}
				</select>
			{/if}
		</div>
		<div class="actions">
			<button type="button" class="btn" onclick={() => (open = false)}>{t.common.cancel}</button>
			<button type="submit" class="btn primary" disabled={busy || !title.trim()}>{label}</button>
		</div>
	</form>
{/if}

<style>
	.add {
		border: none;
		background: none;
		color: var(--text-muted);
		padding: 8px 4px;
		display: flex;
		gap: 8px;
		align-items: center;
	}

	.add:hover {
		color: var(--accent);
	}

	form {
		border: 1px solid var(--border);
		border-radius: var(--radius);
		padding: 10px;
		display: flex;
		flex-direction: column;
		gap: 8px;
		margin: 6px 0 16px;
	}

	.title {
		border: none;
		font-weight: 500;
		padding: 4px;
	}

	.fields {
		display: flex;
		flex-wrap: wrap;
		gap: 6px;
	}

	.actions {
		display: flex;
		justify-content: flex-end;
		gap: 6px;
	}
</style>
