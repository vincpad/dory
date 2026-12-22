<script lang="ts">
	import AddTask from './AddTask.svelte';
	import BulkBar from './BulkBar.svelte';
	import { selection } from '#lib/selection.svelte.ts';
	import QuickAdd from './QuickAdd.svelte';
	import TaskEditor from './TaskEditor.svelte';
	import TaskList from './TaskList.svelte';
	import ViewOptions from './ViewOptions.svelte';
	import { formatLongDate } from '#lib/dates.ts';
	import { t } from '#lib/i18n/fr.ts';
	import { store } from '#lib/store.svelte.ts';
	import type { Task, ViewName } from '#lib/types.ts';
	import { buildView } from '#lib/views.ts';

	let { view, projectId = '' }: { view: ViewName; projectId?: string } = $props();

	let editing = $state('');

	// A selection belongs to the list it was made in.
	$effect(() => {
		void view;
		void projectId;
		return () => selection.clear();
	});

	const prefs = $derived(store.viewPrefs(view));
	const sections = $derived(buildView(view, { ...store.context, projectId }, prefs));
	const project = $derived(projectId ? store.project(projectId) : undefined);
	const title = $derived(
		view === 'today'
			? t.views.today
			: view === 'upcoming'
				? t.views.upcoming
				: view === 'all'
					? t.views.all
					: (project?.name ?? '')
	);
	// The project name is redundant inside a project or under project headings.
	const showProject = $derived(view !== 'project' && prefs.group !== 'project');
	// Manual reordering only makes sense when the list shows the manual order
	// of a single project per section.
	const sortable = $derived(
		prefs.sort === 'manual' &&
			((view === 'project' && prefs.group === 'none') ||
				(view === 'all' && prefs.group === 'project'))
	);
</script>

<header>
	<div>
		<h1>{title}</h1>
		{#if view === 'today'}<p class="subtitle">{formatLongDate(store.today)}</p>{/if}
	</div>
	<div class="tools">
		<button
			class="btn"
			class:primary={selection.active}
			aria-pressed={selection.active}
			data-testid="select-mode"
			onclick={() => (selection.active ? selection.clear() : (selection.active = true))}
		>
			{selection.active ? t.select.done : t.select.start}
		</button>
		<ViewOptions {view} />
	</div>
</header>

<QuickAdd projectId={view === 'project' ? projectId : ''} />

<AddTask
	projectId={view === 'project' ? projectId : ''}
	defaultDate={view === 'today' ? store.today : ''}
/>

<TaskList {sections} {view} {sortable} {showProject} onopen={(task: Task) => (editing = task.id)} />

<BulkBar />

{#if editing}
	{#key editing}
		<TaskEditor
			taskId={editing}
			onclose={() => (editing = '')}
			onopen={(id: string) => (editing = id)}
		/>
	{/key}
{/if}

<style>
	header {
		display: flex;
		align-items: flex-start;
		justify-content: space-between;
		gap: 16px;
		margin-bottom: 12px;
	}

	.tools {
		display: flex;
		align-items: center;
		gap: 8px;
	}

	h1 {
		margin: 0;
		font-size: 1.6rem;
	}

	.subtitle {
		margin: 2px 0 0;
		color: var(--text-muted);
		font-size: 0.9rem;
	}
</style>
