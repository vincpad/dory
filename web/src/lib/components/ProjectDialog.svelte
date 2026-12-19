<script lang="ts" module>
	/** Project colours offered in the dialog. */
	export const PROJECT_COLORS = [
		'#db4035',
		'#ff9933',
		'#fad000',
		'#7ecc49',
		'#299438',
		'#14aaf5',
		'#4073ff',
		'#884dff',
		'#eb96eb',
		'#808080'
	];
</script>

<script lang="ts">
	import { t } from '#lib/i18n/fr.ts';
	import { store } from '#lib/store.svelte.ts';
	import type { Project } from '#lib/types.ts';

	let {
		project,
		onclose,
		oncreated
	}: {
		/** Absent: creation. */
		project?: Project;
		onclose: () => void;
		oncreated?: (project: Project) => void;
	} = $props();

	let dialog = $state<HTMLDialogElement>();
	// Snapshot of the props when the dialog opens (svelte-ignore: intended).
	// svelte-ignore state_referenced_locally
	let name = $state(project?.name ?? '');
	// svelte-ignore state_referenced_locally
	let color = $state(project?.color || PROJECT_COLORS[6]);
	let spaceId = $state(
		// svelte-ignore state_referenced_locally
		(project && store.projectSpace.get(project.id)) ||
			store.spaceFilter ||
			store.settings?.default_space_id ||
			store.sortedSpaces[0]?.id ||
			''
	);
	let busy = $state(false);
	let error = $state('');

	$effect(() => {
		dialog?.showModal();
	});

	async function submit(event: SubmitEvent) {
		event.preventDefault();
		if (!name.trim()) return;
		busy = true;
		error = '';
		try {
			if (project) {
				if (name.trim() !== project.name || color !== project.color) {
					await store.updateProject(project.id, { name: name.trim(), color });
				}
				await store.moveProjectToSpace(project.id, spaceId);
			} else {
				const created = await store.createProject({ name, color, spaceId });
				oncreated?.(created);
			}
			dialog?.close();
		} catch (err) {
			console.error(err);
			error = t.errors.generic;
		} finally {
			busy = false;
		}
	}
</script>

<dialog bind:this={dialog} {onclose} aria-label={project ? t.projects.edit : t.projects.add}>
	<form onsubmit={submit}>
		<h2>{project ? t.projects.edit : t.projects.add}</h2>

		<label>
			{t.projects.name}
			<!-- svelte-ignore a11y_autofocus -->
			<input bind:value={name} maxlength="200" required autofocus data-testid="project-name" />
		</label>

		{#if !project?.is_inbox}
			<label>
				{t.projects.space}
				<select bind:value={spaceId} data-testid="project-space">
					{#each store.sortedSpaces as space (space.id)}
						<option value={space.id}>{space.name}</option>
					{/each}
				</select>
			</label>
		{/if}

		<fieldset>
			<legend>{t.projects.color}</legend>
			{#each PROJECT_COLORS as c (c)}
				<label class="swatch" style:--c={c}>
					<input type="radio" name="color" value={c} bind:group={color} aria-label={c} />
				</label>
			{/each}
		</fieldset>

		{#if error}<p class="error" role="alert">{error}</p>{/if}

		<div class="actions">
			<button type="button" class="btn" onclick={() => dialog?.close()}>{t.common.cancel}</button>
			<button type="submit" class="btn primary" disabled={busy || !name.trim()}>
				{project ? t.common.save : t.projects.create}
			</button>
		</div>
	</form>
</dialog>

<style>
	dialog {
		border: 1px solid var(--border);
		border-radius: 12px;
		padding: 20px 24px;
		width: min(420px, 94vw);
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

	form > label {
		display: flex;
		flex-direction: column;
		gap: 4px;
		margin-bottom: 12px;
		font-size: 0.9rem;
	}

	input:not([type='radio']),
	select {
		font: inherit;
		padding: 6px 8px;
		border: 1px solid var(--border);
		border-radius: 6px;
		background: var(--bg);
		color: inherit;
	}

	fieldset {
		border: none;
		padding: 0;
		margin: 0 0 12px;
		display: flex;
		flex-wrap: wrap;
		gap: 8px;
	}

	legend {
		font-size: 0.9rem;
		margin-bottom: 6px;
	}

	.swatch {
		width: 24px;
		height: 24px;
		border-radius: 50%;
		background: var(--c);
		cursor: pointer;
		display: grid;
		place-items: center;
	}

	.swatch input {
		/* Transparent hit area over the colour (the global input style would hide it). */
		appearance: none;
		background: transparent;
		border: none;
		padding: 0;
		margin: 0;
		width: 100%;
		height: 100%;
		border-radius: 50%;
		cursor: pointer;
	}

	.swatch input:checked {
		outline: 2px solid var(--text);
		outline-offset: 2px;
	}

	.swatch input:focus-visible {
		outline: 2px solid var(--accent);
		outline-offset: 2px;
	}

	.error {
		color: var(--danger, #c0392b);
		font-size: 0.9rem;
	}

	.actions {
		display: flex;
		justify-content: flex-end;
		gap: 8px;
		margin-top: 8px;
	}
</style>
