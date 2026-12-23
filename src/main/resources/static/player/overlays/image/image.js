/*
 * Image overlay: shows a question picture in the quiz's media slot with its credit line.
 * Images are loaded during prepare() so they appear instantly in the recording.
 */
(() => {
	const loaded = new Map();
	let current = null;

	function preload(url) {
		if (!loaded.has(url)) {
			loaded.set(url, new Promise((resolve, reject) => {
				const img = new Image();
				img.onload = () => resolve(img);
				img.onerror = () => reject(new Error(`Could not load ${url}`));
				img.src = url;
			}));
		}
		return loaded.get(url);
	}

	function media(timeline) {
		return timeline.segments
			.map((s) => s.overlays && s.overlays.media)
			.filter((m) => m && m.plugin === 'image');
	}

	GkPlayer.registerOverlay('image', {
		async prepare(timeline) {
			const results = await Promise.allSettled(media(timeline).map((m) => preload(m.scene.url)));
			results.filter((r) => r.status === 'rejected').forEach((r) => console.warn(r.reason));
		},

		show(value, context) {
			if (current) current.remove();
			const root = document.createElement('div');
			root.className = 'image-media';
			const backdrop = document.createElement('div');
			backdrop.className = 'image-backdrop';
			backdrop.style.backgroundImage = `url("${value.scene.url}")`;
			const img = document.createElement('img');
			img.className = 'image-picture';
			img.src = value.scene.url;
			img.alt = '';
			const credit = document.createElement('div');
			credit.className = 'image-credit';
			credit.textContent = value.attribution || '';
			root.append(backdrop, img, credit);
			context.slot.append(root);
			current = root;
		},

		hide() {
			if (current) current.remove();
			current = null;
		}
	});
})();
