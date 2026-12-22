<script lang="ts">
	// Photos of a task: protected files, shown with a short-lived file token.
	// On a phone, « Ajouter une photo » offers the camera.
	import { t } from '#lib/i18n/fr.ts';
	import { pb } from '#lib/pb.ts';
	import { store } from '#lib/store.svelte.ts';
	import type { Task } from '#lib/types.ts';

	let { task }: { task: Task } = $props();

	let token = $state('');
	let busy = $state(false);
	let error = $state('');
	let input = $state<HTMLInputElement>();

	async function refreshToken() {
		try {
			token = await pb.files.getToken();
		} catch (err) {
			console.error(err);
		}
	}

	$effect(() => {
		if ((task.photos ?? []).length > 0 && !token) void refreshToken();
	});

	const url = (name: string, thumb = '') =>
		pb.files.getURL(task, name, { token, ...(thumb ? { thumb } : {}) });

	async function add(event: Event) {
		const files = Array.from((event.currentTarget as HTMLInputElement).files ?? []);
		if (!files.length) return;
		busy = true;
		error = '';
		try {
			await store.addPhotos(task.id, files);
			await refreshToken();
		} catch (err) {
			console.error(err);
			error = t.photos.failed;
		} finally {
			busy = false;
			if (input) input.value = '';
		}
	}

	async function remove(name: string) {
		if (!confirm(t.photos.confirmRemove)) return;
		await store.removePhoto(task.id, name);
	}
</script>

<section class="photos" aria-label={t.photos.title}>
	<h3>{t.photos.title}</h3>
	{#if (task.photos ?? []).length > 0}
		<ul>
			{#each task.photos as name (name)}
				<li>
					<!-- The file URL of the server, not an app route. -->
					<!-- eslint-disable-next-line svelte/no-navigation-without-resolve -->
					<a href={url(name)} target="_blank" rel="noopener" aria-label={t.photos.open}>
						<img src={url(name, '240x240')} alt="" loading="lazy" onerror={refreshToken} />
					</a>
					<button
						type="button"
						class="remove"
						aria-label={t.photos.remove}
						onclick={() => remove(name)}
					>
						×
					</button>
				</li>
			{/each}
		</ul>
	{/if}
	<label class="btn add" class:busy>
		📷 {busy ? t.photos.sending : t.photos.add}
		<input
			bind:this={input}
			type="file"
			accept="image/*"
			capture="environment"
			multiple
			onchange={add}
			disabled={busy}
			data-testid="photo-input"
		/>
	</label>
	{#if error}<p class="error" role="alert">{error}</p>{/if}
</section>

<style>
	h3 {
		font-size: 0.9rem;
		margin: 16px 0 6px;
	}

	ul {
		list-style: none;
		display: flex;
		flex-wrap: wrap;
		gap: 8px;
		margin: 0 0 8px;
		padding: 0;
	}

	li {
		position: relative;
	}

	img {
		width: 88px;
		height: 88px;
		object-fit: cover;
		border-radius: 8px;
		border: 1px solid var(--border);
		display: block;
	}

	.remove {
		position: absolute;
		top: 2px;
		right: 2px;
		width: 22px;
		height: 22px;
		border-radius: 50%;
		border: none;
		background: rgb(0 0 0 / 0.6);
		color: white;
		cursor: pointer;
		line-height: 1;
	}

	.add {
		display: inline-flex;
		align-items: center;
		gap: 6px;
		cursor: pointer;
	}

	.add input {
		position: absolute;
		width: 1px;
		height: 1px;
		opacity: 0;
	}

	.error {
		color: var(--danger, #c0392b);
		font-size: 0.9rem;
	}
</style>
