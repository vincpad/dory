<script lang="ts">
	// Due date and time, always in French whatever the browser's language
	// (native date/time inputs follow the browser: MM/DD/YYYY, AM/PM).
	import { formatDue } from '#lib/dates.ts';
	import { monthGrid, monthTitle, parseTime, shortcuts, weekdayShort } from '#lib/duedate.ts';
	import { t } from '#lib/i18n/fr.ts';
	import { store } from '#lib/store.svelte.ts';

	let {
		date = $bindable(''),
		time = $bindable(''),
		withTime = true
	}: { date: string; time: string; withTime?: boolean } = $props();

	let open = $state(false);
	let root = $state<HTMLDivElement>();
	const today = $derived(store.today);
	// Month shown by the calendar: the chosen date's, else today's.
	let shown = $state({ year: 0, month: 0 });
	// Text as typed, reset when the bound time changes.
	let timeText = $derived(time);
	let timeError = $state(false);

	function show() {
		const base = date || today;
		shown = { year: Number(base.slice(0, 4)), month: Number(base.slice(5, 7)) };
		open = true;
	}

	function pick(value: string) {
		date = value;
		if (!value) time = '';
		open = false;
	}

	function moveMonth(step: number) {
		const index = shown.year * 12 + (shown.month - 1) + step;
		shown = { year: Math.floor(index / 12), month: (index % 12) + 1 };
	}

	function commitTime() {
		const parsed = parseTime(timeText);
		timeError = parsed === null;
		if (parsed !== null) {
			time = parsed;
			timeText = parsed;
		}
	}

	function onWindowKey(event: KeyboardEvent) {
		if (event.key === 'Escape') open = false;
	}

	function onWindowClick(event: MouseEvent) {
		if (open && root && !root.contains(event.target as Node)) open = false;
	}

	const label = $derived(date ? formatDue(date, today) : t.views.noDate);
	const weeks = $derived(open ? monthGrid(shown.year, shown.month) : []);
</script>

<svelte:window onclick={onWindowClick} onkeydown={onWindowKey} />

<div class="due" bind:this={root}>
	<button
		type="button"
		class="field"
		class:empty={!date}
		aria-haspopup="dialog"
		aria-expanded={open}
		aria-label="{t.task.dueDate} : {label}"
		data-testid="due-field"
		onclick={() => (open ? (open = false) : show())}
	>
		📅 {label}
	</button>
	{#if withTime && date}
		<input
			class="time"
			class:error={timeError}
			bind:value={timeText}
			onblur={commitTime}
			onkeydown={(e) => e.key === 'Enter' && (e.preventDefault(), commitTime())}
			placeholder={t.task.timePlaceholder}
			aria-label={t.task.dueTime}
			aria-invalid={timeError}
			inputmode="numeric"
			data-testid="due-time"
		/>
	{/if}

	{#if open}
		<div class="panel" role="dialog" aria-label={t.task.dueDate}>
			<ul class="shortcuts">
				{#each shortcuts(today) as s (s.label)}
					<li>
						<button type="button" class:selected={s.date === date} onclick={() => pick(s.date)}>
							<span>{s.label}</span>
							{#if s.date}<span class="hint">{weekdayShort(s.date)}</span>{/if}
						</button>
					</li>
				{/each}
			</ul>
			<div class="month">
				<button
					type="button"
					class="nav"
					aria-label={t.task.previousMonth}
					onclick={() => moveMonth(-1)}
				>
					‹
				</button>
				<strong>{monthTitle(shown.year, shown.month)}</strong>
				<button
					type="button"
					class="nav"
					aria-label={t.task.nextMonth}
					onclick={() => moveMonth(1)}
				>
					›
				</button>
			</div>
			<table>
				<thead>
					<tr>
						{#each ['L', 'M', 'M', 'J', 'V', 'S', 'D'] as d, i (i)}<th>{d}</th>{/each}
					</tr>
				</thead>
				<tbody>
					{#each weeks as week, w (w)}
						<tr>
							{#each week as day, i (i)}
								<td>
									{#if day}
										<button
											type="button"
											class="day"
											class:today={day === today}
											class:selected={day === date}
											class:past={day < today}
											aria-label={day}
											data-testid="due-day-{day}"
											onclick={() => pick(day)}
										>
											{Number(day.slice(8))}
										</button>
									{/if}
								</td>
							{/each}
						</tr>
					{/each}
				</tbody>
			</table>
		</div>
	{/if}
</div>

<style>
	.due {
		position: relative;
		display: inline-flex;
		gap: 6px;
		align-items: center;
	}

	.field {
		border: 1px solid var(--border);
		background: var(--bg);
		color: inherit;
		font: inherit;
		border-radius: 6px;
		padding: 6px 10px;
		cursor: pointer;
		white-space: nowrap;
	}

	.field.empty {
		color: var(--text-muted);
	}

	.time {
		width: 6.5em;
	}

	.time.error {
		border-color: var(--danger, #c0392b);
	}

	.panel {
		position: absolute;
		top: calc(100% + 4px);
		left: 0;
		z-index: 20;
		width: 280px;
		background: var(--bg);
		border: 1px solid var(--border);
		border-radius: 12px;
		box-shadow: var(--shadow);
		padding: 8px;
	}

	.shortcuts {
		list-style: none;
		margin: 0 0 6px;
		padding: 0;
	}

	.shortcuts button {
		display: flex;
		justify-content: space-between;
		width: 100%;
		border: none;
		background: none;
		color: inherit;
		font: inherit;
		padding: 6px 8px;
		border-radius: 6px;
		cursor: pointer;
	}

	.shortcuts button:hover,
	.shortcuts button:focus-visible,
	.shortcuts button.selected {
		background: var(--bg-hover);
	}

	.hint {
		color: var(--text-muted);
	}

	.month {
		display: flex;
		align-items: center;
		justify-content: space-between;
		padding: 4px;
	}

	.nav {
		border: none;
		background: none;
		color: inherit;
		font-size: 1.2rem;
		width: 28px;
		height: 28px;
		border-radius: 6px;
		cursor: pointer;
	}

	.nav:hover {
		background: var(--bg-hover);
	}

	table {
		width: 100%;
		border-collapse: collapse;
		text-align: center;
	}

	th {
		font-size: 0.75rem;
		color: var(--text-muted);
		font-weight: normal;
		padding: 2px 0;
	}

	.day {
		width: 32px;
		height: 32px;
		border-radius: 50%;
		border: 2px solid transparent;
		background: none;
		color: inherit;
		font: inherit;
		cursor: pointer;
	}

	.day:hover {
		background: var(--bg-hover);
	}

	.day.past {
		color: var(--text-muted);
	}

	.day.today {
		border-color: var(--today);
		color: var(--today);
		font-weight: 600;
	}

	.day.selected {
		background: var(--accent-fill);
		color: var(--on-accent);
	}
</style>
