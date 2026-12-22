// Multiple selection in the task lists (bulk date, project, grouping).
class Selection {
	/** Selection mode: a click on a task selects it instead of opening it. */
	active = $state(false);
	ids = $state<string[]>([]);

	has(id: string): boolean {
		return this.ids.includes(id);
	}

	toggle(id: string) {
		this.active = true;
		this.ids = this.has(id) ? this.ids.filter((i) => i !== id) : [...this.ids, id];
	}

	clear() {
		this.ids = [];
		this.active = false;
	}
}

export const selection = new Selection();
