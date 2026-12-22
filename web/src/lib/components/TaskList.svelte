<script lang="ts">
	import TaskRow from './TaskRow.svelte';
	import { store } from '#lib/store.svelte.ts';
	import { t } from '#lib/i18n/fr.ts';
	import type { Task, ViewName } from '#lib/types.ts';
	import type { Section } from '#lib/views.ts';

	interface Props {
		sections: Section[];
		view: ViewName;
		sortable: boolean;
		showProject: boolean;
		onopen: (task: Task) => void;
	}

	let { sections, view, sortable, showProject, onopen }: Props = $props();
</script>

{#if sections.length === 0}
	<p class="empty">{t.views.empty}</p>
{/if}

{#each sections as section (section.key)}
	{@const siblings = section.rows.map((r) => r.task)}
	<section data-testid="section" data-section={section.key}>
		{#if section.title}
			<h2
				class:overdue={section.key === 'overdue'}
				class:today={section.key === 'today' || section.key === store.today}
			>
				{section.title}
			</h2>
		{/if}
		<ul>
			{#each section.rows as row (row.task.id)}
				<TaskRow
					task={row.task}
					{view}
					{siblings}
					{sortable}
					{showProject}
					children={row.children}
					progress={row.progress}
					parentTitle={row.parentTitle}
					{onopen}
				/>
			{/each}
		</ul>
	</section>
{/each}

<style>
	section {
		margin-bottom: 24px;
	}

	h2 {
		font-size: 0.9rem;
		font-weight: 600;
		margin: 0 0 8px;
		color: var(--text-muted);
	}

	h2.overdue {
		color: var(--overdue);
	}

	h2.today {
		color: var(--today);
	}

	ul {
		margin: 0;
		padding: 0;
	}

	.empty {
		color: var(--text-muted);
		text-align: center;
		margin-top: 48px;
	}
</style>
