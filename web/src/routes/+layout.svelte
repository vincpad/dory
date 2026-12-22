<script lang="ts">
	import '../app.css';
	import { afterNavigate, goto } from '$app/navigation';
	import { resolve } from '$app/paths';
	import { page } from '$app/state';
	import Sidebar from '#lib/components/Sidebar.svelte';
	import { t } from '#lib/i18n/fr.ts';
	import { pb } from '#lib/pb.ts';
	import { store } from '#lib/store.svelte.ts';
	import type { LayoutProps } from './$types';

	let { children }: LayoutProps = $props();

	const isLogin = $derived(page.url.pathname === resolve('/login'));

	/** Phone: the sidebar is a drawer behind the ☰ button (no animation). */
	let menuOpen = $state(false);
	afterNavigate(() => (menuOpen = false));
	function closeOnEscape(e: KeyboardEvent) {
		if (e.key === 'Escape') menuOpen = false;
	}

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
	<title>{t.app.name}</title>
</svelte:head>

<svelte:window onkeydown={closeOnEscape} />

{#if isLogin}
	{@render children()}
{:else if store.user}
	<div class="shell">
		<header class="mobile-bar">
			<button
				class="menu"
				aria-label={t.nav.openMenu}
				aria-expanded={menuOpen}
				aria-controls="drawer"
				onclick={() => (menuOpen = true)}
			>
				☰
			</button>
			<span class="brand">{t.app.name}</span>
		</header>
		<div class="drawer" id="drawer" class:open={menuOpen}>
			<Sidebar />
		</div>
		{#if menuOpen}
			<button class="scrim" aria-label={t.nav.closeMenu} onclick={() => (menuOpen = false)}
			></button>
		{/if}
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

	/* Desktop: the drawer wrapper does not exist for the grid. */
	.drawer {
		display: contents;
	}

	.mobile-bar,
	.scrim {
		display: none;
	}

	main {
		padding: 32px 40px 80px;
		max-width: 820px;
		width: 100%;
		min-width: 0;
	}

	.muted {
		color: var(--text-muted);
	}

	.error {
		color: var(--danger);
	}

	@media (max-width: 720px) {
		.shell {
			display: block;
		}

		.mobile-bar {
			display: flex;
			align-items: center;
			gap: 8px;
			position: sticky;
			top: 0;
			z-index: 20;
			padding: 8px 12px;
			background: rgb(10 22 25 / 0.75);
			backdrop-filter: blur(18px);
			border-bottom: 1px solid var(--border);
		}

		.menu {
			border: 1px solid var(--border);
			background: var(--glass);
			border-radius: 10px;
			width: 40px;
			height: 40px;
			font-size: 1.2rem;
		}

		.brand {
			font-weight: 600;
		}

		.drawer {
			display: none;
		}

		.drawer.open {
			display: block;
			position: fixed;
			inset: 0 auto 0 0;
			z-index: 40;
			width: min(300px, 86vw);
			overflow-y: auto;
			background: var(--bg-deep);
			box-shadow: var(--shadow);
		}

		.scrim {
			display: block;
			position: fixed;
			inset: 0;
			z-index: 30;
			border: none;
			padding: 0;
			background: rgb(0 0 0 / 0.5);
		}

		main {
			padding: 16px 14px 80px;
		}
	}
</style>
