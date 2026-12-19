<script lang="ts">
	import { ClientResponseError } from 'pocketbase';
	import { t } from '#lib/i18n/fr.ts';
	import { store } from '#lib/store.svelte.ts';
	import type { Project, ProjectMember } from '#lib/types.ts';

	let { project, onclose }: { project: Project; onclose: () => void } = $props();

	let dialog = $state<HTMLDialogElement>();
	let email = $state('');
	let busy = $state(false);
	let error = $state('');
	let info = $state('');

	const owner = $derived(store.isOwner(project));
	const rows = $derived(store.projectMembers(project.id));

	$effect(() => {
		dialog?.showModal();
	});

	async function invite(event: SubmitEvent) {
		event.preventDefault();
		if (!email.trim()) return;
		busy = true;
		error = '';
		info = '';
		try {
			await store.inviteMember(project.id, email.trim());
			email = '';
			info = t.projects.invited;
		} catch (err) {
			// The server's refusal is deliberately generic (no account lookup).
			const message =
				err instanceof ClientResponseError && err.status === 400
					? (err.response as { message?: string }).message
					: undefined;
			error = message || t.errors.generic;
		} finally {
			busy = false;
		}
	}

	async function remove(member: ProjectMember) {
		error = '';
		try {
			await store.removeMember(member);
		} catch (err) {
			console.error(err);
			error = t.errors.generic;
		}
	}
</script>

<dialog bind:this={dialog} {onclose} aria-label={t.projects.shareTitle(project.name)}>
	<h2>{t.projects.shareTitle(project.name)}</h2>

	<h3>{t.projects.members}</h3>
	<ul data-testid="project-members">
		{#each rows as { member, user } (member.id)}
			<li>
				<span>
					{user?.name || user?.email || t.common.unknown}
					{#if member.user_id === store.user?.id}<em>({t.projects.you})</em>{/if}
					{#if member.role === 'owner'}<em>· {t.projects.owner}</em>{/if}
				</span>
				{#if owner && member.role !== 'owner'}
					<button class="btn" onclick={() => remove(member)}>{t.projects.remove}</button>
				{/if}
			</li>
		{/each}
	</ul>

	{#if owner}
		<form onsubmit={invite}>
			<input
				type="email"
				bind:value={email}
				placeholder={t.projects.inviteEmail}
				aria-label={t.projects.inviteEmail}
				data-testid="invite-email"
				required
			/>
			<button type="submit" class="btn primary" disabled={busy || !email.trim()}>
				{t.projects.invite}
			</button>
		</form>
	{:else}
		<p class="muted">{t.projects.onlyOwnerShares}</p>
	{/if}

	{#if error}<p class="error" role="alert">{error}</p>{/if}
	{#if info}<p class="info" role="status">{info}</p>{/if}

	<div class="actions">
		<button class="btn" onclick={() => dialog?.close()}>{t.common.close}</button>
	</div>
</dialog>

<style>
	dialog {
		border: 1px solid var(--border);
		border-radius: 12px;
		padding: 20px 24px;
		width: min(440px, 94vw);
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
		margin: 12px 0 6px;
	}

	ul {
		list-style: none;
		margin: 0 0 12px;
		padding: 0;
	}

	li {
		display: flex;
		align-items: center;
		justify-content: space-between;
		gap: 8px;
		padding: 4px 0;
	}

	em {
		color: var(--text-muted);
		font-style: normal;
		font-size: 0.85rem;
	}

	form {
		display: flex;
		gap: 8px;
	}

	input {
		flex: 1;
		font: inherit;
		padding: 6px 8px;
		border: 1px solid var(--border);
		border-radius: 6px;
		background: var(--bg);
		color: inherit;
	}

	.muted {
		color: var(--text-muted);
		font-size: 0.9rem;
	}

	.error {
		color: var(--danger, #c0392b);
		font-size: 0.9rem;
	}

	.info {
		color: var(--text-muted);
		font-size: 0.9rem;
	}

	.actions {
		display: flex;
		justify-content: flex-end;
		margin-top: 12px;
	}
</style>
