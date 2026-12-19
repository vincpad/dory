/// <reference no-default-lib="true"/>
/// <reference lib="esnext" />
/// <reference lib="webworker" />
// Web Push only: the app needs the server anyway, so nothing is cached.
const sw = self as unknown as ServiceWorkerGlobalScope;

interface PushPayload {
	title?: string;
	body?: string;
	url?: string;
	tag?: string;
}

sw.addEventListener('install', () => void sw.skipWaiting());
sw.addEventListener('activate', (event) => event.waitUntil(sw.clients.claim()));

function payload(event: PushEvent): PushPayload {
	try {
		return (event.data?.json() ?? {}) as PushPayload;
	} catch {
		return { body: event.data?.text() };
	}
}

sw.addEventListener('push', (event) => {
	const data = payload(event);
	event.waitUntil(
		sw.registration.showNotification(data.title || 'Tâches', {
			body: data.body ?? '',
			tag: data.tag,
			icon: '/icon-192.png',
			badge: '/icon-192.png',
			data: { url: data.url || '/today' }
		})
	);
});

// Focus an open window of the app (and navigate it), or open a new one.
sw.addEventListener('notificationclick', (event) => {
	event.notification.close();
	const url = new URL(
		(event.notification.data as { url?: string })?.url ?? '/today',
		sw.location.origin
	).href;
	event.waitUntil(
		(async () => {
			const windows = await sw.clients.matchAll({ type: 'window', includeUncontrolled: true });
			for (const client of windows) {
				if (new URL(client.url).origin === sw.location.origin) {
					await client.focus();
					await client.navigate(url);
					return;
				}
			}
			await sw.clients.openWindow(url);
		})()
	);
});
