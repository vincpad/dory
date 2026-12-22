<script lang="ts">
	import { formatDue } from '#lib/dates.ts';
	import { doneDays } from '#lib/history.ts';
	import { t } from '#lib/i18n/fr.ts';
	import { store } from '#lib/store.svelte.ts';
	import type { Task } from '#lib/types.ts';

	const days = $derived(doneDays(store.tasks, store.today, store.inScope));

	function projectName(task: Task): string {
		const p = store.project(task.project_id);
		return p?.name ?? '';
	}
</script>

<header><h1>{t.history.done}</h1></header>

{#if days.length === 0}
	<p class="empty">{t.history.doneEmpty}</p>
{/if}

{#each days as day (day.date)}
	<section data-testid="done-day">
		<h2 class:today={day.date === store.today}>{day.title}</h2>
		<ul>
			{#each day.tasks as task (task.id)}
				<li data-title={task.title}>
					<span class="check" aria-hidden="true">✓</span>
					<span class="main">
						<span class="title">{task.title}</span>
						<span class="meta">
							{projectName(task)}
							{#if task.due_date}· {formatDue(task.due_date, store.today)}{/if}
						</span>
					</span>
					<button class="btn" onclick={() => store.toggleComplete(task)}>{t.history.reopen}</button>
				</li>
			{/each}
		</ul>
	</section>
{/each}

<style>
	h1 {
		margin: 0 0 12px;
		font-size: 1.6rem;
		font-weight: 600;
	}

	h2 {
		font-size: 0.9rem;
		font-weight: 600;
		margin: 20px 0 8px;
		color: var(--text-muted);
	}

	h2.today {
		color: var(--today);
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

	.check {
		width: 20px;
		height: 20px;
		border-radius: 50%;
		background: var(--text-muted);
		color: var(--bg);
		display: grid;
		place-items: center;
		font-size: 0.75rem;
		flex-shrink: 0;
	}

	.main {
		flex: 1;
		display: flex;
		flex-direction: column;
	}

	.title {
		text-decoration: line-through;
		color: var(--text-muted);
	}

	.meta {
		font-size: 0.85rem;
		color: var(--text-muted);
	}

	.empty {
		color: var(--text-muted);
		text-align: center;
		margin-top: 40px;
	}
</style>
