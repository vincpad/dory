// Authenticates the temporary superuser created by scripts/e2e.sh. The token
// is shared with workers through process.env.
export default async function globalSetup() {
	const base = process.env.PB_URL ?? 'http://127.0.0.1:8090';
	const { SU_EMAIL, SU_PASSWORD } = process.env;
	if (!SU_EMAIL || !SU_PASSWORD) throw new Error('SU_EMAIL / SU_PASSWORD missing: run make e2e');
	const res = await fetch(`${base}/api/collections/_superusers/auth-with-password`, {
		method: 'POST',
		headers: { 'Content-Type': 'application/json' },
		body: JSON.stringify({ identity: SU_EMAIL, password: SU_PASSWORD })
	});
	if (!res.ok) throw new Error(`superuser auth failed: ${res.status} ${await res.text()}`);
	process.env.SU_TOKEN = ((await res.json()) as { token: string }).token;
}
