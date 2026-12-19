<script lang="ts">
	import { t } from '#lib/i18n/fr.ts';
	import { store } from '#lib/store.svelte.ts';
	import type { GroupBy, SortBy, ViewName } from '#lib/types.ts';

	let { view }: { view: ViewName } = $props();

	const sorts: SortBy[] = ['default', 'due', 'priority', 'created', 'manual'];
	const groups: Record<ViewName, GroupBy[]> = {
		today: ['none', 'project', 'space', 'priority', 'label', 'assignee'],
		upcoming: ['day', 'none', 'project', 'space', 'priority', 'label', 'assignee'],
		project: ['none', 'priority', 'label', 'assignee'],
		all: ['project', 'space', 'none', 'day', 'priority', 'label', 'assignee']
	};

	const prefs = $derived(store.viewPrefs(view));

	function setSort(event: Event) {
		void store.setViewPrefs(view, {
			...prefs,
			sort: (event.target as HTMLSelectElement).value as SortBy
		});
	}

	function setGroup(event: Event) {
		void store.setViewPrefs(view, {
			...prefs,
			group: (event.target as HTMLSelectElement).value as GroupBy
		});
	}
</script>

<details>
	<summary>{t.views.options}</summary>
	<div class="panel">
		<label>
			<span>{t.views.sortBy}</span>
			<select value={prefs.sort} onchange={setSort}>
				{#each sorts as s (s)}<option value={s}>{t.views.sort[s]}</option>{/each}
			</select>
		</label>
		<label>
			<span>{t.views.groupBy}</span>
			<select value={prefs.group} onchange={setGroup}>
				{#each groups[view] as g (g)}<option value={g}>{t.views.group[g]}</option>{/each}
			</select>
		</label>
	</div>
</details>

<style>
	details {
		position: relative;
	}

	summary {
		cursor: pointer;
		color: var(--text-muted);
		font-size: 0.9rem;
		list-style: none;
		padding: 4px 8px;
		border-radius: 6px;
	}

	summary:hover {
		background: var(--bg-hover);
	}

	.panel {
		position: absolute;
		right: 0;
		top: 110%;
		z-index: 10;
		background: var(--bg);
		border: 1px solid var(--border);
		border-radius: var(--radius);
		box-shadow: var(--shadow);
		padding: 12px;
		display: flex;
		flex-direction: column;
		gap: 10px;
		min-width: 220px;
	}

	label {
		display: flex;
		flex-direction: column;
		gap: 4px;
		font-size: 0.85rem;
		color: var(--text-muted);
	}
</style>
