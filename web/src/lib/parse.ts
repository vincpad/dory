// Client of POST /api/parse (server/parse). The server validates the LLM
// output: every id in a draft belongs to the user.
import { DEFAULT_TIMEZONE } from './dates';
import { pb } from './pb';
import type { Priority } from './types';

export interface DraftLabel {
	id: string;
	name: string;
}

export interface Draft {
	title: string;
	due_date: string;
	due_time: string;
	priority: Priority;
	space_id: string;
	project_id: string;
	labels: DraftLabel[];
	rrule: string;
	recurrence_mode: '' | 'fixed' | 'after_completion';
	reminders: { offset_minutes: number }[];
	subtasks: { title: string; due_date: string }[];
}

export interface ParseResponse {
	status: 'ok' | 'to_parse';
	provider: string;
	draft?: Draft;
	warnings: string[];
	error?: 'unavailable' | 'quota';
}

export async function parseText(text: string, now = new Date()): Promise<ParseResponse> {
	try {
		return await pb.send<ParseResponse>('/api/parse', {
			method: 'POST',
			body: { text, now: now.toISOString(), timezone: DEFAULT_TIMEZONE }
		});
	} catch (err) {
		// Network failure: same fallback as a provider failure.
		console.error(err);
		return { status: 'to_parse', provider: '', warnings: [], error: 'unavailable' };
	}
}

export interface ParseItem {
	draft: Draft;
	warnings: string[];
}

export interface ManyResponse {
	status: 'ok' | 'to_parse';
	provider: string;
	items: ParseItem[];
	error?: 'unavailable' | 'quota';
}

/** Every task of a dictated passage (voice session). */
export async function parseMany(text: string, now = new Date()): Promise<ManyResponse> {
	try {
		return await pb.send<ManyResponse>('/api/parse', {
			method: 'POST',
			body: { text, now: now.toISOString(), timezone: DEFAULT_TIMEZONE, multiple: true }
		});
	} catch (err) {
		console.error(err);
		return { status: 'to_parse', provider: '', items: [], error: 'unavailable' };
	}
}
