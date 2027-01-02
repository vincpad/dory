<script lang="ts">
	import DueField from './DueField.svelte';
	import { t } from '#lib/i18n/fr.ts';
	import { parseText, type Draft } from '#lib/parse.ts';
	import { describeReminder, describeRRule } from '#lib/recurrence.ts';
	import VoiceSession from './VoiceSession.svelte';
	import { store } from '#lib/store.svelte.ts';
	import type { Priority } from '#lib/types.ts';

	interface Props {
		/** In a project view, drafts without an explicit project go there. */
		projectId?: string;
	}

	let { projectId = '' }: Props = $props();

	let text = $state('');
	let busy = $state(false);
	let draft = $state<Draft | null>(null);
	let rawText = $state('');
	let warnings = $state<string[]>([]);
	let simulated = $state(false);
	let message = $state('');
	let editingRule = $state(false);
	let voiceOpen = $state(false);
	// Typed as is (Entrée, « Ajouter »): the chosen date, project, priority.
	let dueDate = $state('');
	let dueTime = $state('');
	let priority = $state<Priority>(4);
	let chosenProject = $state('');
	const defaultProject = $derived(projectId || store.defaultProjectId());
	const project = $derived(chosenProject || defaultProject);

	function resetChoices() {
		dueDate = '';
		dueTime = '';
		priority = 4;
		chosenProject = '';
	}

	async function add(event?: SubmitEvent) {
		event?.preventDefault();
		const title = text.trim();
		if (!title || busy) return;
		busy = true;
		message = '';
		try {
			const task = await store.createTask({
				title,
				due_date: dueDate,
				due_time: dueDate ? dueTime : '',
				priority,
				project_id: project
			});
			message = t.quick.saved(task.title);
			text = '';
			resetChoices();
		} catch (err) {
			console.error(err);
			message = t.errors.generic;
		} finally {
			busy = false;
		}
	}

	// « ✨ Analyser »: the LLM reads the sentence; the choices made here fill
	// what it left out.
	async function analyze() {
		const input = text.trim();
		if (!input || busy) return;
		busy = true;
		message = '';
		try {
			const res = await parseText(input);
			if (res.status === 'ok' && res.draft) {
				const d = res.draft;
				const isInbox = store.project(d.project_id)?.is_inbox ?? true;
				if (isInbox && (chosenProject || projectId)) d.project_id = project;
				if (!d.due_date && dueDate) {
					d.due_date = dueDate;
					d.due_time = dueTime;
				}
				if (d.priority === 4) d.priority = priority;
				draft = d;
				rawText = input;
				warnings = res.warnings;
				simulated = res.provider === 'fake';
				editingRule = false;
			} else {
				await store.createToParse(input);
				message = res.error === 'quota' ? t.quick.quota : t.quick.toParse;
				text = '';
			}
		} catch (err) {
			console.error(err);
			message = t.errors.generic;
		} finally {
			busy = false;
		}
	}

	async function save() {
		if (!draft || !draft.title.trim()) return;
		busy = true;
		try {
			if (!draft.due_date) draft.due_time = '';
			if (!draft.rrule) draft.recurrence_mode = '';
			const task = await store.createFromDraft($state.snapshot(draft), rawText);
			message = t.quick.saved(task.title);
			cancel();
			text = '';
			resetChoices();
		} catch (err) {
			console.error(err);
			message = t.errors.generic;
		} finally {
			busy = false;
		}
	}

	function cancel() {
		draft = null;
		warnings = [];
	}

	const projectLabel = (id: string) => {
		const p = store.project(id);
		if (!p) return '';
		if (!p.is_inbox) return p.name;
		return `${p.name} · ${store.context.spaceNames.get(store.projectSpace.get(p.id) ?? '') ?? ''}`;
	};
</script>

<form class="quick" onsubmit={add} aria-label={t.quick.label}>
	<input
		bind:value={text}
		placeholder={t.quick.placeholder}
		aria-label={t.quick.label}
		maxlength="2000"
		disabled={busy}
	/>
	<div class="bar">
		<div class="chips">
			<DueField bind:date={dueDate} bind:time={dueTime} />
			<label class="chip">
				<span>#</span>
				<select
					value={project}
					onchange={(e) => (chosenProject = e.currentTarget.value)}
					aria-label={t.task.project}
				>
					{#each store.myProjects as p (p.id)}
						<option value={p.id}>{projectLabel(p.id)}</option>
					{/each}
				</select>
			</label>
			<label class="chip p{priority}">
				<span>⚑</span>
				<select bind:value={priority} aria-label={t.task.priority}>
					{#each [1, 2, 3, 4] as p (p)}<option value={p}>P{p}</option>{/each}
				</select>
			</label>
		</div>
		<button
			type="button"
			class="mic"
			aria-label={t.voice.open}
			title={t.voice.open}
			onclick={() => {
				message = '';
				voiceOpen = true;
			}}
		>
			🎤
		</button>
		<button
			type="button"
			class="btn"
			title={t.quick.analyzeHint}
			onclick={analyze}
			disabled={busy || !text.trim()}
		>
			✨ {busy && !draft ? t.quick.analyzing : t.quick.analyze}
		</button>
		<button type="submit" class="btn primary" disabled={busy || !text.trim()}>
			{t.quick.add}
		</button>
	</div>
</form>

{#if message}<p class="message" role="status">{message}</p>{/if}

{#if voiceOpen}
	<VoiceSession
		{projectId}
		onclose={(m: string) => {
			voiceOpen = false;
			message = m;
		}}
	/>
{/if}

{#if draft}
	<section class="preview" aria-label={t.quick.preview}>
		<input class="title" bind:value={draft.title} aria-label={t.task.title} />
		<div class="chips">
			<DueField bind:date={draft.due_date} bind:time={draft.due_time} />
			<label class="chip">
				<span>#</span>
				<select bind:value={draft.project_id} aria-label={t.task.project}>
					{#each store.myProjects as p (p.id)}
						<option value={p.id}>{projectLabel(p.id)}</option>
					{/each}
				</select>
			</label>
			<label class="chip p{draft.priority}">
				<span>⚑</span>
				<select bind:value={draft.priority} aria-label={t.task.priority}>
					{#each [1, 2, 3, 4] as p (p)}<option value={p}>P{p}</option>{/each}
				</select>
			</label>
			{#if draft.rrule || editingRule}
				<span class="chip" data-testid="recurrence-chip">
					<button
						type="button"
						class="link"
						onclick={() => (editingRule = !editingRule)}
						aria-label={t.quick.recurrence}
					>
						↻ {describeRRule(draft.rrule, draft.recurrence_mode || 'fixed')}
					</button>
					<button
						type="button"
						class="remove"
						aria-label={t.quick.removeRecurrence}
						onclick={() => {
							if (draft) draft.rrule = '';
							editingRule = false;
						}}
					>
						✕
					</button>
				</span>
			{/if}
			{#each draft.labels as label (label.id)}
				<span class="chip">
					@{label.name}
					<button
						type="button"
						class="remove"
						aria-label={t.quick.removeLabel(label.name)}
						onclick={() => draft && (draft.labels = draft.labels.filter((l) => l.id !== label.id))}
					>
						✕
					</button>
				</span>
			{/each}
			{#each draft.reminders as reminder, i (i)}
				<span class="chip">
					⏰ {describeReminder(reminder.offset_minutes)}
					<button
						type="button"
						class="remove"
						aria-label={t.quick.removeReminder(describeReminder(reminder.offset_minutes))}
						onclick={() => draft && (draft.reminders = draft.reminders.filter((_, j) => j !== i))}
					>
						✕
					</button>
				</span>
			{/each}
		</div>
		{#if editingRule}
			<div class="rule">
				<input
					bind:value={draft.rrule}
					aria-label={t.quick.rruleInput}
					placeholder="FREQ=WEEKLY;BYDAY=MO"
				/>
				<select bind:value={draft.recurrence_mode} aria-label={t.quick.recurrence}>
					<option value="fixed">Selon le calendrier</option>
					<option value="after_completion">Après l'avoir fait</option>
				</select>
			</div>
		{/if}
		{#if draft.subtasks.length > 0}
			<ul class="subtasks" aria-label={t.task.subtasks}>
				{#each draft.subtasks as sub, i (i)}
					<li>
						<input bind:value={sub.title} aria-label={`${t.task.subtasks} ${i + 1}`} />
						<button
							type="button"
							class="remove"
							aria-label={t.quick.removeSubtask(sub.title)}
							onclick={() => draft && (draft.subtasks = draft.subtasks.filter((_, j) => j !== i))}
						>
							✕
						</button>
					</li>
				{/each}
			</ul>
		{/if}
		{#if simulated}<p class="simulated" data-testid="simulated">{t.quick.simulated}</p>{/if}
		{#if warnings.length > 0}
			<ul class="warnings">
				{#each warnings as w, i (i)}<li>{w}</li>{/each}
			</ul>
		{/if}
		<div class="actions">
			<button type="button" class="btn" onclick={cancel}>{t.common.cancel}</button>
			<button
				type="button"
				class="btn primary"
				onclick={save}
				disabled={busy || !draft.title.trim()}
			>
				{t.quick.save}
			</button>
		</div>
	</section>
{/if}

<style>
	.quick {
		display: flex;
		flex-direction: column;
		gap: 6px;
		margin: 4px 0 8px;
	}

	.quick > input {
		padding: 8px 10px;
	}

	.bar {
		display: flex;
		align-items: center;
		gap: 6px;
		flex-wrap: wrap;
	}

	.bar .chips {
		flex: 1;
	}

	.mic {
		border: 1px solid var(--border);
		background: var(--bg);
		border-radius: 6px;
		padding: 0 10px;
	}

	.message {
		color: var(--text-muted);
		font-size: 0.9rem;
		margin: 0 0 8px;
	}

	.preview {
		border: 1px solid var(--accent);
		border-radius: var(--radius);
		padding: 12px;
		display: flex;
		flex-direction: column;
		gap: 10px;
		margin-bottom: 16px;
	}

	.title {
		font-weight: 600;
		font-size: 1.05rem;
		border: none;
		padding: 2px 0;
	}

	.chips {
		display: flex;
		flex-wrap: wrap;
		gap: 6px;
	}

	.chip {
		display: inline-flex;
		align-items: center;
		gap: 4px;
		border: 1px solid var(--border);
		border-radius: 999px;
		padding: 2px 4px 2px 10px;
		font-size: 0.85rem;
		background: var(--bg-sidebar);
	}

	.chip select {
		border: none;
		background: transparent;
		padding: 2px 4px;
		font-size: 0.85rem;
	}

	.chip.p1 {
		color: var(--p1);
	}

	.chip.p2 {
		color: var(--p2);
	}

	.chip.p3 {
		color: var(--p3);
	}

	.link {
		border: none;
		background: none;
		padding: 2px 0;
		font-size: 0.85rem;
	}

	.remove {
		border: none;
		background: none;
		color: var(--text-muted);
		padding: 0 6px;
		font-size: 0.8rem;
	}

	.rule {
		display: flex;
		gap: 6px;
	}

	.rule input {
		flex: 1;
		font-family: ui-monospace, monospace;
	}

	.subtasks {
		list-style: none;
		margin: 0;
		padding: 0 0 0 16px;
		display: flex;
		flex-direction: column;
		gap: 4px;
	}

	.subtasks li {
		display: flex;
	}

	.subtasks input {
		flex: 1;
		border: none;
		border-bottom: 1px solid var(--border);
		border-radius: 0;
	}

	.simulated {
		margin: 0;
		font-size: 0.8rem;
		color: var(--text-muted);
		font-style: italic;
	}

	.warnings {
		margin: 0;
		padding-left: 18px;
		font-size: 0.8rem;
		color: var(--p2);
	}

	.actions {
		display: flex;
		justify-content: flex-end;
		gap: 6px;
	}
</style>
