import PocketBase from 'pocketbase';

// Same origin: PocketBase serves the SPA in production, Vite proxies /api in dev.
export const pb = new PocketBase('/');
pb.autoCancellation(false);

/**
 * RFC 4122 v4 UUID. crypto.randomUUID only exists in secure contexts (HTTPS or
 * localhost); getRandomValues works everywhere.
 */
export function uuid(): string {
	const b = crypto.getRandomValues(new Uint8Array(16));
	b[6] = (b[6] & 0x0f) | 0x40;
	b[8] = (b[8] & 0x3f) | 0x80;
	const h = [...b].map((x) => x.toString(16).padStart(2, '0')).join('');
	return `${h.slice(0, 8)}-${h.slice(8, 12)}-${h.slice(12, 16)}-${h.slice(16, 20)}-${h.slice(20)}`;
}

const DEVICE_KEY = 'todo.deviceId';
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;

/** Stable id of this browser: its `devices` record id, also sent with completions. */
export function deviceId(): string {
	let id = localStorage.getItem(DEVICE_KEY);
	if (!id || !UUID.test(id)) {
		id = uuid();
		localStorage.setItem(DEVICE_KEY, id);
	}
	return id;
}

export function resetDeviceId(): string {
	localStorage.removeItem(DEVICE_KEY);
	return deviceId();
}
