import { describe, expect, it } from 'vitest';
import { describeReminder, describeRRule } from './recurrence';

describe('describeRRule', () => {
	const cases: [string, string, string?][] = [
		['FREQ=DAILY', 'Tous les jours'],
		['FREQ=DAILY;INTERVAL=4', "Tous les 4 jours, après l'avoir fait", 'after_completion'],
		['FREQ=WEEKLY;BYDAY=MO', 'Tous les lundis'],
		['RRULE:FREQ=WEEKLY;BYDAY=MO,TH', 'Tous les lundis et jeudis'],
		['FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR', 'En semaine'],
		['FREQ=WEEKLY;INTERVAL=2;BYDAY=TU', 'Un mardi sur deux'],
		['FREQ=WEEKLY;INTERVAL=3;BYDAY=MO,FR', 'Toutes les 3 semaines, le lundi et vendredi'],
		['FREQ=MONTHLY;BYMONTHDAY=15', 'Tous les 15 du mois'],
		['FREQ=MONTHLY;BYMONTHDAY=1', 'Tous les 1er du mois'],
		['FREQ=MONTHLY;BYMONTHDAY=-1', 'Le dernier jour du mois'],
		['FREQ=MONTHLY;BYMONTHDAY=28,29,30;BYSETPOS=-1', 'Le 30 du mois (ou le dernier jour)'],
		['FREQ=MONTHLY;BYDAY=1MO', 'Le premier lundi du mois'],
		['FREQ=MONTHLY;BYDAY=-1FR', 'Le dernier vendredi du mois'],
		['FREQ=MONTHLY;INTERVAL=3', 'Tous les 3 mois'],
		['FREQ=YEARLY', 'Tous les ans'],
		['FREQ=YEARLY;BYMONTH=3;BYMONTHDAY=3', 'Tous les ans, le 3 mars'],
		['FREQ=WEEKLY;BYDAY=SA;COUNT=5', 'Tous les samedis (5 fois)'],
		['FREQ=DAILY;UNTIL=20270131T000000Z', "Tous les jours jusqu'au 31 janvier 2027"],
		['FREQ=HOURLY', 'FREQ=HOURLY']
	];
	for (const [rule, label, mode] of cases) {
		it(rule, () => expect(describeRRule(rule, mode)).toBe(label));
	}

	it('is empty without a rule', () => {
		expect(describeRRule('')).toBe('');
	});
});

describe('describeReminder', () => {
	it('formats offsets', () => {
		expect(describeReminder(-15)).toBe('15 min avant');
		expect(describeReminder(-60)).toBe('1 h avant');
		expect(describeReminder(-1440)).toBe('La veille');
		expect(describeReminder(-2880)).toBe('2 jours avant');
		expect(describeReminder(0)).toBe("À l'échéance");
	});
});
