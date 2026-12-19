// Web Push subscription of this browser, stored as a `devices` record of the
// current user (platform "web", web_push = PushSubscription JSON).
import { deviceId, pb, resetDeviceId } from './pb';

export type PushState = 'unsupported' | 'server-disabled' | 'denied' | 'off' | 'on';

interface PushConfig {
	public_key: string;
	enabled: boolean;
}

export function pushSupported(): boolean {
	return (
		typeof window !== 'undefined' &&
		window.isSecureContext &&
		'serviceWorker' in navigator &&
		'PushManager' in window &&
		'Notification' in window
	);
}

async function registration(): Promise<ServiceWorkerRegistration> {
	return navigator.serviceWorker.ready;
}

function keyBytes(base64url: string): Uint8Array<ArrayBuffer> {
	const padding = '='.repeat((4 - (base64url.length % 4)) % 4);
	const raw = atob((base64url + padding).replace(/-/g, '+').replace(/_/g, '/'));
	const out = new Uint8Array(new ArrayBuffer(raw.length));
	for (let i = 0; i < raw.length; i++) out[i] = raw.charCodeAt(i);
	return out;
}

export async function pushState(): Promise<PushState> {
	if (!pushSupported()) return 'unsupported';
	const config = await pb.send<PushConfig>('/api/push/config', {});
	if (!config.enabled) return 'server-disabled';
	if (Notification.permission === 'denied') return 'denied';
	const sub = await (await registration()).pushManager.getSubscription();
	return sub ? 'on' : 'off';
}

async function saveDevice(webPush: PushSubscriptionJSON | null) {
	const id = deviceId();
	const data = {
		user_id: pb.authStore.record?.id,
		platform: 'web',
		name: navigator.userAgent.slice(0, 100),
		web_push: webPush,
		last_seen_at: new Date().toISOString()
	};
	try {
		await pb.collection('devices').update(id, data);
	} catch {
		try {
			await pb.collection('devices').create({ id, ...data });
		} catch {
			// The id belongs to another account used in this browser before.
			await pb.collection('devices').create({ id: resetDeviceId(), ...data });
		}
	}
}

/** Asks for permission, subscribes and registers this browser. */
export async function enablePush(): Promise<PushState> {
	const config = await pb.send<PushConfig>('/api/push/config', {});
	if (!config.enabled) return 'server-disabled';
	if ((await Notification.requestPermission()) !== 'granted') return 'denied';
	const reg = await registration();
	const sub =
		(await reg.pushManager.getSubscription()) ??
		(await reg.pushManager.subscribe({
			userVisibleOnly: true,
			applicationServerKey: keyBytes(config.public_key)
		}));
	await saveDevice(sub.toJSON());
	return 'on';
}

export async function disablePush(): Promise<PushState> {
	const sub = await (await registration()).pushManager.getSubscription();
	await sub?.unsubscribe();
	await saveDevice(null);
	return 'off';
}
