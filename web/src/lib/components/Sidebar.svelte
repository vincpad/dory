<script lang="ts">
	import { goto } from '$app/navigation';
	import { resolve } from '$app/paths';
	import { page } from '$app/state';
	import { t } from '#lib/i18n/fr.ts';
	import { store } from '#lib/store.svelte.ts';
	import { buildView } from '#lib/views.ts';
	import type { Project } from '#lib/types.ts';
	import ProjectDialog from './ProjectDialog.svelte';
	import SettingsDialog from './SettingsDialog.svelte';
	import ShareDialog from './ShareDialog.svelte';

	let settingsOpen = $state(false);
	let creating = $state(false);
	let editing = $state<Project | null>(null);
	let sharing = $state<Project | null>(null);
	/** Project whose action menu is open. */
	let menuFor = $state('');

	const todayCount = $derived(
		buildView('today', store.context).reduce((n, section) => n + section.rows.length, 0)
	);

	const allCount = $derived(
		buildView('all', store.context).reduce((n, section) => n + section.rows.length, 0)
	);

	const visibleProjects = $derived(
		store.myProjects.filter(
			(p) => !store.spaceFilter || store.projectSpace.get(p.id) === store.spaceFilter
		)
	);

	const spacesWithProjects = $derived(
		store.sortedSpaces
			.map((space) => ({
				space,
				projects: visibleProjects.filter((p) => store.projectSpace.get(p.id) === space.id)
			}))
			.filter((g) => g.projects.length > 0)
	);

	const isActive = (path: string) => page.url.pathname === path;

	function onWindowClick(event: MouseEvent) {
		if (menuFor && !(event.target as HTMLElement).closest('.project-menu')) menuFor = '';
	}

	async function leaveCurrent(projectId: string) {
		if (page.url.pathname === resolve('/project/[id]', { id: projectId })) {
			await goto(resolve('/today'));
		}
	}

	async function archive(project: Project, archived: boolean) {
		menuFor = '';
		await store.updateProject(project.id, { archived });
		if (archived) await leaveCurrent(project.id);
	}

	async function remove(project: Project) {
		menuFor = '';
		if (!confirm(t.projects.confirmDelete(project.name))) return;
		await leaveCurrent(project.id);
		await store.deleteProject(project);
	}

	async function leave(project: Project) {
		menuFor = '';
		const mine = store.myMembership(project.id);
		if (!mine || !confirm(t.projects.confirmLeave(project.name))) return;
		await leaveCurrent(project.id);
		await store.removeMember(mine);
	}

	function openProject(project: Project) {
		void goto(resolve('/project/[id]', { id: project.id }));
	}

	async function logout() {
		await store.logout();
		await goto(resolve('/login'));
	}
</script>

<nav aria-label="Navigation">
	<div class="spaces" role="radiogroup" aria-label={t.nav.spaceFilter}>
		<button
			role="radio"
			aria-checked={store.spaceFilter === ''}
			class:selected={store.spaceFilter === ''}
			onclick={() => store.setSpaceFilter('')}
		>
			{t.nav.allSpaces}
		</button>
		{#each store.sortedSpaces as space (space.id)}
			<button
				role="radio"
				aria-checked={store.spaceFilter === space.id}
				class:selected={store.spaceFilter === space.id}
				onclick={() => store.setSpaceFilter(space.id)}
			>
				{space.name}
			</button>
		{/each}
	</div>

	<ul class="views">
		<li>
			<a href={resolve('/today')} class="today" class:active={isActive(resolve('/today'))}>
				<span>{t.nav.today}</span>
				{#if todayCount > 0}<span class="count" data-testid="today-count">{todayCount}</span>{/if}
			</a>
		</li>
		<li>
			<a href={resolve('/upcoming')} class:active={isActive(resolve('/upcoming'))}>
				<span>{t.nav.upcoming}</span>
			</a>
		</li>
		<li>
			<a href={resolve('/all')} class:active={isActive(resolve('/all'))}>
				<span>{t.nav.all}</span>
				{#if allCount > 0}<span class="count" data-testid="all-count">{allCount}</span>{/if}
			</a>
		</li>
	</ul>

	<ul class="views">
		<li>
			<a href={resolve('/done')} class:active={isActive(resolve('/done'))}>
				<span>✓ {t.history.done}</span>
			</a>
		</li>
		<li>
			<a href={resolve('/trash')} class:active={isActive(resolve('/trash'))}>
				<span>🗑 {t.history.trash}</span>
			</a>
		</li>
	</ul>

	<div class="projects-head">
		<h2>{t.nav.projects}</h2>
		<button
			class="icon"
			aria-label={t.projects.add}
			title={t.projects.add}
			data-testid="add-project"
			onclick={() => (creating = true)}
		>
			+
		</button>
	</div>
	{#each spacesWithProjects as group (group.space.id)}
		<section>
			{#if !store.spaceFilter}
				<h3 style:color={group.space.color}>{group.space.name}</h3>
			{/if}
			<ul>
				{#each group.projects as project (project.id)}
					{@const href = resolve('/project/[id]', { id: project.id })}
					<li class="project">
						<a {href} class:active={isActive(href)}>
							<span class="dot" style:background={project.color || group.space.color}></span>
							<span>{project.name}</span>
						</a>
						{#if !project.is_inbox}
							<div class="project-menu">
								<button
									class="icon more"
									aria-label={t.projects.menu(project.name)}
									aria-haspopup="menu"
									aria-expanded={menuFor === project.id}
									onclick={() => (menuFor = menuFor === project.id ? '' : project.id)}
								>
									⋯
								</button>
								{#if menuFor === project.id}
									<ul role="menu">
										<li role="none">
											<button role="menuitem" onclick={() => ((editing = project), (menuFor = ''))}>
												{t.projects.edit}
											</button>
										</li>
										<li role="none">
											<button role="menuitem" onclick={() => ((sharing = project), (menuFor = ''))}>
												{t.projects.share}
											</button>
										</li>
										{#if store.isOwner(project)}
											<li role="none">
												<button role="menuitem" onclick={() => archive(project, true)}>
													{t.projects.archive}
												</button>
											</li>
											<li role="none">
												<button role="menuitem" class="danger" onclick={() => remove(project)}>
													{t.projects.delete}
												</button>
											</li>
										{:else}
											<li role="none">
												<button role="menuitem" class="danger" onclick={() => leave(project)}>
													{t.projects.leave}
												</button>
											</li>
										{/if}
									</ul>
								{/if}
							</div>
						{/if}
					</li>
				{/each}
			</ul>
		</section>
	{/each}

	{#if store.archivedProjects.length > 0}
		<details class="archived">
			<summary>{t.projects.archived} ({store.archivedProjects.length})</summary>
			<ul>
				{#each store.archivedProjects as project (project.id)}
					{@const href = resolve('/project/[id]', { id: project.id })}
					<li class="project">
						<a {href} class:active={isActive(href)}>
							<span class="dot" style:background={project.color || 'var(--text-muted)'}></span>
							<span>{project.name}</span>
						</a>
						{#if store.isOwner(project)}
							<button class="restore" onclick={() => archive(project, false)}>
								{t.projects.unarchive}
							</button>
						{/if}
					</li>
				{/each}
			</ul>
		</details>
	{/if}

	<footer>
		<span class="user">{store.user?.name || store.user?.email}</span>
		<button class="btn" onclick={() => (settingsOpen = true)}>{t.settings.open}</button>
		<button class="btn" onclick={logout}>{t.auth.logout}</button>
	</footer>
</nav>

<svelte:window onclick={onWindowClick} />

{#if settingsOpen}<SettingsDialog onclose={() => (settingsOpen = false)} />{/if}
{#if creating}
	<ProjectDialog onclose={() => (creating = false)} oncreated={openProject} />
{/if}
{#if editing}<ProjectDialog project={editing} onclose={() => (editing = null)} />{/if}
{#if sharing}<ShareDialog project={sharing} onclose={() => (sharing = null)} />{/if}

<style>
	nav {
		background: var(--bg-sidebar);
		backdrop-filter: blur(18px);
		border-right: 1px solid var(--border);
		padding: 20px 12px;
		display: flex;
		flex-direction: column;
		gap: 4px;
		min-height: 100vh;
		position: sticky;
		top: 0;
	}

	.spaces {
		display: flex;
		gap: 4px;
		padding: 0 4px 12px;
	}

	/* Filter pills: glass when off, deep teal with a teal edge when on. */
	.spaces button {
		flex: 1;
		border: 1px solid var(--border);
		background: var(--glass);
		border-radius: 10px;
		padding: 4px 8px;
		font-size: 0.85rem;
	}

	.spaces button:hover {
		background: var(--glass-strong);
	}

	.spaces button.selected {
		background: var(--bg-selected);
		border-color: rgb(103 201 207 / 0.55);
		color: #e4f7f7;
	}

	ul {
		list-style: none;
		margin: 0;
		padding: 0;
	}

	a {
		display: flex;
		align-items: center;
		gap: 8px;
		padding: 6px 10px;
		border-radius: 10px;
		color: inherit;
		text-decoration: none;
	}

	a:hover {
		background: var(--bg-hover);
	}

	a.active {
		background: rgb(103 201 207 / 0.16);
		color: var(--accent);
		font-weight: 600;
	}

	/* « Aujourd'hui » stays green. */
	a.today.active {
		background: rgb(95 211 141 / 0.14);
		color: var(--today);
	}

	a.today .count {
		color: var(--today);
	}

	.count {
		margin-left: auto;
		color: var(--text-muted);
		font-size: 0.85rem;
	}

	h2 {
		font-size: 0.8rem;
		text-transform: uppercase;
		letter-spacing: 0.04em;
		color: var(--text-muted);
	}

	.projects-head {
		display: flex;
		align-items: center;
		justify-content: space-between;
		margin: 20px 4px 4px 0;
	}

	.projects-head h2 {
		margin: 0 10px;
	}

	.icon {
		border: none;
		background: none;
		color: var(--text-muted);
		font-size: 1.1rem;
		line-height: 1;
		width: 26px;
		height: 26px;
		border-radius: 6px;
		cursor: pointer;
	}

	.icon:hover,
	.icon:focus-visible {
		background: var(--bg-hover);
		color: var(--text);
	}

	.project {
		position: relative;
		display: flex;
		align-items: center;
	}

	.project > a {
		flex: 1;
		min-width: 0;
	}

	.project-menu {
		position: relative;
	}

	.more {
		opacity: 0;
	}

	.project:hover .more,
	.more:focus-visible,
	.more[aria-expanded='true'] {
		opacity: 1;
	}

	@media (hover: none) {
		.more {
			opacity: 1;
		}
	}

	[role='menu'] {
		position: absolute;
		right: 0;
		top: 100%;
		z-index: 10;
		min-width: 180px;
		background: var(--bg-raised);
		border: 1px solid var(--border);
		border-radius: 12px;
		box-shadow: var(--shadow);
		padding: 4px;
	}

	[role='menuitem'] {
		display: block;
		width: 100%;
		text-align: left;
		border: none;
		background: none;
		color: inherit;
		font: inherit;
		padding: 6px 10px;
		border-radius: 6px;
		cursor: pointer;
	}

	[role='menuitem']:hover,
	[role='menuitem']:focus-visible {
		background: var(--bg-hover);
	}

	.danger {
		color: var(--danger, #c0392b);
	}

	.archived {
		margin-top: 12px;
		font-size: 0.9rem;
	}

	.archived summary {
		cursor: pointer;
		color: var(--text-muted);
		padding: 4px 10px;
	}

	.restore {
		border: none;
		background: none;
		color: var(--accent);
		font-size: 0.8rem;
		cursor: pointer;
	}

	h3 {
		font-size: 0.8rem;
		margin: 10px 10px 2px;
	}

	.dot {
		width: 8px;
		height: 8px;
		border-radius: 50%;
		flex-shrink: 0;
	}

	footer {
		margin-top: auto;
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		justify-content: space-between;
		gap: 8px;
		padding: 12px 6px 0;
		font-size: 0.85rem;
	}

	.user {
		color: var(--text-muted);
		overflow: hidden;
		text-overflow: ellipsis;
	}

	/* Phone: inside the drawer (routes/+layout.svelte), full height. */
	@media (max-width: 720px) {
		nav {
			min-height: 100%;
			position: static;
			border-right: none;
		}
	}
</style>
