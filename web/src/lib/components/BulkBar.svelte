<script lang="ts">
	// Actions on the selected tasks: one date, another project, or grouping
	// them under one task (as its subtasks).
	import DueField from './DueField.svelte';
	import { parentCandidates } from '#lib/bulk.ts';
	import { t } from '#lib/i18n/fr.ts';
	import { selection } from '#lib/selection.svelte.ts';
	import { store } from '#lib/store.svelte.ts';
	import type { Task } from '#lib/types.ts';

	const selected = $derived(
		selection.ids.map((id) => store.task(id)).filter((x): x is Task => !!x && !x.deleted_at)
	);
	let dueDate = $state('');
	let dueTime = $state('');
	let message = $state('');
	let busy = $state(false);
	let grouping = $state(false);
	let dialog = $state<HTMLDialogElement>();
	let parentChoice = $state('');
	let newTitle = $state('');

	async function run(action: () => Promise<void>) {
		busy = true;
		message = '';
		try {
			await action();
		} catch (err) {
			console.error(err);
			message = t.errors.generic;
		} finally {
			busy = false;
		}
	}

	// Picking a date in the field applies it to the whole selection.
	let applied = '';
	$effect(() => {
		const key = `${dueDate}|${dueTime}`;
		if (key === applied || (!dueDate && !applied)) return;
		applied = key;
		const ids = selection.ids;
		void run(() => store.bulkSetDue(ids, dueDate, dueTime));
	});

	function move(event: Event) {
		const select = event.currentTarget as HTMLSelectElement;
		const projectId = select.value;
		select.value = '';
		if (projectId) void run(async () => void (await store.bulkMove(selection.ids, projectId)));
	}

	function openGroup() {
		parentChoice = parentCandidates(selected)[0]?.id ?? '';
		newTitle = '';
		grouping = true;
		queueMicrotask(() => dialog?.showModal());
	}

	async function group(event: SubmitEvent) {
		event.preventDefault();
		if (!parentChoice && !newTitle.trim()) return;
		await run(async () => {
			const blocked = await store.groupUnder(selection.ids, parentChoice, newTitle);
			if (blocked.length)
				message = t.select.blocked(blocked.map((b) => `« ${b.title} »`).join(', '));
		});
		dialog?.close();
		if (!message) selection.clear();
	}
</script>

{#if selection.active}
	<div
		class="bar"
		role="toolbar"
		aria-label={t.select.count(selected.length)}
		data-testid="bulk-bar"
	>
		<strong>{t.select.count(selected.length)}</strong>
		{#if selected.length > 0}
			<DueField bind:date={dueDate} bind:time={dueTime} />
			<select onchange={move} aria-label={t.select.moveTo} disabled={busy}>
				<option value="">{t.select.moveTo}</option>
				{#each store.myProjects as p (p.id)}
					<option value={p.id}>
						{p.is_inbox
							? `${p.name} · ${store.sortedSpaces.find((s) => s.id === store.projectSpace.get(p.id))?.name ?? ''}`
							: p.name}
					</option>
				{/each}
			</select>
			<button class="btn" onclick={openGroup} disabled={busy || selected.length < 2}>
				{t.select.group}
			</button>
		{:else}
			<span class="hint">{t.select.hint}</span>
		{/if}
		<span class="spacer"></span>
		<button class="btn" onclick={() => selection.clear()}>{t.select.done}</button>
		{#if message}<p class="message" role="status">{message}</p>{/if}
	</div>
{/if}

{#if grouping}
	<dialog bind:this={dialog} onclose={() => (grouping = false)} aria-label={t.select.groupTitle}>
		<form onsubmit={group}>
			<h2>{t.select.groupTitle}</h2>
			{#each parentCandidates(selected) as candidate (candidate.id)}
				<label class="choice">
					<input type="radio" name="parent" value={candidate.id} bind:group={parentChoice} />
					{t.select.groupUnder(candidate.title)}
				</label>
			{/each}
			<label class="choice">
				<input type="radio" name="parent" value="" bind:group={parentChoice} />
				{t.select.newParent}
			</label>
			{#if parentChoice === ''}
				<!-- svelte-ignore a11y_autofocus -->
				<input
					bind:value={newTitle}
					placeholder={t.select.newParentPlaceholder}
					aria-label={t.select.newParentPlaceholder}
					autofocus
					required
				/>
			{/if}
			<div class="actions">
				<button type="button" class="btn" onclick={() => dialog?.close()}>{t.common.cancel}</button>
				<button type="submit" class="btn primary" disabled={busy}>{t.select.groupConfirm}</button>
			</div>
		</form>
	</dialog>
{/if}

<style>
	.bar {
		position: sticky;
		bottom: 0;
		z-index: 15;
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		gap: 10px;
		margin-top: 16px;
		padding: 10px 14px;
		background: var(--bg);
		border: 1px solid var(--border);
		border-radius: 12px;
		box-shadow: var(--shadow);
	}

	.spacer {
		flex: 1;
	}

	.hint,
	.message {
		color: var(--text-muted);
		font-size: 0.9rem;
		margin: 0;
	}

	.message {
		flex-basis: 100%;
	}

	dialog {
		border: 1px solid var(--border);
		border-radius: 12px;
		padding: 20px 24px;
		width: min(420px, 94vw);
		background: var(--bg);
		color: var(--text);
		box-shadow: var(--shadow);
	}

	dialog::backdrop {
		background: rgb(0 0 0 / 0.3);
	}

	h2 {
		margin: 0 0 12px;
		font-size: 1.1rem;
	}

	.choice {
		display: flex;
		align-items: center;
		gap: 8px;
		padding: 4px 0;
	}

	form > input {
		width: 100%;
		margin: 6px 0;
	}

	.actions {
		display: flex;
		justify-content: flex-end;
		gap: 8px;
		margin-top: 12px;
	}
</style>
