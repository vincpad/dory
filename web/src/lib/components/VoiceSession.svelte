<script lang="ts">
	// Continuous dictation: every finished passage is parsed into one or more
	// tasks that appear as cards while the user keeps talking; ✓ saves them all.
	import { formatDue } from '#lib/dates.ts';
	import { t } from '#lib/i18n/fr.ts';
	import { parseMany, type Draft } from '#lib/parse.ts';
	import { describeReminder, describeRRule } from '#lib/recurrence.ts';
	import { createRecognizer, speechSupported, type Recognizer } from '#lib/speech.ts';
	import { store } from '#lib/store.svelte.ts';

	interface Props {
		/** In a project view, tasks without an explicit project go there. */
		projectId?: string;
		onclose: (message: string) => void;
	}

	let { projectId = '', onclose }: Props = $props();

	interface Card {
		key: number;
		/** Parsed task, or null when the passage must be saved as to_parse. */
		draft: Draft | null;
		raw: string;
	}
	interface Segment {
		key: number;
		text: string;
		pending: boolean;
		cards: Card[];
	}

	let dialog = $state<HTMLDialogElement>();
	let segments = $state<Segment[]>([]);
	let interim = $state('');
	let typed = $state('');
	let listening = $state(false);
	let paused = $state(false);
	let saving = $state(false);
	let notice = $state('');
	let nextKey = 0;
	let recognizer: Recognizer | null = null;
	let active = true;
	const supported = speechSupported();

	const cards = $derived(segments.flatMap((s) => s.cards));
	const pending = $derived(segments.some((s) => s.pending));

	$effect(() => {
		dialog?.showModal();
		if (supported) start();
		else notice = t.voice.unsupported;
		return () => {
			active = false;
			recognizer?.stop();
		};
	});

	function start() {
		recognizer = createRecognizer(true);
		if (!recognizer) return;
		recognizer.onresult = (e) => {
			let current = '';
			for (let i = e.resultIndex; i < e.results.length; i++) {
				const r = e.results[i];
				if (r.isFinal) void addSegment(r[0].transcript);
				else current += r[0].transcript;
			}
			interim = current;
		};
		recognizer.onerror = (e) => {
			if (e.error === 'not-allowed' || e.error === 'service-not-allowed') {
				active = false;
				notice = t.voice.micDenied;
			} else if (e.error === 'network' || e.error === 'audio-capture') {
				// Would fail again at once: stop instead of restarting in a loop.
				active = false;
				notice = t.quick.micError;
			}
		};
		recognizer.onend = () => {
			listening = false;
			interim = '';
			// Browsers stop after a silence: keep listening until paused or closed.
			if (active && !paused) start();
		};
		listening = true;
		recognizer.start();
	}

	function togglePause() {
		paused = !paused;
		if (paused) recognizer?.stop();
		else start();
	}

	async function addSegment(text: string) {
		text = text.trim();
		if (!text) return;
		const segment: Segment = { key: nextKey++, text, pending: true, cards: [] };
		segments.push(segment);
		const res = await parseMany(text);
		const target = segments.find((s) => s.key === segment.key);
		if (!target) return; // cancelled meanwhile
		if (res.status === 'ok') {
			target.cards = res.items.map((item) => {
				const d = item.draft;
				const isInbox = store.project(d.project_id)?.is_inbox ?? true;
				if (projectId && isInbox) d.project_id = projectId;
				return { key: nextKey++, draft: d, raw: text };
			});
		} else {
			target.cards = [{ key: nextKey++, draft: null, raw: text }];
		}
		target.pending = false;
	}

	function submitTyped(event: SubmitEvent) {
		event.preventDefault();
		void addSegment(typed);
		typed = '';
	}

	function remove(key: number) {
		for (const s of segments) s.cards = s.cards.filter((c) => c.key !== key);
	}

	async function save() {
		saving = true;
		let saved = 0;
		try {
			for (const card of cards) {
				if (card.draft) {
					if (!card.draft.title.trim()) continue;
					await store.createFromDraft($state.snapshot(card.draft), card.raw);
				} else {
					await store.createToParse(card.raw);
				}
				saved++;
			}
			close(t.voice.saved(saved));
		} catch (err) {
			console.error(err);
			notice = t.errors.generic;
		} finally {
			saving = false;
		}
	}

	function cancel() {
		if (cards.length > 0 && !confirm(t.voice.confirmCancel(cards.length))) return;
		close('');
	}

	function close(message: string) {
		active = false;
		recognizer?.stop();
		dialog?.close();
		onclose(message);
	}

	const projectName = (id: string) => store.project(id)?.name ?? '';
</script>

<dialog
	bind:this={dialog}
	aria-label={t.voice.title}
	oncancel={(e) => {
		e.preventDefault();
		cancel();
	}}
>
	<ul class="cards" aria-label={t.voice.title}>
		{#each segments as segment (segment.key)}
			{#each segment.cards as card (card.key)}
				<li class="card" data-testid="voice-card">
					<span class="dot p{card.draft?.priority ?? 4}" aria-hidden="true"></span>
					<div class="body">
						{#if card.draft}
							<input class="title" bind:value={card.draft.title} aria-label={t.voice.editTitle} />
							<div class="meta">
								{#if card.draft.due_date}
									<span class="chip due">
										📅 {formatDue(card.draft.due_date, store.today)}{card.draft.due_time
											? ` ${card.draft.due_time}`
											: ''}
									</span>
								{/if}
								{#if card.draft.rrule}
									<span class="chip">
										↻ {describeRRule(card.draft.rrule, card.draft.recurrence_mode)}
									</span>
								{/if}
								{#if card.draft.priority < 4}<span class="chip p{card.draft.priority}">
										P{card.draft.priority}
									</span>{/if}
								{#each card.draft.reminders as r, i (i)}
									<span class="chip">⏰ {describeReminder(r.offset_minutes)}</span>
								{/each}
								{#if card.draft.subtasks.length}
									<span class="chip">☑ {t.voice.subtasks(card.draft.subtasks.length)}</span>
								{/if}
								{#each card.draft.labels as l (l.id)}<span class="chip">@{l.name}</span>{/each}
								<span class="chip project"># {projectName(card.draft.project_id)}</span>
							</div>
						{:else}
							<span class="title raw">{card.raw}</span>
							<div class="meta"><span class="chip warn">{t.task.toParse}</span></div>
						{/if}
					</div>
					<button
						type="button"
						class="remove"
						aria-label={t.voice.remove(card.draft?.title ?? card.raw)}
						onclick={() => remove(card.key)}
					>
						✕
					</button>
				</li>
			{/each}
			{#if segment.pending}
				<li class="card pending" data-testid="voice-pending">
					<span class="dot" aria-hidden="true"></span>
					<div class="body">
						<span class="title">{segment.text}</span><span class="meta">{t.voice.analyzing}</span>
					</div>
				</li>
			{/if}
		{/each}
		{#if segments.length === 0}<li class="empty">{t.voice.empty}</li>{/if}
	</ul>

	<div class="status" role="status">
		{#if notice}
			<p class="notice">{notice}</p>
		{:else}
			<p class="state" data-testid="voice-state">{paused ? t.voice.paused : t.voice.listening}</p>
			<p class="hint">{interim || t.voice.hint}</p>
		{/if}
	</div>

	<form class="typed" onsubmit={submitTyped}>
		<input
			bind:value={typed}
			placeholder={t.voice.typePlaceholder}
			aria-label={t.voice.typeLabel}
		/>
	</form>

	<div class="controls">
		<button
			type="button"
			class="round"
			aria-label={t.voice.cancel}
			title={t.voice.cancel}
			onclick={cancel}
		>
			✕
		</button>
		{#if supported && !notice}
			<button
				type="button"
				class="round"
				class:live={listening && !paused}
				aria-pressed={paused}
				aria-label={paused ? t.voice.resume : t.voice.pause}
				title={paused ? t.voice.resume : t.voice.pause}
				onclick={togglePause}
			>
				{paused ? '▶' : '❚❚'}
			</button>
			<span class="wave" class:live={listening && !paused} aria-hidden="true">
				{#each { length: 16 }, i (i)}<span style:animation-delay="{(i % 5) * 0.12}s"></span>{/each}
			</span>
		{/if}
		<button
			type="button"
			class="round validate"
			aria-label={t.voice.save(cards.length)}
			title={t.voice.save(cards.length)}
			disabled={saving || pending || cards.length === 0}
			onclick={save}
		>
			✓
		</button>
	</div>
</dialog>

<style>
	dialog {
		border: none;
		border-radius: 20px;
		padding: 20px;
		width: min(480px, 94vw);
		max-height: 88vh;
		background: linear-gradient(
			to bottom,
			var(--bg-sidebar),
			color-mix(in srgb, var(--p1) 6%, var(--bg))
		);
		color: var(--text);
		box-shadow: var(--shadow);
		display: flex;
		flex-direction: column;
		gap: 14px;
	}

	dialog:not([open]) {
		display: none;
	}

	dialog::backdrop {
		background: rgb(0 0 0 / 0.35);
	}

	.cards {
		list-style: none;
		margin: 0;
		padding: 0;
		display: flex;
		flex-direction: column;
		gap: 10px;
		overflow-y: auto;
		min-height: 80px;
	}

	.card {
		display: flex;
		gap: 10px;
		align-items: flex-start;
		background: var(--bg);
		border-radius: 14px;
		padding: 12px 14px;
		box-shadow: 0 1px 3px rgb(0 0 0 / 0.08);
		animation: appear 0.25s ease-out;
	}

	@keyframes appear {
		from {
			opacity: 0;
			transform: translateY(6px);
		}
	}

	.card.pending {
		opacity: 0.6;
	}

	.dot {
		flex-shrink: 0;
		width: 18px;
		height: 18px;
		margin-top: 2px;
		border-radius: 50%;
		border: 2px solid var(--p4);
	}

	.dot.p1 {
		border-color: var(--p1);
	}

	.dot.p2 {
		border-color: var(--p2);
	}

	.dot.p3 {
		border-color: var(--p3);
	}

	.body {
		flex: 1;
		min-width: 0;
		display: flex;
		flex-direction: column;
		gap: 4px;
	}

	.title {
		border: none;
		background: transparent;
		padding: 0;
		font-size: 0.95rem;
	}

	.meta {
		display: flex;
		flex-wrap: wrap;
		gap: 8px;
		font-size: 0.78rem;
		color: var(--text-muted);
	}

	.chip.due {
		color: var(--later);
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

	.chip.warn {
		color: var(--p2);
	}

	.chip.project {
		color: var(--accent);
	}

	.remove {
		border: none;
		background: none;
		color: var(--text-muted);
	}

	.empty {
		text-align: center;
		color: var(--text-muted);
		font-size: 0.9rem;
		padding: 24px 0;
	}

	.status {
		text-align: center;
	}

	.state {
		margin: 0;
		font-weight: 600;
	}

	.hint,
	.notice {
		margin: 4px 0 0;
		font-size: 0.85rem;
		color: var(--text-muted);
	}

	.typed input {
		width: 100%;
		border-radius: 999px;
		padding: 8px 14px;
	}

	.controls {
		display: flex;
		align-items: center;
		gap: 12px;
	}

	.round {
		width: 44px;
		height: 44px;
		border-radius: 50%;
		border: 1px solid var(--border);
		background: var(--bg);
		font-size: 1rem;
		flex-shrink: 0;
	}

	.validate {
		margin-left: auto;
		background: var(--accent-fill);
		border-color: rgb(103 201 207 / 0.45);
		color: var(--on-accent);
		font-size: 1.3rem;
	}

	.validate:disabled {
		opacity: 0.4;
	}

	.wave {
		flex: 1;
		display: flex;
		align-items: center;
		justify-content: center;
		gap: 3px;
		height: 32px;
	}

	.wave span {
		width: 3px;
		height: 4px;
		border-radius: 2px;
		background: var(--p1);
		opacity: 0.5;
	}

	.wave.live span {
		animation: wave 0.9s ease-in-out infinite;
		opacity: 1;
	}

	@keyframes wave {
		50% {
			height: 26px;
		}
	}
</style>
