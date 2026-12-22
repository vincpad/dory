// Application state: everything the user can see is loaded once, then kept up
// to date by PocketBase realtime events. Writes go to the API and the returned
// record replaces the local copy.
import type { RecordModel, RecordSubscription } from 'pocketbase';
import { DEFAULT_TIMEZONE, todayIn } from './dates';
import { movable, planGroup } from './bulk';
import { keyAfterLast, keysBetween } from './order';
import { deviceId, pb, uuid } from './pb';
import type {
	Label,
	Project,
	ProjectMember,
	Settings,
	Space,
	Task,
	TaskLabel,
	User,
	ViewName,
	ViewPrefs
} from './types';
import type { Draft } from './parse';
import { DEFAULT_PREFS, type ViewContext } from './views';

const SPACE_FILTER_KEY = 'todo.spaceFilter';

export interface CompleteResponse {
	task: Task;
	duplicate: boolean;
	advanced: boolean;
	done: boolean;
}
const live = 'deleted_at = ""';

type WithId = { id: string; deleted_at?: string };

function upsert<T extends WithId>(list: T[], record: T): T[] {
	if (record.deleted_at) return list.filter((r) => r.id !== record.id);
	const i = list.findIndex((r) => r.id === record.id);
	if (i < 0) return [...list, record];
	const copy = list.slice();
	copy[i] = record;
	return copy;
}

export type TaskInput = Partial<
	Pick<
		Task,
		| 'title'
		| 'description'
		| 'priority'
		| 'due_date'
		| 'due_time'
		| 'project_id'
		| 'parent_id'
		| 'assignee_id'
		| 'rrule'
		| 'recurrence_mode'
		| 'raw_input'
		| 'status'
	>
>;

class AppStore {
	user = $state<User | null>(null);
	spaces = $state<Space[]>([]);
	projects = $state<Project[]>([]);
	members = $state<ProjectMember[]>([]);
	tasks = $state<Task[]>([]);
	labels = $state<Label[]>([]);
	taskLabels = $state<TaskLabel[]>([]);
	users = $state<User[]>([]);
	settings = $state<Settings | null>(null);
	loaded = $state(false);
	error = $state('');
	now = $state(new Date());
	spaceFilter = $state('');

	#unsubscribers: (() => Promise<void>)[] = [];
	#initializing = false;
	#timer: ReturnType<typeof setInterval> | undefined;

	today = $derived(todayIn(this.now, DEFAULT_TIMEZONE));

	/** project id -> space id where the current user files it. */
	projectSpace = $derived(
		new Map(
			this.members.filter((m) => m.user_id === this.user?.id).map((m) => [m.project_id, m.space_id])
		)
	);

	sortedSpaces = $derived([...this.spaces].sort((a, b) => (a.position < b.position ? -1 : 1)));

	/** Projects of the current user, by space then inbox first then position. */
	myProjects = $derived(
		this.projects
			.filter((p) => !p.archived && this.projectSpace.has(p.id))
			.sort((a, b) => {
				const sa = this.sortedSpaces.findIndex((s) => s.id === this.projectSpace.get(a.id));
				const sb = this.sortedSpaces.findIndex((s) => s.id === this.projectSpace.get(b.id));
				if (sa !== sb) return sa - sb;
				if (a.is_inbox !== b.is_inbox) return a.is_inbox ? -1 : 1;
				return a.position < b.position
					? -1
					: a.position > b.position
						? 1
						: a.name.localeCompare(b.name);
			})
	);

	context = $derived<ViewContext>({
		today: this.today,
		tasks: this.tasks,
		projects: new Map(this.projects.map((p) => [p.id, p])),
		projectSpace: this.projectSpace,
		spaceNames: new Map(this.spaces.map((s) => [s.id, s.name])),
		spaceOrder: this.sortedSpaces.map((s) => s.id),
		users: new Map(this.users.map((u) => [u.id, u])),
		labels: new Map(this.labels.map((l) => [l.id, l])),
		taskLabels: this.taskLabels,
		spaceFilter: this.spaceFilter
	});

	async init() {
		if (this.#initializing || !pb.authStore.record) return;
		this.#initializing = true;
		try {
			// The stored token may be expired server-side or belong to a deleted
			// account (e.g. after a database reset): PocketBase then answers as
			// a guest and every list comes back empty. Ask the server first.
			await pb.collection('users').authRefresh();
		} catch (err) {
			this.#initializing = false;
			const status = (err as { status?: number }).status ?? 0;
			if (status === 401 || status === 403 || status === 404) {
				pb.authStore.clear();
				this.user = null;
				return;
			}
			// Network failure: keep the session, show the offline message.
			console.error(err);
			this.error = 'load';
		}
		const model = pb.authStore.record;
		if (!model) return;
		this.user = { id: model.id, name: model.name as string, email: model.email as string };
		this.spaceFilter = localStorage.getItem(SPACE_FILTER_KEY) ?? '';
		this.#initializing = false;
		if (this.error) return;
		try {
			await this.load();
			await this.subscribe();
			this.loaded = true;
			this.error = '';
		} catch (err) {
			console.error(err);
			this.error = 'load';
		}
		clearInterval(this.#timer);
		// Keeps "today" correct across midnight.
		this.#timer = setInterval(() => (this.now = new Date()), 60_000);
	}

	async load() {
		const [spaces, projects, members, tasks, labels, taskLabels, users, settings] =
			await Promise.all([
				pb.collection('spaces').getFullList<Space>({ filter: live }),
				pb.collection('projects').getFullList<Project>({ filter: live }),
				pb.collection('project_members').getFullList<ProjectMember>({ filter: live }),
				pb.collection('tasks').getFullList<Task>({ filter: live }),
				pb.collection('labels').getFullList<Label>({ filter: live }),
				pb.collection('task_labels').getFullList<TaskLabel>({ filter: live }),
				pb.collection('users').getFullList<User>(),
				pb.collection('settings').getFullList<Settings>()
			]);
		this.spaces = spaces;
		this.projects = projects;
		this.members = members;
		this.tasks = tasks;
		this.labels = labels;
		this.taskLabels = taskLabels;
		this.users = users;
		this.settings = settings[0] ?? null;
		if (this.spaceFilter && !spaces.some((s) => s.id === this.spaceFilter)) this.setSpaceFilter('');
	}

	async subscribe() {
		await this.unsubscribe();
		const bind = <T extends WithId>(collection: string, apply: (fn: (list: T[]) => T[]) => void) =>
			pb
				.collection(collection)
				.subscribe<T & RecordModel>('*', (e: RecordSubscription<T & RecordModel>) => {
					apply((list) =>
						e.action === 'delete'
							? list.filter((r) => r.id !== e.record.id)
							: upsert(list, e.record)
					);
				});
		this.#unsubscribers = await Promise.all([
			bind<Task>('tasks', (fn) => (this.tasks = fn(this.tasks))),
			bind<Project>('projects', (fn) => (this.projects = fn(this.projects))),
			bind<ProjectMember>('project_members', (fn) => (this.members = fn(this.members))),
			bind<Space>('spaces', (fn) => (this.spaces = fn(this.spaces)))
		]);
	}

	async unsubscribe() {
		await Promise.all(this.#unsubscribers.map((u) => u().catch(() => {})));
		this.#unsubscribers = [];
	}

	async login(email: string, password: string) {
		await pb.collection('users').authWithPassword(email, password);
		await this.init();
	}

	async logout() {
		clearInterval(this.#timer);
		await this.unsubscribe();
		pb.authStore.clear();
		this.user = null;
		this.loaded = false;
		this.tasks = [];
		this.projects = [];
		this.members = [];
		this.spaces = [];
	}

	setSpaceFilter(spaceId: string) {
		this.spaceFilter = spaceId;
		localStorage.setItem(SPACE_FILTER_KEY, spaceId);
	}

	// --- Queries ---------------------------------------------------------------

	task(id: string): Task | undefined {
		return this.tasks.find((t) => t.id === id);
	}

	project(id: string): Project | undefined {
		return this.projects.find((p) => p.id === id);
	}

	children(taskId: string): Task[] {
		return this.tasks
			.filter((t) => t.parent_id === taskId)
			.sort((a, b) => (a.position < b.position ? -1 : 1));
	}

	/** Inbox where new tasks go: the filtered space's, else the default space's. */
	defaultProjectId(): string {
		const spaceId = this.spaceFilter || this.settings?.default_space_id || this.sortedSpaces[0]?.id;
		const inbox = this.myProjects.find(
			(p) => p.is_inbox && this.projectSpace.get(p.id) === spaceId
		);
		return inbox?.id ?? this.myProjects[0]?.id ?? '';
	}

	membersOf(projectId: string): User[] {
		const ids = this.members.filter((m) => m.project_id === projectId).map((m) => m.user_id);
		return this.users.filter((u) => ids.includes(u.id));
	}

	viewPrefs(view: ViewName): ViewPrefs {
		return { ...DEFAULT_PREFS[view], ...(this.settings?.view_prefs?.[view] ?? {}) };
	}

	// --- Mutations ---------------------------------------------------------------

	#apply(record: Task) {
		this.tasks = upsert(this.tasks, record);
	}

	async createTask(input: TaskInput): Promise<Task> {
		const projectId = input.project_id || this.defaultProjectId();
		const parentId = input.parent_id ?? '';
		const siblings = this.tasks.filter(
			(t) => t.project_id === projectId && t.parent_id === parentId
		);
		const record = await pb.collection('tasks').create<Task>({
			id: uuid(),
			title: input.title,
			description: input.description ?? '',
			priority: input.priority ?? 4,
			due_date: input.due_date ?? '',
			due_time: input.due_date ? (input.due_time ?? '') : '',
			project_id: projectId,
			parent_id: parentId,
			assignee_id: input.assignee_id ?? '',
			rrule: input.rrule ?? '',
			recurrence_mode: input.recurrence_mode || 'fixed',
			raw_input: input.raw_input ?? '',
			status: input.status ?? 'open',
			timezone: DEFAULT_TIMEZONE,
			position: keyAfterLast(siblings)
		});
		this.#apply(record);
		return record;
	}

	/** Saves a reviewed natural-language draft with its subtasks, reminders and labels. */
	async createFromDraft(draft: Draft, rawText: string): Promise<Task> {
		const task = await this.createTask({
			title: draft.title,
			due_date: draft.due_date,
			due_time: draft.due_time,
			priority: draft.priority,
			project_id: draft.project_id,
			rrule: draft.rrule,
			recurrence_mode: draft.recurrence_mode || 'fixed',
			raw_input: rawText
		});
		for (const sub of draft.subtasks) {
			await this.createTask({
				title: sub.title,
				due_date: sub.due_date,
				project_id: task.project_id,
				parent_id: task.id
			});
		}
		const userId = this.user!.id;
		await Promise.all([
			...draft.reminders.map((r) =>
				pb.collection('reminders').create({
					id: uuid(),
					task_id: task.id,
					user_id: userId,
					type: 'offset',
					offset_minutes: r.offset_minutes
				})
			),
			...draft.labels.map(async (l) => {
				const link = await pb.collection('task_labels').create<TaskLabel>({
					id: uuid(),
					task_id: task.id,
					label_id: l.id,
					user_id: userId
				});
				this.taskLabels = [...this.taskLabels, link];
			})
		]);
		return task;
	}

	/** Parse failed or offline: keep the raw sentence, the server retries later. */
	createToParse(text: string): Promise<Task> {
		return this.createTask({ title: text, raw_input: text, status: 'to_parse' });
	}

	async updateTask(id: string, patch: Partial<Task>): Promise<Task> {
		const record = await pb.collection('tasks').update<Task>(id, patch);
		this.#apply(record);
		return record;
	}

	/** Completes or reopens a task; optionally completes its open subtasks too. */
	async toggleComplete(task: Task, withSubtasks = false) {
		if (task.status === 'done') {
			await this.updateTask(task.id, { status: 'open', completed_at: '' });
			return;
		}
		if (withSubtasks) {
			const open = this.children(task.id).filter((c) => c.status !== 'done');
			await Promise.all(open.map((c) => this.completeTask(c)));
		}
		await this.completeTask(task);
	}

	/**
	 * Server-side completion (POST /api/tasks/{id}/complete): records the
	 * occurrence, moves a recurring task to its next occurrence and unchecks
	 * its subtasks, or marks a one-off task done. Idempotent.
	 */
	async completeTask(task: Task): Promise<CompleteResponse> {
		const res = await pb.send<CompleteResponse>(`/api/tasks/${task.id}/complete`, {
			method: 'POST',
			body: { occurrence_date: task.due_date, device_id: deviceId() }
		});
		this.#apply(res.task);
		if (res.advanced) {
			for (const child of this.children(task.id)) {
				if (child.status === 'done') this.#apply({ ...child, status: 'open', completed_at: '' });
			}
		}
		return res;
	}

	/** Soft delete (sync-friendly), subtasks included. */
	async deleteTask(task: Task) {
		const deletedAt = new Date().toISOString();
		const ids = [...this.children(task.id).map((c) => c.id), task.id];
		for (const id of ids) {
			const record = await pb.collection('tasks').update<Task>(id, { deleted_at: deletedAt });
			this.#apply(record);
		}
	}

	async moveTask(task: Task, position: string) {
		// Optimistic: reorder immediately, the server confirms.
		this.#apply({ ...task, position });
		await this.updateTask(task.id, { position });
	}

	// --- Projects --------------------------------------------------------------

	/** Archived projects of the current user (sidebar « Archivés »). */
	get archivedProjects(): Project[] {
		return this.projects
			.filter((p) => p.archived && this.projectSpace.has(p.id))
			.sort((a, b) => a.name.localeCompare(b.name));
	}

	isOwner(project: Project): boolean {
		return project.owner_id === this.user?.id;
	}

	myMembership(projectId: string): ProjectMember | undefined {
		return this.members.find((m) => m.project_id === projectId && m.user_id === this.user?.id);
	}

	/** Members of a project with their user, owner first. */
	projectMembers(projectId: string): { member: ProjectMember; user: User | undefined }[] {
		return this.members
			.filter((m) => m.project_id === projectId)
			.sort((a, b) => (a.role === b.role ? 0 : a.role === 'owner' ? -1 : 1))
			.map((member) => ({ member, user: this.users.find((u) => u.id === member.user_id) }));
	}

	async #reloadMembers(projectId: string) {
		const rows = await pb
			.collection('project_members')
			.getFullList<ProjectMember>({ filter: pb.filter('project_id = {:p}', { p: projectId }) });
		this.members = [...this.members.filter((m) => m.project_id !== projectId), ...rows];
	}

	/** Creates a project filed in spaceId (server: owner membership in that space). */
	async createProject(input: { name: string; color: string; spaceId: string }): Promise<Project> {
		const inSpace = this.myProjects.filter((p) => this.projectSpace.get(p.id) === input.spaceId);
		const project = await pb.collection('projects').create<Project>({
			owner_id: this.user?.id,
			name: input.name.trim(),
			color: input.color,
			position: keyAfterLast(inSpace),
			space_id: input.spaceId
		});
		this.projects = upsert(this.projects, project);
		await this.#reloadMembers(project.id);
		return project;
	}

	async updateProject(id: string, patch: Partial<Project>): Promise<Project> {
		const project = await pb.collection('projects').update<Project>(id, patch);
		this.projects = upsert(this.projects, project);
		return project;
	}

	/** Files the project in another of my spaces (my membership only). */
	async moveProjectToSpace(projectId: string, spaceId: string) {
		const mine = this.myMembership(projectId);
		if (!mine || mine.space_id === spaceId) return;
		const row = await pb
			.collection('project_members')
			.update<ProjectMember>(mine.id, { space_id: spaceId });
		this.members = upsert(this.members, row);
	}

	/** Owner only: soft delete; the server deletes its tasks the same way. */
	async deleteProject(project: Project) {
		await this.updateProject(project.id, { deleted_at: new Date().toISOString() });
		this.#forgetProject(project.id);
	}

	#forgetProject(projectId: string) {
		this.projects = this.projects.filter((p) => p.id !== projectId);
		this.tasks = this.tasks.filter((t) => t.project_id !== projectId);
		this.members = this.members.filter((m) => m.project_id !== projectId);
	}

	/** Owner: shares the project with the account behind email. */
	async inviteMember(projectId: string, email: string) {
		await pb.send(`/api/projects/${projectId}/members`, { method: 'POST', body: { email } });
		await this.#reloadMembers(projectId);
		this.users = await pb.collection('users').getFullList<User>();
	}

	/** The owner removes a member, or a member leaves (then loses the project). */
	async removeMember(member: ProjectMember) {
		await pb.collection('project_members').delete(member.id);
		if (member.user_id === this.user?.id) this.#forgetProject(member.project_id);
		else this.members = this.members.filter((m) => m.id !== member.id);
	}

	// --- Completed tasks and trash -----------------------------------------------

	/** Tasks of my projects in the current space filter (Terminées). */
	inScope = (task: Task): boolean =>
		this.projectSpace.has(task.project_id) &&
		(!this.spaceFilter || this.projectSpace.get(task.project_id) === this.spaceFilter);

	/** Deleted tasks (not kept in the live lists). */
	loadTrash(): Promise<Task[]> {
		return pb.collection('tasks').getFullList<Task>({ filter: 'deleted_at != ""' });
	}

	trashStats(): Promise<{ count: number; bytes: number }> {
		return pb.send('/api/trash', { method: 'GET' });
	}

	/** Back from the trash, with the subtasks deleted at the same time. */
	async restore(task: Task, children: Task[]) {
		for (const t of [task, ...children]) {
			const record = await pb.collection('tasks').update<Task>(t.id, { deleted_at: '' });
			this.#apply(record);
		}
	}

	/** Deletes the trash for good (photos included). */
	emptyTrash(): Promise<{ deleted: number }> {
		return pb.send('/api/trash/empty', { method: 'POST' });
	}

	// --- Photos ------------------------------------------------------------------

	async addPhotos(taskId: string, files: File[]) {
		const record = await pb.collection('tasks').update<Task>(taskId, { 'photos+': files });
		this.#apply(record);
	}

	async removePhoto(taskId: string, name: string) {
		const record = await pb.collection('tasks').update<Task>(taskId, { 'photos-': [name] });
		this.#apply(record);
	}

	// --- Bulk actions (selection) ---------------------------------------------

	/** Same date (and time) for every selected task; '' clears it. */
	async bulkSetDue(ids: string[], dueDate: string, dueTime: string) {
		await Promise.all(
			ids.map((id) =>
				this.updateTask(id, {
					due_date: dueDate,
					due_time: dueDate ? dueTime : '',
					...(dueDate ? {} : { rrule: '' })
				})
			)
		);
	}

	/** Top-level tasks move to another project; their subtasks follow on the server. */
	async bulkMove(ids: string[], projectId: string) {
		const tasks = movable(ids.map((id) => this.task(id)).filter((t): t is Task => !!t));
		const siblings = this.tasks.filter(
			(t) => t.project_id === projectId && !t.parent_id && !t.deleted_at
		);
		const keys = keysBetween(
			siblings
				.map((t) => t.position)
				.sort()
				.at(-1) ?? null,
			null,
			tasks.length
		);
		await Promise.all(
			tasks.map((t, i) => this.updateTask(t.id, { project_id: projectId, position: keys[i] }))
		);
		return tasks.length;
	}

	/**
	 * Groups the selection under `parentId`, or under a new task titled
	 * `newTitle` (in the first selected task's project). Returns the tasks
	 * that could not move (they have subtasks of their own).
	 */
	async groupUnder(ids: string[], parentId: string, newTitle = ''): Promise<Task[]> {
		const selected = ids.map((id) => this.task(id)).filter((t): t is Task => !!t);
		let parent = parentId ? this.task(parentId) : undefined;
		if (!parent) {
			parent = await this.createTask({
				title: newTitle.trim(),
				project_id: selected[0]?.project_id ?? this.defaultProjectId()
			});
		}
		const plan = planGroup(selected, parent, this.tasks);
		for (const u of plan.updates) await this.updateTask(u.id, u.patch);
		return plan.blocked;
	}

	async updateSettings(patch: Partial<Settings>) {
		if (!this.settings) return;
		this.settings = await pb.collection('settings').update<Settings>(this.settings.id, patch);
	}

	async setViewPrefs(view: ViewName, prefs: ViewPrefs) {
		if (!this.settings) return;
		const viewPrefs = { ...(this.settings.view_prefs ?? {}), [view]: prefs };
		this.settings = { ...this.settings, view_prefs: viewPrefs };
		this.settings = await pb
			.collection('settings')
			.update<Settings>(this.settings.id, { view_prefs: viewPrefs });
	}
}

export const store = new AppStore();
