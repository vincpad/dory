// French UI strings. Code stays in English; every user-visible text lives here.
export const t = {
	app: { name: 'Tâches' },
	common: {
		unknown: 'Inconnu',
		cancel: 'Annuler',
		save: 'Enregistrer',
		delete: 'Supprimer',
		close: 'Fermer',
		loading: 'Chargement…'
	},
	auth: {
		title: 'Connexion',
		email: 'E-mail',
		password: 'Mot de passe',
		submit: 'Se connecter',
		logout: 'Se déconnecter',
		failed: 'Identifiants incorrects.'
	},
	nav: {
		today: "Aujourd'hui",
		upcoming: 'À venir',
		all: 'Toutes les tâches',
		projects: 'Projets',
		allSpaces: 'Tous',
		spaceFilter: 'Espace'
	},
	views: {
		today: "Aujourd'hui",
		overdue: 'En retard',
		upcoming: 'À venir',
		all: 'Toutes les tâches',
		noDate: 'Sans date',
		empty: 'Rien à faire ici.',
		noLabel: 'Sans label',
		unassigned: 'Non assignée',
		options: 'Affichage',
		sortBy: 'Trier par',
		groupBy: 'Regrouper par',
		sort: {
			default: 'Par défaut',
			due: 'Échéance',
			priority: 'Priorité',
			created: "Date d'ajout",
			manual: 'Ordre manuel'
		},
		group: {
			none: 'Aucun',
			day: 'Jour',
			project: 'Projet',
			space: 'Espace',
			priority: 'Priorité',
			label: 'Label',
			assignee: 'Assigné'
		}
	},
	task: {
		add: 'Ajouter une tâche',
		addSubtask: 'Ajouter une sous-tâche',
		subtasks: 'Sous-tâches',
		title: 'Titre',
		titlePlaceholder: 'Nom de la tâche',
		description: 'Description',
		dueDate: 'Date',
		dueTime: 'Heure',
		priority: 'Priorité',
		project: 'Projet',
		assignee: 'Assigné',
		nobody: 'Personne',
		complete: 'Terminer',
		reopen: 'Rouvrir',
		edit: 'Modifier',
		expand: 'Afficher les sous-tâches',
		collapse: 'Masquer les sous-tâches',
		recurring: 'Récurrente',
		toParse: 'À analyser',
		dragHandle: 'Déplacer',
		confirmDelete: 'Supprimer cette tâche ?',
		confirmDeleteWithSubtasks: (n: number) =>
			`Supprimer cette tâche et ses ${n} sous-tâche${n > 1 ? 's' : ''} ?`,
		confirmCompleteSubtasks: (n: number) =>
			`Terminer aussi ${n > 1 ? `les ${n} sous-tâches restantes` : 'la sous-tâche restante'} ?`
	},
	errors: {
		generic: 'Une erreur est survenue.',
		offline: 'Serveur injoignable.'
	}
} as const;
