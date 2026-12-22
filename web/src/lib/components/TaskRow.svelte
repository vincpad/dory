<script lang="ts">
	import { selection } from '#lib/selection.svelte.ts';
	import TaskRow from './TaskRow.svelte';
	import { formatDue, isOverdue } from '#lib/dates.ts';
	import { dnd, resetDnd, sameLevel } from '#lib/dnd.svelte.ts';
	import { t } from '#lib/i18n/fr.ts';
	import { keyForDrop } from '#lib/order.ts';
	import { store } from '#lib/store.svelte.ts';
	import type { Task, ViewName } from '#lib/types.ts';
	import type { Progress } from '#lib/views.ts';

	interface Props {
		task: Task;
		view: ViewName;
		/** Siblings in display order, for drag & drop. */
		siblings: Task[];
		sortable: boolean;
		/** Show the project name (hidden when the list is already by project). */
		showProject?: boolean;
		children?: Task[];
		progress?: Progress;
		parentTitle?: string;
		onopen: (task: Task) => void;
	}

	let {
		task,
		view,
		siblings,
		sortable,
		showProject = true,
		children = [],
		progress,
		parentTitle,
		onopen
	}: Props = $props();

	let expanded = $state(true);

	const done = $derived(task.status === 'done');
	const overdue = $derived(!done && isOverdue(task.due_date, store.today));
	const dueToday = $derived(task.due_date === store.today);
	const project = $derived(store.project(task.project_id));
	const assignee = $derived(store.users.find((u) => u.id === task.assignee_id));
	// In Today, "Aujourd'hui" on every row is noise: show only the time.
	const dueLabel = $derived.by(() => {
		if (!task.due_date) return '';
		const time = task.due_time;
		if (view === 'today' && task.due_date === store.today) return time;
		return `${formatDue(task.due_date, store.today)}${time ? ` ${time}` : ''}`;
	});
	// Inboxes share their name: qualify them with the space.
	const projectLabel = $derived(
		project?.is_inbox
			? `${project.name} · ${store.context.spaceNames.get(store.projectSpace.get(project.id) ?? '') ?? ''}`
			: (project?.name ?? '')
	);
	const dropClass = $derived(dnd.overId === task.id && dnd.dragging ? `drop-${dnd.placement}` : '');

	async function toggle() {
		const open = store.children(task.id).filter((c) => c.status !== 'done' && !c.deleted_at);
		// A recurring parent unchecks its subtasks at each occurrence: no question.
		const withSubtasks =
			!done &&
			!task.rrule &&
			open.length > 0 &&
			confirm(t.task.confirmCompleteSubtasks(open.length));
		await store.toggleComplete(task, withSubtasks);
	}

	function dragStart(event: DragEvent) {
		dnd.dragging = task;
		event.dataTransfer?.setData('text/plain', task.id);
		if (event.dataTransfer) event.dataTransfer.effectAllowed = 'move';
	}

	function dragOver(event: DragEvent) {
		if (!sortable || !dnd.dragging || !sameLevel(dnd.dragging, task)) return;
		event.preventDefault();
		event.stopPropagation();
		const rect = (event.currentTarget as HTMLElement).getBoundingClientRect();
		dnd.overId = task.id;
		dnd.placement = event.clientY < rect.top + rect.height / 2 ? 'before' : 'after';
	}

	async function drop(event: DragEvent) {
		const moved = dnd.dragging;
		if (!sortable || !moved || !sameLevel(moved, task)) return;
		event.preventDefault();
		event.stopPropagation();
		const key = keyForDrop(siblings, moved.id, task.id, dnd.placement);
		resetDnd();
		if (key) await store.moveTask(moved, key);
	}
</script>

<li class="task" class:done data-testid="task-row" data-task-id={task.id} data-title={task.title}>
	<div
		class="row {dropClass}"
		class:selected={selection.has(task.id)}
		draggable={sortable}
		role="group"
		aria-label={task.title}
		ondragstart={dragStart}
		ondragover={dragOver}
		ondragleave={() => dnd.overId === task.id && (dnd.overId = '')}
		ondrop={drop}
		ondragend={resetDnd}
	>
		{#if sortable}<span class="handle" title={t.task.dragHandle} aria-hidden="true">⋮⋮</span>{/if}
		<button
			class="check p{task.priority}"
			role="checkbox"
			aria-checked={done}
			aria-label="{done ? t.task.reopen : t.task.complete} « {task.title} »"
			onclick={toggle}
		>
			{#if done}✓{/if}
		</button>
		<button
			class="main"
			onclick={(e) =>
				selection.active || e.ctrlKey || e.metaKey ? selection.toggle(task.id) : onopen(task)}
			aria-pressed={selection.active ? selection.has(task.id) : undefined}
			aria-label="{selection.active ? t.select.task : t.task.edit} « {task.title} »"
		>
			{#if parentTitle}<span class="parent">{parentTitle} ›</span>{/if}
			<span class="title">{task.title}</span>
			{#if task.description}<span class="description">{task.description}</span>{/if}
			<span class="meta">
				{#if task.status === 'to_parse'}<span class="chip warn">{t.task.toParse}</span>{/if}
				{#if dueLabel}
					<span class="chip due" class:overdue class:today={dueToday && !overdue}>
						{dueLabel}
						{#if task.rrule}<span title={t.task.recurring}>↻</span>{/if}
					</span>
				{/if}
				{#if task.photos?.length}
					<span class="chip" title={t.photos.title}>📷 {task.photos.length}</span>
				{/if}
				{#if progress && progress.total > 0}
					<span class="chip" data-testid="progress">☑ {progress.done}/{progress.total}</span>
				{/if}
				{#if assignee}<span class="chip">@{assignee.name || assignee.email}</span>{/if}
				{#if showProject && project}
					<span class="project">{projectLabel}</span>
				{/if}
			</span>
		</button>
		{#if children.length > 0}
			<button
				class="expand"
				aria-expanded={expanded}
				aria-label={expanded ? t.task.collapse : t.task.expand}
				onclick={() => (expanded = !expanded)}
			>
				{expanded ? '▾' : '▸'}
			</button>
		{/if}
	</div>
	{#if expanded && children.length > 0}
		<ul class="children">
			{#each children as child (child.id)}
				<TaskRow task={child} {view} siblings={children} {sortable} {showProject} {onopen} />
			{/each}
		</ul>
	{/if}
</li>

<style>
	.task {
		list-style: none;
	}

	/* Frosted glass card, like the Android rows. */
	.row {
		display: flex;
		align-items: flex-start;
		gap: 10px;
		padding: 10px 12px;
		margin-bottom: 6px;
		background: var(--glass);
		border: 1px solid var(--border);
		border-radius: var(--radius);
	}

	.row:hover {
		background: var(--glass-strong);
	}

	.row.selected {
		background: var(--bg-selected);
		border-color: rgb(103 201 207 / 0.55);
	}

	.row.drop-before {
		box-shadow: 0 -3px 0 var(--accent);
	}

	.row.drop-after {
		box-shadow: 0 3px 0 var(--accent);
	}

	.handle {
		cursor: grab;
		color: var(--text-muted);
		opacity: 0;
		padding-top: 2px;
		user-select: none;
		width: 12px;
		margin-left: -8px;
		margin-right: -6px;
	}

	.row:hover .handle {
		opacity: 1;
	}

	.check {
		flex-shrink: 0;
		width: 20px;
		height: 20px;
		margin-top: 1px;
		border-radius: 50%;
		border: 2px solid var(--p4);
		background: transparent;
		display: grid;
		place-items: center;
		font-size: 12px;
		padding: 0;
		color: var(--bg-abyss);
	}

	.check.p1 {
		border-color: var(--p1);
		background: color-mix(in srgb, var(--p1) 10%, transparent);
	}

	.check.p2 {
		border-color: var(--p2);
		background: color-mix(in srgb, var(--p2) 10%, transparent);
	}

	.check.p3 {
		border-color: var(--p3);
		background: color-mix(in srgb, var(--p3) 10%, transparent);
	}

	.done .check {
		background: var(--p4);
		border-color: var(--p4);
	}

	.main {
		flex: 1;
		min-width: 0;
		text-align: left;
		background: none;
		border: none;
		padding: 0;
		display: flex;
		flex-direction: column;
		gap: 2px;
	}

	.parent {
		font-size: 0.78rem;
		color: var(--text-muted);
	}

	.done .title {
		text-decoration: line-through;
		color: var(--text-muted);
	}

	.description {
		font-size: 0.85rem;
		color: var(--text-muted);
		white-space: nowrap;
		overflow: hidden;
		text-overflow: ellipsis;
	}

	.meta {
		display: flex;
		flex-wrap: wrap;
		gap: 8px;
		font-size: 0.8rem;
		color: var(--text-muted);
	}

	.meta:empty {
		display: none;
	}

	/* Green means today only; later dates soft aqua, overdue coral. */
	.chip.due {
		color: var(--later);
	}

	.chip.due.today {
		color: var(--today);
	}

	.chip.overdue {
		color: var(--overdue);
	}

	.chip.warn {
		color: var(--p2);
	}

	.project {
		margin-left: auto;
	}

	.expand {
		border: none;
		background: none;
		color: var(--text-muted);
		padding: 0 4px;
	}

	.children {
		padding-left: 30px;
		margin: 0;
	}
</style>
