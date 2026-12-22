<script lang="ts">
	import DisplaysSection from './DisplaysSection.svelte';
	import { t } from '#lib/i18n/fr.ts';
	import { disablePush, enablePush, pushState, type PushState } from '#lib/push.ts';
	import { store } from '#lib/store.svelte.ts';
	import type { NotificationKind } from '#lib/types.ts';

	let { onclose }: { onclose: () => void } = $props();

	let dialog = $state<HTMLDialogElement>();
	let push = $state<PushState | 'loading'>('loading');
	let busy = $state(false);
	let error = $state('');

	const kinds: NotificationKind[] = ['reminders', 'assigned', 'shared_added', 'shared_completed'];
	const prefs = $derived(store.settings?.notification_prefs ?? {});

	$effect(() => {
		dialog?.showModal();
		pushState()
			.then((s) => (push = s))
			.catch(() => (push = 'server-disabled'));
	});

	async function togglePush() {
		busy = true;
		error = '';
		try {
			push = push === 'on' ? await disablePush() : await enablePush();
		} catch (err) {
			console.error(err);
			error = t.errors.generic;
		} finally {
			busy = false;
		}
	}

	function setKind(kind: NotificationKind, value: boolean) {
		void store.updateSettings({ notification_prefs: { ...prefs, [kind]: value } });
	}

	function setReminder(enabled: boolean, minutes: number) {
		void store.updateSettings({
			default_reminder_enabled: enabled,
			default_reminder_minutes: Math.max(0, Math.round(minutes) || 0)
		});
	}
</script>

<dialog bind:this={dialog} {onclose} aria-label={t.settings.title}>
	<h2>{t.settings.title}</h2>

	<section aria-label={t.settings.deviceSection}>
		<h3>{t.settings.deviceSection}</h3>
		<p class="state" data-testid="push-state">
			{push === 'loading' ? t.common.loading : t.settings.state[push]}
		</p>
		{#if push === 'on' || push === 'off'}
			<button class="btn" class:primary={push === 'off'} disabled={busy} onclick={togglePush}>
				{push === 'on' ? t.settings.disable : t.settings.enable}
			</button>
		{/if}
		{#if error}<p class="error" role="alert">{error}</p>{/if}
	</section>

	<section aria-label={t.settings.kindsSection}>
		<h3>{t.settings.kindsSection}</h3>
		{#each kinds as kind (kind)}
			<label class="check">
				<input
					type="checkbox"
					checked={prefs[kind] !== false}
					onchange={(e) => setKind(kind, e.currentTarget.checked)}
				/>
				{t.settings.kinds[kind]}
			</label>
		{/each}
	</section>

	{#if store.settings}
		<section aria-label={t.settings.defaultReminder}>
			<h3>{t.settings.defaultReminder}</h3>
			<label class="check">
				<input
					type="checkbox"
					checked={store.settings.default_reminder_enabled}
					aria-label={t.settings.defaultReminder}
					onchange={(e) =>
						setReminder(e.currentTarget.checked, store.settings!.default_reminder_minutes)}
				/>
				<input
					type="number"
					min="0"
					max="1440"
					value={store.settings.default_reminder_minutes}
					aria-label={t.settings.minutesBefore}
					disabled={!store.settings.default_reminder_enabled}
					onchange={(e) => setReminder(true, Number(e.currentTarget.value))}
				/>
				{t.settings.minutesBefore}
			</label>
		</section>
	{/if}

	<DisplaysSection />

	<div class="actions">
		<button class="btn" onclick={() => dialog?.close()}>{t.common.close}</button>
	</div>
</dialog>

<style>
	dialog {
		border: 1px solid var(--border);
		border-radius: 12px;
		padding: 20px 24px;
		width: min(480px, 94vw);
		background: var(--bg);
		color: var(--text);
		box-shadow: var(--shadow);
	}

	dialog::backdrop {
		background: rgb(0 0 0 / 0.3);
	}

	h2 {
		margin: 0 0 12px;
		font-size: 1.2rem;
	}

	h3 {
		font-size: 0.9rem;
		margin: 16px 0 6px;
	}

	.state {
		margin: 0 0 8px;
		color: var(--text-muted);
		font-size: 0.9rem;
	}

	.check {
		display: flex;
		align-items: center;
		gap: 8px;
		padding: 4px 0;
		font-size: 0.95rem;
	}

	input[type='number'] {
		width: 70px;
	}

	.error {
		color: var(--danger);
	}

	.actions {
		display: flex;
		justify-content: flex-end;
		margin-top: 16px;
	}
</style>
