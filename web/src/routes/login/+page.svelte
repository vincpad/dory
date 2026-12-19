<script lang="ts">
	import { goto } from '$app/navigation';
	import { resolve } from '$app/paths';
	import { t } from '#lib/i18n/fr.ts';
	import { store } from '#lib/store.svelte.ts';

	let email = $state('');
	let password = $state('');
	let error = $state('');
	let busy = $state(false);

	async function submit(event: SubmitEvent) {
		event.preventDefault();
		busy = true;
		error = '';
		try {
			await store.login(email, password);
			await goto(resolve('/today'), { replaceState: true });
		} catch {
			error = t.auth.failed;
		} finally {
			busy = false;
		}
	}
</script>

<div class="page">
	<form onsubmit={submit}>
		<h1>{t.app.name}</h1>
		<label>
			<span>{t.auth.email}</span>
			<input type="email" bind:value={email} autocomplete="username" required />
		</label>
		<label>
			<span>{t.auth.password}</span>
			<input type="password" bind:value={password} autocomplete="current-password" required />
		</label>
		{#if error}<p class="error" role="alert">{error}</p>{/if}
		<button class="btn primary" type="submit" disabled={busy}>{t.auth.submit}</button>
	</form>
</div>

<style>
	.page {
		min-height: 100vh;
		display: grid;
		place-items: center;
		background: var(--bg-sidebar);
	}

	form {
		background: var(--bg);
		border: 1px solid var(--border);
		border-radius: 12px;
		padding: 32px;
		width: min(360px, 92vw);
		display: flex;
		flex-direction: column;
		gap: 14px;
	}

	h1 {
		margin: 0 0 8px;
		font-size: 1.5rem;
	}

	label {
		display: flex;
		flex-direction: column;
		gap: 4px;
		font-size: 0.9rem;
	}

	.error {
		color: var(--danger);
		margin: 0;
	}
</style>
