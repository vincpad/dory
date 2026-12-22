// Records as returned by the PocketBase API (see server/migrations).

export interface BaseRecord {
	id: string;
	created_at: string;
	updated_at: string;
	deleted_at: string;
}

export interface User {
	id: string;
	name: string;
	email?: string;
}

export interface Space extends BaseRecord {
	user_id: string;
	name: string;
	color: string;
	position: string;
}

export interface Project extends BaseRecord {
	owner_id: string;
	name: string;
	color: string;
	is_inbox: boolean;
	position: string;
	archived: boolean;
}

export interface ProjectMember extends BaseRecord {
	project_id: string;
	user_id: string;
	space_id: string;
	role: 'owner' | 'member';
	position: string;
}

export type TaskStatus = 'open' | 'done' | 'to_parse';
export type Priority = 1 | 2 | 3 | 4;

export interface Task extends BaseRecord {
	project_id: string;
	assignee_id: string;
	parent_id: string;
	title: string;
	description: string;
	priority: Priority;
	/** Local calendar date YYYY-MM-DD, or "" */
	due_date: string;
	/** Local wall-clock time HH:MM, or "" */
	due_time: string;
	timezone: string;
	rrule: string;
	recurrence_mode: 'fixed' | 'after_completion';
	status: TaskStatus;
	raw_input: string;
	/** Fractional index key */
	position: string;
	completed_at: string;
	catch_up: boolean;
	/** File names (protected: read with a file token). */
	photos?: string[];
}

export interface Label extends BaseRecord {
	user_id: string;
	name: string;
	color: string;
}

export interface TaskLabel extends BaseRecord {
	task_id: string;
	label_id: string;
	user_id: string;
}

export type ViewName = 'today' | 'upcoming' | 'project' | 'all';
export type SortBy = 'default' | 'due' | 'priority' | 'created' | 'manual';
export type GroupBy = 'none' | 'day' | 'project' | 'space' | 'priority' | 'label' | 'assignee';

export interface ViewPrefs {
	sort: SortBy;
	group: GroupBy;
}

export interface Settings extends BaseRecord {
	user_id: string;
	default_space_id: string;
	default_reminder_enabled: boolean;
	default_reminder_minutes: number;
	view_prefs: Partial<Record<ViewName, ViewPrefs>> | null;
	notification_prefs: Partial<Record<NotificationKind, boolean>> | null;
}

export type NotificationKind = 'reminders' | 'assigned' | 'shared_added' | 'shared_completed';
