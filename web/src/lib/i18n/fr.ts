// French UI strings. Code stays in English; every user-visible text lives here.
export const t = {
	app: { name: 'Dory' },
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
	projects: {
		add: 'Nouveau projet',
		create: 'Créer le projet',
		edit: 'Modifier le projet',
		name: 'Nom',
		space: 'Espace',
		color: 'Couleur',
		menu: (name: string) => `Actions du projet ${name}`,
		share: 'Partager…',
		archive: 'Archiver',
		unarchive: 'Restaurer',
		archived: 'Archivés',
		delete: 'Supprimer',
		leave: 'Quitter le projet',
		confirmDelete: (name: string) =>
			`Supprimer « ${name} » et toutes ses tâches, pour tous ses membres ?`,
		confirmLeave: (name: string) => `Quitter « ${name} » ? Vous n'en verrez plus les tâches.`,
		shareTitle: (name: string) => `Partager « ${name} »`,
		members: 'Membres',
		owner: 'propriétaire',
		you: 'vous',
		inviteEmail: "E-mail de l'invité",
		invite: 'Inviter',
		invited: 'Invitation envoyée.',
		remove: 'Retirer',
		onlyOwnerShares: 'Seul le propriétaire du projet peut inviter ou retirer des membres.'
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
		timePlaceholder: 'Heure (ex. 9h30)',
		previousMonth: 'Mois précédent',
		nextMonth: 'Mois suivant',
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
		recurrence: 'Récurrence',
		rrule: 'Règle (RRULE)',
		noRecurrence: 'Ne se répète pas',
		modeFixed: 'Selon le calendrier',
		modeAfter: "Après l'avoir fait",
		catchUp: 'Rattraper les occurrences manquées une par une',
		nextAfter: (date: string) => `Après celle-ci : ${date}`,
		seriesEnds: 'Dernière occurrence de la série',
		invalidRule: 'Règle invalide',
		toParse: 'À analyser',
		dragHandle: 'Déplacer',
		confirmDelete: 'Supprimer cette tâche ?',
		confirmDeleteWithSubtasks: (n: number) =>
			`Supprimer cette tâche et ses ${n} sous-tâche${n > 1 ? 's' : ''} ?`,
		confirmCompleteSubtasks: (n: number) =>
			`Terminer aussi ${n > 1 ? `les ${n} sous-tâches restantes` : 'la sous-tâche restante'} ?`
	},
	quick: {
		label: 'Ajout rapide',
		placeholder: 'Ajouter en langage naturel : « appeler le plombier mardi 9h urgent »',
		analyze: 'Analyser',
		analyzing: 'Analyse…',
		dictate: 'Dicter',
		stopDictation: 'Arrêter la dictée',
		listening: 'Je vous écoute…',
		micError: 'Dictée impossible : vérifiez l’accès au micro.',
		preview: 'Aperçu de la tâche',
		save: 'Enregistrer',
		recurrence: 'Récurrence',
		rruleInput: 'Règle de récurrence (RRULE)',
		removeRecurrence: 'Retirer la récurrence',
		removeReminder: (label: string) => `Retirer le rappel ${label}`,
		removeLabel: (label: string) => `Retirer le label ${label}`,
		removeSubtask: (title: string) => `Retirer la sous-tâche ${title}`,
		toParse:
			'Analyse indisponible : la tâche est enregistrée telle quelle et sera analysée automatiquement plus tard.',
		quota: 'Quota du service d’analyse atteint : la tâche sera analysée plus tard.',
		saved: (title: string) => `« ${title} » ajoutée.`,
		simulated:
			'Analyse simulée (serveur de développement, provider « fake ») : seules quelques tournures simples sont comprises. Pour utiliser Gemini : DEV_LLM_PROVIDER=gemini make dev.'
	},
	voice: {
		open: 'Dicter plusieurs tâches',
		title: 'Ajout vocal',
		listening: 'Je vous écoute…',
		paused: 'En pause',
		hint: 'Dites tout ce que vous avez à faire, une tâche après l’autre.',
		unsupported:
			'La dictée n’est pas disponible dans ce navigateur (Chrome, Edge ou Safari) : tapez vos tâches ci-dessous.',
		micDenied: 'Micro refusé : autorisez-le dans le navigateur ou tapez vos tâches.',
		typePlaceholder: 'Ou tapez une ou plusieurs tâches, puis Entrée',
		typeLabel: 'Saisie au clavier',
		pause: 'Mettre en pause',
		resume: 'Reprendre',
		cancel: 'Abandonner',
		confirmCancel: (n: number) => `Abandonner ${n > 1 ? `les ${n} tâches` : 'la tâche'} ?`,
		save: (n: number) => `Enregistrer ${n > 1 ? `les ${n} tâches` : 'la tâche'}`,
		saved: (n: number) => `${n} tâche${n > 1 ? 's' : ''} ajoutée${n > 1 ? 's' : ''}.`,
		analyzing: 'Analyse…',
		remove: (title: string) => `Retirer « ${title} »`,
		editTitle: 'Titre de la tâche',
		empty: 'Les tâches apparaîtront ici au fur et à mesure.',
		subtasks: (n: number) => `${n} sous-tâche${n > 1 ? 's' : ''}`
	},
	settings: {
		open: 'Réglages',
		title: 'Réglages',
		deviceSection: 'Notifications sur cet appareil',
		enable: 'Activer',
		disable: 'Désactiver',
		state: {
			unsupported:
				'Ce navigateur ne peut pas recevoir de notifications (sur iPhone, ajoutez d’abord l’app à l’écran d’accueil).',
			'server-disabled': 'Les notifications ne sont pas configurées sur le serveur.',
			denied: 'Notifications bloquées : autorisez-les dans les réglages du navigateur.',
			off: 'Désactivées sur cet appareil.',
			on: 'Activées sur cet appareil.'
		},
		kindsSection: 'Me prévenir',
		kinds: {
			reminders: 'Rappels de mes tâches',
			assigned: 'Quand on m’assigne une tâche',
			shared_added: 'Quand une tâche est ajoutée dans un projet partagé',
			shared_completed: 'Quand une tâche partagée est terminée'
		},
		defaultReminder: 'Rappel par défaut pour les tâches avec une heure',
		minutesBefore: 'minutes avant',
		saved: 'Réglages enregistrés.'
	},
	errors: {
		generic: 'Une erreur est survenue.',
		offline: 'Serveur injoignable.'
	}
} as const;
