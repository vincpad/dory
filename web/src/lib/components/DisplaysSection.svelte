<script lang="ts">
	// E-ink displays paired with the account (docs/decisions/0011-appareil-eink.md):
	// pair one with the code it shows, list them, revoke one.
	import { t } from '#lib/i18n/fr.ts';
	import { pb } from '#lib/pb.ts';

	interface Display {
		id: string;
		name: string;
		last_seen_at: string;
	}

	let displays = $state<Display[]>([]);
	let code = $state('');
	let busy = $state(false);
	let message = $state('');
	let error = $state('');

	async function load() {
		displays = await pb.collection('displays').getFullList<Display>({ sort: '-created_at' });
	}

	$effect(() => {
		load().catch((err: unknown) => console.error(err));
	});

	async function pair(e: SubmitEvent) {
		e.preventDefault();
		busy = true;
		error = '';
		message = '';
		try {
			const res = await pb.send<{ id: string; name: string }>('/api/displays/claim', {
				method: 'POST',
				body: { code }
			});
			message = t.displays.paired(res.name);
			code = '';
			await load();
		} catch (err) {
			const status = (err as { status?: number }).status;
			error = status === 404 ? t.displays.unknownCode : t.errors.generic;
		} finally {
			busy = false;
		}
	}

	async function revoke(d: Display) {
		if (!confirm(t.displays.confirmRevoke(d.name))) return;
		try {
			await pb.collection('displays').delete(d.id);
			await load();
		} catch (err) {
			console.error(err);
			error = t.errors.generic;
		}
	}

	const seen = (iso: string) =>
		iso
			? t.displays.lastSeen(
					new Date(iso.replace(' ', 'T')).toLocaleString('fr-FR', {
						day: 'numeric',
						month: 'long',
						hour: '2-digit',
						minute: '2-digit'
					})
				)
			: t.displays.neverSeen;
</script>

<section aria-label={t.displays.title}>
	<h3>{t.displays.title}</h3>
	{#if displays.length === 0}
		<p class="muted">{t.displays.none}</p>
	{:else}
		<ul>
			{#each displays as d (d.id)}
				<li data-testid="display">
					<span class="name">{d.name}</span>
					<span class="muted">{seen(d.last_seen_at)}</span>
					<button class="btn danger" onclick={() => revoke(d)}>{t.displays.revoke}</button>
				</li>
			{/each}
		</ul>
	{/if}
	<form onsubmit={pair}>
		<input
			bind:value={code}
			aria-label={t.displays.code}
			placeholder="K7P-4QX"
			autocomplete="off"
			autocapitalize="characters"
			maxlength="8"
			required
		/>
		<button class="btn primary" disabled={busy || code.trim().length < 6}>{t.displays.pair}</button>
	</form>
	<p class="muted hint">{t.displays.hint}</p>
	{#if message}<p role="status">{message}</p>{/if}
	{#if error}<p class="error" role="alert">{error}</p>{/if}
</section>

<style>
	ul {
		list-style: none;
		margin: 0 0 10px;
		padding: 0;
	}

	li {
		display: flex;
		align-items: center;
		gap: 10px;
		padding: 6px 0;
	}

	.name {
		font-weight: 600;
	}

	li .btn {
		margin-left: auto;
	}

	form {
		display: flex;
		gap: 8px;
	}

	input {
		flex: 1;
		letter-spacing: 0.15em;
		text-transform: uppercase;
	}

	.muted {
		color: var(--text-muted);
		font-size: 0.85rem;
	}

	.hint {
		margin: 6px 0 0;
	}

	.error {
		color: var(--danger);
	}
</style>
