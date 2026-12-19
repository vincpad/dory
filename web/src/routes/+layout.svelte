<script lang="ts">
	import '../app.css';
	import favicon from '#lib/assets/favicon.svg';
	import { goto } from '$app/navigation';
	import { resolve } from '$app/paths';
	import { page } from '$app/state';
	import Sidebar from '#lib/components/Sidebar.svelte';
	import { t } from '#lib/i18n/fr.ts';
	import { pb } from '#lib/pb.ts';
	import { store } from '#lib/store.svelte.ts';
	import type { LayoutProps } from './$types';

	let { children }: LayoutProps = $props();

	const isLogin = $derived(page.url.pathname === resolve('/login'));

	$effect(() => {
		if (!pb.authStore.isValid && !isLogin) {
			void goto(resolve('/login'), { replaceState: true });
		} else if (pb.authStore.isValid && !store.user) {
			// init() clears a session the server rejects: go to the login page.
			void store.init().then(() => {
				if (!pb.authStore.isValid && !isLogin) void goto(resolve('/login'), { replaceState: true });
			});
		}
	});
</script>

<svelte:head>
	<link rel="icon" href={favicon} />
	<title>{t.app.name}</title>
</svelte:head>

{#if isLogin}
	{@render children()}
{:else if store.user}
	<div class="shell">
		<Sidebar />
		<main>
			{#if store.error}
				<p class="error" role="alert">{t.errors.offline}</p>
			{:else if !store.loaded}
				<p class="muted">{t.common.loading}</p>
			{:else}
				{@render children()}
			{/if}
		</main>
	</div>
{/if}

<style>
	.shell {
		display: grid;
		grid-template-columns: 260px 1fr;
		min-height: 100vh;
	}

	main {
		padding: 32px 40px 80px;
		max-width: 820px;
		width: 100%;
	}

	.muted {
		color: var(--text-muted);
	}

	.error {
		color: var(--danger);
	}

	@media (max-width: 720px) {
		.shell {
			grid-template-columns: 1fr;
		}

		main {
			padding: 16px;
		}
	}
</style>
