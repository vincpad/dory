<script lang="ts">
	import ViewPage from '#lib/components/ViewPage.svelte';
	import type { PageProps } from './$types';

	let { params }: PageProps = $props();
</script>

{#key params.id}
	<ViewPage view="project" projectId={params.id} />
{/key}
