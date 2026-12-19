// Web Speech API (Chrome: audio goes through Google's servers). Typed locally
// because the API is prefixed and not in every TypeScript DOM lib.

export interface SpeechResultEvent {
	resultIndex: number;
	results: ArrayLike<ArrayLike<{ transcript: string }> & { isFinal: boolean }>;
}

export interface Recognizer {
	lang: string;
	interimResults: boolean;
	continuous: boolean;
	onresult: ((e: SpeechResultEvent) => void) | null;
	onerror: ((e: { error: string }) => void) | null;
	onend: (() => void) | null;
	start(): void;
	stop(): void;
}

type RecognizerCtor = new () => Recognizer;

function ctor(): RecognizerCtor | undefined {
	const w = globalThis as unknown as {
		SpeechRecognition?: RecognizerCtor;
		webkitSpeechRecognition?: RecognizerCtor;
	};
	return w.SpeechRecognition ?? w.webkitSpeechRecognition;
}

export function speechSupported(): boolean {
	return ctor() !== undefined;
}

export function createRecognizer(continuous = false): Recognizer | null {
	const C = ctor();
	if (!C) return null;
	const r = new C();
	r.lang = 'fr-FR';
	r.interimResults = true;
	r.continuous = continuous;
	return r;
}
