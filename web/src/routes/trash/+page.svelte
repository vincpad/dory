<script lang="ts">
	import { formatLongDate } from '#lib/dates.ts';
	import {
		completionDay,
		formatBytes,
		restoreSet,
		trashItems,
		type TrashItem
	} from '#lib/history.ts';
	import { t } from '#lib/i18n/fr.ts';
	import { store } from '#lib/store.svelte.ts';
	import type { Task } from '#lib/types.ts';

	let deleted = $state<Task[]>([]);
	let stats = $state({ count: 0, bytes: 0 });
	let loading = $state(true);
	let busy = $state(false);
	let error = $state('');

	const items = $derived(trashItems(deleted));

	async function load() {
		error = '';
		try {
			[deleted, stats] = await Promise.all([store.loadTrash(), store.trashStats()]);
		} catch (err) {
			console.error(err);
			error = t.errors.generic;
		} finally {
			loading = false;
		}
	}

	$effect(() => {
		void load();
	});

	async function restore(item: TrashItem) {
		busy = true;
		try {
			await store.restore(restoreSet(item));
			await load();
		} finally {
			busy = false;
		}
	}

	async function empty() {
		if (!confirm(t.history.confirmEmpty(stats.count, formatBytes(stats.bytes)))) return;
		busy = true;
		try {
			await store.emptyTrash();
			await load();
		} catch (err) {
			console.error(err);
			error = t.errors.generic;
		} finally {
			busy = false;
		}
	}

	// Deletion day in the task's time zone (same conversion as completions).
	const deletedOn = (task: Task) => {
		const date = formatLongDate(completionDay({ ...task, completed_at: task.deleted_at }));
		return date.charAt(0).toLowerCase() + date.slice(1);
	};
</script>

<header>
	<h1>{t.history.trash}</h1>
	{#if stats.count > 0}
		<div class="summary">
			<span data-testid="trash-summary">
				{t.history.trashSummary(stats.count, formatBytes(stats.bytes))}
			</span>
			<button class="btn danger" onclick={empty} disabled={busy}>{t.history.emptyTrash}</button>
		</div>
	{/if}
</header>

{#if error}<p class="error" role="alert">{error}</p>{/if}
{#if !loading && items.length === 0}
	<p class="empty">{t.history.trashEmpty}</p>
{/if}

<ul>
	{#each items as item (item.task.id)}
		{@const project = store.project(item.task.project_id)}
		<li data-title={item.task.title}>
			<span class="main">
				<span class="title">{item.task.title}</span>
				<span class="meta">
					{project?.name ?? t.history.projectGone} · {t.history.deletedOn(deletedOn(item.task))}
					{#if item.children.length}· {t.history.withSubtasks(item.children.length)}{/if}
				</span>
			</span>
			<button class="btn" onclick={() => restore(item)} disabled={busy || !project}>
				{t.history.restore}
			</button>
		</li>
	{/each}
</ul>

{#if items.length > 0}<p class="note">{t.history.shared}</p>{/if}

<style>
	header {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		justify-content: space-between;
		gap: 12px;
		margin-bottom: 12px;
	}

	h1 {
		margin: 0;
		font-size: 1.6rem;
		font-weight: 600;
	}

	.summary {
		display: flex;
		align-items: center;
		gap: 12px;
		color: var(--text-muted);
	}

	ul {
		list-style: none;
		margin: 0;
		padding: 0;
	}

	li {
		display: flex;
		align-items: center;
		gap: 10px;
		padding: 10px 12px;
		margin-bottom: 6px;
		background: var(--glass);
		border: 1px solid var(--border);
		border-radius: var(--radius);
	}

	.main {
		flex: 1;
		display: flex;
		flex-direction: column;
	}

	.meta,
	.note {
		font-size: 0.85rem;
		color: var(--text-muted);
	}

	.empty {
		color: var(--text-muted);
		text-align: center;
		margin-top: 40px;
	}

	.error {
		color: var(--danger, #c0392b);
	}
</style>
