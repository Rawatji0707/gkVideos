/*
 * Map overlay. Under the "map" key it shows the answer card: after the reveal a card zooms in on
 * the place with the region filled, the river traced or the city pinned. Under the "media" key it
 * draws the question picture into the quiz's media slot. All data is fetched during prepare() so
 * nothing waits on the network while the video is being recorded.
 */
(() => {
	const CARD = { width: 624, height: 700 };
	const SLOT = { width: 624, height: 330 };
	const PAD = 18;
	const data = new Map();
	const shown = new Map();

	function loadScript(src) {
		return new Promise((resolve, reject) => {
			const script = document.createElement('script');
			script.src = src;
			script.onload = resolve;
			script.onerror = () => reject(new Error(`Could not load ${src}`));
			document.head.appendChild(script);
		});
	}

	function fetchJson(url) {
		if (!data.has(url)) {
			data.set(url, fetch(url).then((response) => {
				if (!response.ok) {
					throw new Error(`${url} returned ${response.status}`);
				}
				return response.json();
			}));
		}
		return data.get(url);
	}

	// d3 treats a ring wound the "wrong" way as the whole globe minus the shape; flip those.
	function rewind(geometry) {
		if (!geometry) {
			return geometry;
		}
		const fix = (rings) => (d3.geoArea({ type: 'Polygon', coordinates: rings }) > 2 * Math.PI
			? rings.map((ring) => ring.slice().reverse()) : rings);
		if (geometry.type === 'Polygon') {
			return { type: 'Polygon', coordinates: fix(geometry.coordinates) };
		}
		if (geometry.type === 'MultiPolygon') {
			return { type: 'MultiPolygon', coordinates: geometry.coordinates.map(fix) };
		}
		return geometry;
	}

	function scenes(timeline) {
		const all = [];
		for (const segment of timeline.segments) {
			const overlays = segment.overlays || {};
			if (overlays.map) all.push(overlays.map);
			if (overlays.media && overlays.media.plugin === 'map') all.push(overlays.media.scene);
		}
		return all;
	}

	function svgEl(name, attrs = {}) {
		const el = document.createElementNS('http://www.w3.org/2000/svg', name);
		for (const [key, value] of Object.entries(attrs)) {
			el.setAttribute(key, value);
		}
		return el;
	}

	async function drawMap(scene, size) {
		const [w, s, e, n] = scene.view;
		const projection = d3.geoMercator().fitExtent([[PAD, PAD], [size.width - PAD, size.height - PAD]],
			{ type: 'MultiPoint', coordinates: [[w, s], [e, n], [w, n], [e, s]] });
		const path = d3.geoPath(projection);

		const svg = svgEl('svg', { viewBox: `0 0 ${size.width} ${size.height}`, class: 'map-svg' });
		const zoom = svgEl('g', { class: 'map-zoom' });
		svg.append(zoom);
		zoom.append(svgEl('rect', { x: -size.width, y: -size.height, width: size.width * 3, height: size.height * 3, class: 'map-sea' }));

		const countries = await fetchJson(scene.countriesUrl).catch(() => ({ features: [] }));
		for (const feature of countries.features) {
			const d = path(rewind(feature.geometry));
			if (d) {
				zoom.append(svgEl('path', { d, class: feature.id === scene.focusCountry ? 'map-land focus' : 'map-land' }));
			}
		}

		if (scene.featureUrl) {
			const feature = await fetchJson(scene.featureUrl);
			const d = path(rewind(feature.geometry));
			if (d) {
				const shape = svgEl('path', { d, class: scene.type === 'line' ? 'map-river' : 'map-region' });
				zoom.append(shape);
				if (scene.type === 'line') {
					requestAnimationFrame(() => {
						const length = shape.getTotalLength();
						shape.style.strokeDasharray = `${length}`;
						shape.style.strokeDashoffset = `${length}`;
						requestAnimationFrame(() => { shape.style.strokeDashoffset = '0'; });
					});
				}
			}
		}

		const [x, y] = projection([scene.lon, scene.lat]);
		if (scene.type === 'marker') {
			zoom.append(svgEl('circle', { cx: x, cy: y, r: 22, class: 'map-pulse' }));
			zoom.append(svgEl('circle', { cx: x, cy: y, r: 11, class: 'map-pin' }));
		}
		if (scene.labelled !== false && scene.label) {
			const labelY = scene.type === 'marker' ? y - 34 : y;
			const label = svgEl('text', {
				x: Math.min(Math.max(x, 120), size.width - 120),
				y: Math.min(Math.max(labelY, 50), size.height - 30),
				class: 'map-label'
			});
			label.textContent = scene.label;
			zoom.append(label);
		}
		return svg;
	}

	async function answerCard(scene, segment, hi) {
		const root = document.createElement('div');
		root.className = 'map-card';
		const title = document.createElement('div');
		title.className = 'map-title';
		title.textContent = `${hi ? 'सही उत्तर' : 'Answer'}: ${segment.question.options[segment.question.answerIndex]}`;
		const frame = document.createElement('div');
		frame.className = 'map-frame';
		frame.append(await drawMap(scene, CARD));
		const credit = document.createElement('div');
		credit.className = 'map-credit';
		credit.textContent = scene.attribution;
		root.append(title, frame);
		if (segment.text) {
			const note = document.createElement('div');
			note.className = 'map-note';
			note.textContent = `\u{1F4A1} ${segment.text}`;
			root.append(note);
		}
		root.append(credit);
		return root;
	}

	async function mediaPicture(media) {
		const root = document.createElement('div');
		root.className = 'map-media';
		root.append(await drawMap(media.scene, SLOT));
		const credit = document.createElement('div');
		credit.className = 'map-media-credit';
		credit.textContent = media.attribution || media.scene.attribution;
		root.append(credit);
		return root;
	}

	function remove(key) {
		const entry = shown.get(key);
		if (!entry) {
			return;
		}
		shown.delete(key);
		clearTimeout(entry.pending);
		if (entry.el) {
			const old = entry.el;
			old.classList.add('leaving');
			setTimeout(() => old.remove(), key === 'media' ? 0 : 400);
		}
	}

	GkPlayer.registerOverlay('map', {
		async prepare(timeline) {
			if (!window.d3) {
				await loadScript('vendor/d3.min.js');
			}
			const urls = scenes(timeline).flatMap((scene) => [scene.countriesUrl, scene.featureUrl]).filter(Boolean);
			const results = await Promise.allSettled(urls.map(fetchJson));
			results.filter((r) => r.status === 'rejected').forEach((r) => console.warn(r.reason));
		},

		show(value, context) {
			const key = context.key;
			remove(key);
			const entry = {};
			shown.set(key, entry);
			if (key === 'media') {
				mediaPicture(value).then((el) => {
					if (shown.get(key) !== entry) return;
					entry.el = el;
					context.slot.append(el);
				}).catch((error) => console.warn(error));
				return;
			}
			const built = answerCard(value, context.segment, context.hi);
			entry.pending = setTimeout(() => {
				built.then((el) => {
					if (shown.get(key) !== entry) return;
					entry.el = el;
					context.root.append(el);
				}).catch((error) => console.warn(error));
			}, value.delayMs || 0);
		},

		hide(context) {
			remove(context.key);
		}
	});
})();
