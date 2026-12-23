const LABELS = ['A', 'B', 'C', 'D'];
const RING_LENGTH = 327;
const PLUGIN_NAME = /^[a-z0-9-]+$/;
const PLUGIN_PREPARE_MS = 20000;
const MAX_DOTS = 12;
const URGENT_SECONDS = 1;
const CONFETTI_PIECES = 36;
const MIN_QUESTION_PX = 28;
const CONFETTI_COLOURS = ['#ffd166', '#06d6a0', '#4fd1ff', '#ff6b6b', '#f5a3ff', '#ffffff'];

const $ = (id) => document.getElementById(id);

/*
 * Overlay plugins live in overlays/<name>/<name>.js and call GkPlayer.registerOverlay with
 * { prepare(timeline), show(data, context), hide(context) }. The timeline lists the plugins a
 * video needs. Each segment's "overlays" maps a key to data; the plugin is data.plugin or the key
 * itself. An overlay stays up while consecutive segments carry the same data, and is hidden when
 * it changes or disappears. A plugin that fails to load or prepare is dropped.
 */
const overlays = new Map();
const active = new Map();
window.GkPlayer = {
	registerOverlay(name, plugin) {
		overlays.set(name, plugin);
	}
};

function loadPlugin(name) {
	if (!PLUGIN_NAME.test(name)) {
		return Promise.reject(new Error(`Invalid plugin name ${name}`));
	}
	const css = document.createElement('link');
	css.rel = 'stylesheet';
	css.href = `overlays/${name}/${name}.css`;
	document.head.appendChild(css);
	return new Promise((resolve, reject) => {
		const script = document.createElement('script');
		script.src = `overlays/${name}/${name}.js`;
		script.onload = resolve;
		script.onerror = () => reject(new Error(`Could not load plugin ${name}`));
		document.head.appendChild(script);
	});
}

function withTimeout(promise, ms, what) {
	return Promise.race([promise, new Promise((_, reject) => setTimeout(() => reject(new Error(`${what} timed out`)), ms))]);
}

async function preparePlugins(timeline) {
	for (const name of timeline.plugins || []) {
		try {
			await loadPlugin(name);
			const plugin = overlays.get(name);
			if (plugin && plugin.prepare) {
				await withTimeout(Promise.resolve(plugin.prepare(timeline)), PLUGIN_PREPARE_MS, `Plugin ${name}`);
			}
		} catch (error) {
			console.warn(error);
			overlays.delete(name);
		}
	}
}

function pluginFor(key, data) {
	return overlays.get(data && data.plugin ? data.plugin : key);
}

function safely(action) {
	try {
		action();
	} catch (error) {
		console.warn(error);
	}
}

function applyOverlays(next, context) {
	for (const [key, entry] of [...active]) {
		if (!(key in next) || JSON.stringify(next[key]) !== entry.json) {
			active.delete(key);
			if (entry.plugin.hide) safely(() => entry.plugin.hide({ ...context, key }));
		}
	}
	for (const [key, data] of Object.entries(next)) {
		const plugin = pluginFor(key, data);
		if (!plugin || active.has(key)) {
			continue;
		}
		active.set(key, { plugin, json: JSON.stringify(data) });
		safely(() => plugin.show(data, { ...context, key }));
	}
}

async function loadTimeline() {
	const jobId = new URLSearchParams(location.search).get('job');
	const response = await fetch(`/api/jobs/${encodeURIComponent(jobId)}/timeline`);
	if (!response.ok) {
		throw new Error(`Timeline not available (${response.status})`);
	}
	return response.json();
}

function text(hi, english, hindi) {
	return hi ? hindi : english;
}

function showScene(id) {
	for (const scene of document.querySelectorAll('.scene')) {
		scene.classList.toggle('active', scene.id === id);
	}
}

// Restarts a CSS animation class on an element that may already carry it.
function replay(element, className) {
	element.classList.remove(className);
	void element.offsetWidth;
	element.classList.add(className);
}

// One dot per question: done, current or still to come. Long quizzes fall back to text.
function renderProgress(current, total, answered, hi) {
	const progress = $('progress');
	if (total > MAX_DOTS) {
		progress.textContent = current ? text(hi, `Question ${current}/${total}`, `प्रश्न ${current}/${total}`) : '';
		return;
	}
	progress.replaceChildren(...Array.from({ length: total }, (_, i) => {
		const dot = document.createElement('span');
		dot.className = 'dot';
		if (i + 1 < current || (i + 1 === current && answered)) dot.classList.add('done');
		else if (i + 1 === current) dot.classList.add('current');
		return dot;
	}));
}

// The teaser is only shown when the last question really is hard.
function teaserFor(timeline, total, hi) {
	const questions = timeline.segments.filter((s) => s.type === 'QUESTION');
	const lastHard = total > 1 && questions[questions.length - 1].question.difficulty === 'hard';
	return lastHard ? text(hi, 'Last question is the hardest \u{1F525}', 'आखिरी प्रश्न सबसे कठिन है \u{1F525}') : '';
}

// Full, calm ring while the question is read; the countdown starts once the voice ends.
function idleTimer(seconds) {
	const timer = $('timer');
	const ring = $('ring');
	timer.classList.remove('done', 'beat');
	timer.dataset.level = 'calm';
	ring.style.transition = 'none';
	ring.style.strokeDashoffset = '0';
	$('timer-value').textContent = seconds;
}

function renderQuestion(segment, total, seconds, teaser, hi) {
	const q = segment.question;
	renderProgress(segment.number, total, false, hi);
	$('teaser').textContent = segment.number === 1 ? teaser : '';
	idleTimer(seconds);
	const final = total > 1 && segment.number === total;
	$('question-label').textContent = final ? text(hi, 'FINAL QUESTION \u{1F525}', 'अंतिम प्रश्न \u{1F525}')
		: text(hi, `Question ${segment.number}`, `प्रश्न ${segment.number}`);
	$('question-label').classList.toggle('final', final);
	$('question').textContent = q.question;
	const list = $('options');
	list.replaceChildren(...q.options.map((option, i) => {
		const item = document.createElement('li');
		item.style.setProperty('--i', i);
		const label = document.createElement('span');
		label.className = 'label';
		label.textContent = LABELS[i];
		const value = document.createElement('span');
		value.textContent = option;
		item.append(label, value);
		return item;
	}));
	showScene('quiz');
	fitQuestion();
}

// Long questions shrink until the options fit inside the frame.
function fitQuestion() {
	const scene = $('quiz');
	const question = $('question');
	question.style.fontSize = '';
	let size = parseFloat(getComputedStyle(question).fontSize);
	while (scene.scrollHeight > scene.clientHeight && size > MIN_QUESTION_PX) {
		size -= 2;
		question.style.fontSize = `${size}px`;
	}
}

function runCountdown(segment) {
	const seconds = Math.round(segment.durationMs / 1000);
	const timer = $('timer');
	const ring = $('ring');
	const value = $('timer-value');
	const show = (left) => {
		value.textContent = left;
		timer.dataset.level = left > seconds * 0.6 ? 'calm' : left > URGENT_SECONDS ? 'warn' : 'urgent';
		$('stage').classList.toggle('urgent', left <= URGENT_SECONDS);
		replay(timer, 'beat');
	};
	timer.classList.remove('done');
	ring.style.transition = 'none';
	ring.style.strokeDashoffset = '0';
	show(seconds);
	requestAnimationFrame(() => {
		ring.style.transition = `stroke-dashoffset ${segment.durationMs}ms linear, stroke 0.4s ease`;
		ring.style.strokeDashoffset = String(RING_LENGTH);
	});
	for (let i = 1; i < seconds; i++) {
		setTimeout(() => show(seconds - i), i * 1000);
	}
}

function burstConfetti() {
	const box = $('confetti');
	box.replaceChildren(...Array.from({ length: CONFETTI_PIECES }, (_, i) => {
		const piece = document.createElement('span');
		const angle = (Math.PI * 2 * i) / CONFETTI_PIECES + Math.random() * 0.4;
		const reach = 220 + Math.random() * 260;
		piece.style.setProperty('--dx', `${Math.cos(angle) * reach}px`);
		piece.style.setProperty('--dy', `${Math.sin(angle) * reach - 160}px`);
		piece.style.setProperty('--spin', `${Math.round(Math.random() * 720 - 360)}deg`);
		piece.style.background = CONFETTI_COLOURS[i % CONFETTI_COLOURS.length];
		piece.style.animationDelay = `${Math.random() * 120}ms`;
		return piece;
	}));
	setTimeout(() => box.replaceChildren(), 2200);
}

function revealAnswer(segment, total, hi) {
	$('timer').classList.add('done');
	$('timer-value').textContent = '0';
	$('stage').classList.remove('urgent');
	renderProgress(segment.number, total, true, hi);
	const items = $('options').children;
	for (let i = 0; i < items.length; i++) {
		if (i === segment.question.answerIndex) {
			items[i].classList.add('correct');
			items[i].querySelector('.label').textContent = '\u2713';
		} else {
			items[i].classList.add('wrong');
		}
	}
	burstConfetti();
}

function play(timeline) {
	const hi = timeline.language === 'hi';
	const total = timeline.segments.filter((s) => s.type === 'QUESTION').length;
	const countdown = timeline.segments.find((s) => s.type === 'COUNTDOWN');
	const seconds = countdown ? Math.round(countdown.durationMs / 1000) : 0;
	const teaser = teaserFor(timeline, total, hi);
	$('quiz-title').textContent = timeline.title;
	const stage = $('stage');
	stage.className = `theme-${timeline.theme}`;
	document.documentElement.lang = hi ? 'hi' : 'en';

	let at = 0;
	for (const segment of timeline.segments) {
		setTimeout(() => {
			applyOverlays(segment.overlays || {}, { segment, timeline, hi, root: $('overlays'), slot: $('media') });
			switch (segment.type) {
				case 'QUESTION':
					renderQuestion(segment, total, seconds, teaser, hi);
					break;
				case 'COUNTDOWN':
					runCountdown(segment);
					break;
				case 'ANSWER':
					revealAnswer(segment, total, hi);
					break;
				case 'OUTRO':
					$('progress').textContent = '';
					$('outro-title').textContent = segment.text;
					$('outro-hook').textContent = text(hi, `Comment your score /${total} \u{1F447}`,
						`अपना स्कोर /${total} कमेंट करें \u{1F447}`);
					showScene('outro');
					break;
			}
		}, at);
		at += segment.durationMs;
	}
	setTimeout(() => {
		applyOverlays({}, { timeline, hi, root: $('overlays'), slot: $('media') });
		$('end').textContent = timeline.endMarker;
	}, at);
}

const ready = loadTimeline().then(async (timeline) => {
	await preparePlugins(timeline);
	return timeline;
});

// Listen immediately; the recording stays black until the timeline and plugins are ready.
$('start').addEventListener('click', () => {
	ready.then((timeline) => {
		$('start').classList.add('hidden');
		$('stage').classList.remove('hidden');
		play(timeline);
	});
}, { once: true });

ready.catch((error) => {
	document.body.style.color = '#f66';
	document.body.textContent = error.message;
});
