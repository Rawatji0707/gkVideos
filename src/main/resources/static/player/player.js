const LABELS = ['A', 'B', 'C', 'D'];
const RING_LENGTH = 327;
const PLUGIN_NAME = /^[a-z0-9-]+$/;
const PLUGIN_PREPARE_MS = 20000;
const MAX_DOTS = 12;
const URGENT_SECONDS = 1;
const CONFETTI_PIECES = 36;
const MIN_QUESTION_PX = 28;
const MIN_FACT_PX = 26;
const MIN_PICTURE_PX = 120;
const MIN_STACKED_PICTURE_PX = 220;
const MAX_PICTURE_PX = 640;
const ZOOM_SCALE = 1.15; // end of the zoom-in keyframes in player.css
const FACT_BOTTOM_CLEAR_PX = 80;
// Matches AnswerCaption.DELAY_MS: the wrong options fold away first (0.3 s, finished before the fact is
// measured), then the fact slides in.
const COLLAPSE_AT_MS = 300;
const FACT_AT_MS = 600;
const HOOK_MS = 3000;
const MIN_HOOK_PX = 26;
const LIKE_AT_MS = 1200;
const LIKE_MS = 2200;
const MIN_LIKE_QUESTIONS = 3;
// Matches TtsService.QUESTION_PAD_MS: silence after the question's voice, before the countdown.
const QUESTION_PAD_MS = 300;
// The voice starts a moment into its audio; weights are in characters.
const READ_LEAD_MS = 120;
const WORD_GAP = 1.5;
const PAUSE_COMMA = 4;
const PAUSE_STOP = 6;
let readingTimers = [];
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
	css.href = `overlays/${name}/${name}.css?v=2`;
	document.head.appendChild(css);
	return new Promise((resolve, reject) => {
		const script = document.createElement('script');
		script.src = `overlays/${name}/${name}.js?v=2`;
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
	timer.classList.remove('done', 'beat', 'counting');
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
	renderQuestionWords(q.question);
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
	list.classList.remove('folded');
	$('quiz').classList.remove('revealed');
	document.querySelector('#quiz .quiz-top').style.height = '';
	$('fact').classList.remove('shown', 'hidden', 'with-picture', 'picture-only');
	$('fact-frame').classList.remove('zooming');
	showScene('quiz');
	fitQuestion();
}

// Each word in its own span, so the words can light up as the voice reads them.
function renderQuestionWords(question) {
	readingTimers.forEach(clearTimeout);
	readingTimers = [];
	const box = $('question');
	box.classList.remove('reading');
	box.replaceChildren(...question.split(/(\s+)/).filter(Boolean).map((part) => {
		if (/^\s+$/.test(part)) {
			return document.createTextNode(part);
		}
		const word = document.createElement('span');
		word.className = 'w';
		word.textContent = part;
		return word;
	}));
}

/*
 * Karaoke-style reading: the word being spoken takes the accent colour and the words already read turn
 * bright. Word times are estimated by spreading the voice over the words by length, with a little extra
 * after commas and full stops, which follows a steady narration closely. Only colours change, so no line
 * rewraps while it plays.
 */
function readQuestion(segment) {
	const box = $('question');
	const words = [...box.querySelectorAll('.w')];
	if (!words.length) {
		return;
	}
	const voiceMs = Math.max(600, segment.durationMs - QUESTION_PAD_MS - READ_LEAD_MS);
	const weights = words.map((w) => {
		const word = w.textContent;
		const pause = /[,;:।]$/.test(word) ? PAUSE_COMMA : /[.!?]$/.test(word) ? PAUSE_STOP : 0;
		return [...word].length + WORD_GAP + pause;
	});
	const sum = weights.reduce((a, b) => a + b, 0);
	box.classList.add('reading');
	let at = READ_LEAD_MS;
	words.forEach((word, i) => {
		readingTimers.push(setTimeout(() => {
			if (i > 0) {
				words[i - 1].classList.replace('now', 'read');
			}
			word.classList.add('now');
		}, at));
		at += (weights[i] / sum) * voiceMs;
	});
	readingTimers.push(setTimeout(() => {
		words.forEach((w) => w.classList.remove('now', 'read'));
		box.classList.remove('reading');
	}, READ_LEAD_MS + voiceMs));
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
	timer.classList.add('counting');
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
	$('timer').classList.remove('counting');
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
	// With an answer map the caption is drawn inside the map card instead.
	const onMap = segment.overlays && segment.overlays.map && overlays.has('map');
	const picture = segment.question.answerPicture;
	if ((segment.text || picture) && !onMap) {
		setTimeout(() => {
			collapseTop();
			$('options').classList.add('folded');
		}, COLLAPSE_AT_MS);
		setTimeout(() => showFact(segment.text, picture, hi, segment.durationMs - FACT_AT_MS), FACT_AT_MS);
	}
}

// Shrinks the title and timer from their measured height to nothing, so the question and answer move up.
function collapseTop() {
	const top = document.querySelector('#quiz .quiz-top');
	top.style.height = `${top.offsetHeight}px`;
	$('quiz').classList.add('revealed');
	void top.offsetHeight;
	top.style.height = '0px';
}

// The opening line covers the title and timer while question 1 is read, so nothing below it moves.
function showHook(hook) {
	const box = $('hook-line');
	const line = $('hook-text');
	box.style.height = `${document.querySelector('#quiz .quiz-top').offsetHeight}px`;
	line.textContent = hook;
	line.style.fontSize = '';
	box.classList.add('shown');
	let size = parseFloat(getComputedStyle(line).fontSize);
	while ((line.scrollHeight > box.clientHeight || line.scrollWidth > box.clientWidth) && size > MIN_HOOK_PX) {
		size -= 2;
		line.style.fontSize = `${size}px`;
	}
	setTimeout(() => box.classList.replace('shown', 'leaving'), HOOK_MS);
	setTimeout(() => box.classList.remove('leaving'), HOOK_MS + 400);
}

// The like banner goes on the middle question's answer, or the next one without a map card over the scene.
function likeQuestion(timeline, total) {
	if (total < MIN_LIKE_QUESTIONS) {
		return 0;
	}
	const middle = Math.ceil(total / 2);
	const answer = timeline.segments.find((s) => s.type === 'ANSWER' && s.number >= middle
		&& !(s.overlays && s.overlays.map && overlays.has('map')));
	return answer ? answer.number : 0;
}

function showLike(segment, hi) {
	const like = $('like');
	like.textContent = text(hi, '\u{1F44D} Like if you love the quiz!', '\u{1F44D} क्विज़ पसंद आया तो लाइक करें!');
	const hideAt = Math.min(LIKE_AT_MS + LIKE_MS, segment.durationMs - 300);
	setTimeout(() => like.classList.add('shown'), LIKE_AT_MS);
	setTimeout(() => like.classList.remove('shown'), hideAt);
}

// The silent "Did you know?" line and/or the approved picture of the answer, under the revealed answer:
// the picture full width with the fact below it, pushing in slowly over zoomMs. The picture grows into the
// room left below the card; when it would not fit the picture gets shorter, then the text smaller, then the picture shorter still, and only then is the
// picture dropped.
function showFact(caption, picture, hi, zoomMs) {
	const fact = $('fact');
	const factText = $('fact-text');
	const frame = $('fact-frame');
	const image = $('fact-picture');
	$('fact-head').textContent = text(hi, '\u{1F4A1} DID YOU KNOW?', '\u{1F4A1} क्या आप जानते हैं?');
	factText.textContent = caption || '';
	factText.style.fontSize = '';
	frame.style.height = '';
	frame.classList.remove('zooming');
	if (picture) {
		image.src = picture.url;
		$('fact-backdrop').src = picture.url;
		frame.style.setProperty('--zoom-ms', `${Math.max(1500, zoomMs)}ms`);
		void frame.offsetWidth;
		frame.classList.add('zooming');
	}
	fact.classList.toggle('with-picture', !!picture && !!caption);
	fact.classList.toggle('picture-only', !!picture && !caption);
	fact.classList.add('shown');
	image.onerror = () => {
		fact.classList.remove('with-picture', 'picture-only');
		fact.classList.toggle('hidden', !caption);
	};
	// Timers can fire late while recording: settle the fold and the collapse so the final layout is measured.
	[...document.querySelectorAll('#options li.wrong, #quiz .quiz-top, #question-label, #question')]
		.forEach((el) => el.getAnimations().forEach((animation) => animation.finish()));
	const scene = $('quiz');
	// offsetTop ignores the card's slide-in transform, which would make scrollHeight look too tall. The
	// bottom of the frame is kept clear for the Shorts / Reels buttons and caption.
	const spare = () => scene.clientHeight - FACT_BOTTOM_CLEAR_PX - (fact.offsetTop + fact.offsetHeight);
	const overflows = () => spare() < 0;
	let height = picture ? frame.clientHeight : 0;
	if (picture && spare() > 0) {
		// Up to the height the picture reaches at the end of its zoom; taller would only add blurred bands.
		const shape = image.naturalWidth
			? ZOOM_SCALE * frame.clientWidth * image.naturalHeight / image.naturalWidth : MAX_PICTURE_PX;
		height = Math.round(Math.min(height + spare(), Math.max(height, Math.min(MAX_PICTURE_PX, shape))));
		frame.style.height = `${height}px`;
	}
	const shrinkPicture = (min) => {
		while (picture && overflows() && height > min) {
			height -= 20;
			frame.style.height = `${height}px`;
		}
	};
	const shrinkText = () => {
		let size = parseFloat(getComputedStyle(factText).fontSize);
		while (caption && overflows() && size > MIN_FACT_PX) {
			size -= 2;
			factText.style.fontSize = `${size}px`;
		}
	};
	shrinkPicture(caption ? MIN_STACKED_PICTURE_PX : MIN_PICTURE_PX);
	shrinkText();
	shrinkPicture(MIN_PICTURE_PX);
	if (overflows() && picture && caption) {
		fact.classList.remove('with-picture');
		factText.style.fontSize = '';
		shrinkText();
	}
	if (overflows() && picture && !caption) {
		fact.classList.remove('picture-only');
		fact.classList.add('hidden');
	}
}

// Approved answer pictures are loaded before recording starts so they appear instantly.
function preloadAnswerPictures(timeline) {
	const urls = [...new Set(timeline.segments.map((s) => s.question && s.question.answerPicture
		&& s.question.answerPicture.url).filter(Boolean))];
	if (!urls.length) {
		return Promise.resolve();
	}
	const loads = urls.map((url) => new Promise((resolve, reject) => {
		const img = new Image();
		img.onload = resolve;
		img.onerror = () => reject(new Error(`Could not load ${url}`));
		img.src = url;
	}));
	return withTimeout(Promise.allSettled(loads), PLUGIN_PREPARE_MS, 'Answer pictures')
		.then((results) => results.filter((r) => r.status === 'rejected').forEach((r) => console.warn(r.reason)))
		.catch((error) => console.warn(error));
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
	const likeAt = likeQuestion(timeline, total);

	let at = 0;
	for (const segment of timeline.segments) {
		setTimeout(() => {
			applyOverlays(segment.overlays || {}, { segment, timeline, hi, root: $('overlays'), slot: $('media') });
			switch (segment.type) {
				case 'QUESTION':
					renderQuestion(segment, total, seconds, teaser, hi);
					readQuestion(segment);
					if (segment.number === 1 && timeline.hook) {
						showHook(timeline.hook);
					}
					break;
				case 'COUNTDOWN':
					runCountdown(segment);
					break;
				case 'ANSWER':
					revealAnswer(segment, total, hi);
					if (segment.number === likeAt) {
						showLike(segment, hi);
					}
					break;
				case 'OUTRO':
					$('progress').textContent = '';
					$('outro-title').textContent = segment.text;
					$('outro-hook').textContent = text(hi, 'Comment your score and challenge a friend! \u{1F447}',
						'अपना स्कोर कमेंट करें और दोस्त को चैलेंज करें! \u{1F447}');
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

// The channel badge is optional: without player/logo.png the countdown has no glow and the end card keeps its "?".
function loadChannelLogo() {
	const logos = [...document.querySelectorAll('.channel-logo')];
	return Promise.all(logos.map((img) => img.decode().catch(() => img.classList.add('missing'))));
}

const ready = loadTimeline().then(async (timeline) => {
	await preparePlugins(timeline);
	await preloadAnswerPictures(timeline);
	await loadChannelLogo();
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
