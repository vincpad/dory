// French labels for the RRULEs the app produces (docs/SPECS.md § Tâches
// récurrentes). Unknown shapes fall back to the raw rule.

const DAYS: Record<string, [string, string]> = {
	MO: ['lundi', 'lundis'],
	TU: ['mardi', 'mardis'],
	WE: ['mercredi', 'mercredis'],
	TH: ['jeudi', 'jeudis'],
	FR: ['vendredi', 'vendredis'],
	SA: ['samedi', 'samedis'],
	SU: ['dimanche', 'dimanches']
};
const ORDINALS: Record<string, string> = {
	'1': 'premier',
	'2': 'deuxième',
	'3': 'troisième',
	'4': 'quatrième',
	'-1': 'dernier'
};
const MONTHS = [
	'janvier',
	'février',
	'mars',
	'avril',
	'mai',
	'juin',
	'juillet',
	'août',
	'septembre',
	'octobre',
	'novembre',
	'décembre'
];
const WEEKDAYS = 'MO,TU,WE,TH,FR';

export function parseRRule(rule: string): Record<string, string> {
	const parts: Record<string, string> = {};
	for (const part of rule.replace(/^RRULE:/i, '').split(';')) {
		const [key, value] = part.split('=');
		if (key && value) parts[key.toUpperCase()] = value.toUpperCase();
	}
	return parts;
}

function joinFr(items: string[]): string {
	return items.length <= 1
		? (items[0] ?? '')
		: `${items.slice(0, -1).join(', ')} et ${items.at(-1)}`;
}

function dayOfMonth(n: string): string {
	return n === '1' ? '1er' : n;
}

function describe(p: Record<string, string>): string | null {
	const interval = Number(p.INTERVAL ?? '1');
	switch (p.FREQ) {
		case 'DAILY':
			return interval === 1 ? 'Tous les jours' : `Tous les ${interval} jours`;
		case 'WEEKLY': {
			const days = (p.BYDAY ?? '').split(',').filter((d) => d in DAYS);
			if (days.length === 0)
				return interval === 1 ? 'Toutes les semaines' : `Toutes les ${interval} semaines`;
			if (p.BYDAY === WEEKDAYS && interval === 1) return 'En semaine';
			if (interval === 1) return `Tous les ${joinFr(days.map((d) => DAYS[d][1]))}`;
			if (interval === 2 && days.length === 1) return `Un ${DAYS[days[0]][0]} sur deux`;
			return `Toutes les ${interval} semaines, le ${joinFr(days.map((d) => DAYS[d][0]))}`;
		}
		case 'MONTHLY': {
			const every = interval === 1 ? 'Tous les mois' : `Tous les ${interval} mois`;
			if (p.BYSETPOS === '-1' && p.BYMONTHDAY) {
				const last = p.BYMONTHDAY.split(',').at(-1)!;
				return `Le ${last} du mois (ou le dernier jour)`;
			}
			if (p.BYMONTHDAY === '-1')
				return interval === 1 ? 'Le dernier jour du mois' : `${every}, le dernier jour`;
			if (p.BYMONTHDAY && !p.BYMONTHDAY.includes(',')) {
				return interval === 1
					? `Tous les ${dayOfMonth(p.BYMONTHDAY)} du mois`
					: `${every}, le ${dayOfMonth(p.BYMONTHDAY)}`;
			}
			const m = /^(-?\d)([A-Z]{2})$/.exec(p.BYDAY ?? '');
			if (m && ORDINALS[m[1]] && DAYS[m[2]]) {
				const label = `le ${ORDINALS[m[1]]} ${DAYS[m[2]][0]} du mois`;
				return interval === 1
					? label.charAt(0).toUpperCase() + label.slice(1)
					: `${every}, ${label}`;
			}
			if (!p.BYDAY && !p.BYMONTHDAY) return every;
			return null;
		}
		case 'YEARLY': {
			const every = interval === 1 ? 'Tous les ans' : `Tous les ${interval} ans`;
			const month = Number(p.BYMONTH);
			if (p.BYMONTHDAY && month >= 1 && month <= 12) {
				return `${every}, le ${dayOfMonth(p.BYMONTHDAY)} ${MONTHS[month - 1]}`;
			}
			return every;
		}
		default:
			return null;
	}
}

/** « Tous les lundis », « Le dernier jour du mois, après l'avoir fait »… */
export function describeRRule(rule: string, mode: string = 'fixed'): string {
	if (!rule) return '';
	const p = parseRRule(rule);
	let label = describe(p) ?? rule;
	if (p.COUNT) label += ` (${p.COUNT} fois)`;
	if (p.UNTIL) {
		const m = /^(\d{4})(\d{2})(\d{2})/.exec(p.UNTIL);
		if (m) label += ` jusqu'au ${Number(m[3])} ${MONTHS[Number(m[2]) - 1]} ${m[1]}`;
	}
	if (mode === 'after_completion') label += ", après l'avoir fait";
	return label;
}

/** « 15 min avant », « 1 h avant », « La veille », « À l'échéance ». */
export function describeReminder(offsetMinutes: number): string {
	const before = -offsetMinutes;
	if (before === 0) return "À l'échéance";
	if (before === 1440) return 'La veille';
	if (before % 1440 === 0) return `${before / 1440} jours avant`;
	if (before % 60 === 0) return `${before / 60} h avant`;
	return `${before} min avant`;
}
