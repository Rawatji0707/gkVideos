const LABELS = ['A', 'B', 'C', 'D'];
const RING_LENGTH = 327;

const $ = (id) => document.getElementById(id);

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

function renderQuestion(segment, total, hi) {
	const q = segment.question;
	$('progress').textContent = text(hi, `Question ${segment.number}/${total}`, `प्रश्न ${segment.number}/${total}`);
	$('question-label').textContent = text(hi, `Question ${segment.number}`, `प्रश्न ${segment.number}`);
	$('question').textContent = q.question;
	const list = $('options');
	list.replaceChildren(...q.options.map((option, i) => {
		const item = document.createElement('li');
		const label = document.createElement('span');
		label.className = 'label';
		label.textContent = LABELS[i];
		const value = document.createElement('span');
		value.textContent = option;
		item.append(label, value);
		return item;
	}));
	$('timer').classList.remove('active');
	$('explanation').classList.remove('active');
	showScene('quiz');
}

function runCountdown(segment) {
	const seconds = Math.round(segment.durationMs / 1000);
	const ring = $('ring');
	const value = $('timer-value');
	$('timer').classList.add('active');
	ring.style.transition = 'none';
	ring.style.strokeDashoffset = '0';
	value.textContent = seconds;
	requestAnimationFrame(() => {
		ring.style.transition = `stroke-dashoffset ${segment.durationMs}ms linear`;
		ring.style.strokeDashoffset = String(RING_LENGTH);
	});
	for (let i = 1; i < seconds; i++) {
		setTimeout(() => { value.textContent = seconds - i; }, i * 1000);
	}
}

function revealAnswer(segment, hi) {
	$('timer').classList.remove('active');
	const items = $('options').children;
	for (let i = 0; i < items.length; i++) {
		items[i].classList.add(i === segment.question.answerIndex ? 'correct' : 'dim');
	}
	const explanation = segment.question.explanation;
	const answerLine = text(hi, 'Answer: ', 'सही उत्तर: ') + segment.question.options[segment.question.answerIndex];
	$('explanation').textContent = explanation ? `${answerLine}. ${explanation}` : answerLine;
	$('explanation').classList.add('active');
}

function play(timeline) {
	const hi = timeline.language === 'hi';
	const total = timeline.segments.filter((s) => s.type === 'QUESTION').length;
	const stage = $('stage');
	stage.className = `theme-${timeline.theme}`;
	document.documentElement.lang = hi ? 'hi' : 'en';

	let at = 0;
	for (const segment of timeline.segments) {
		setTimeout(() => {
			switch (segment.type) {
				case 'INTRO':
					$('progress').textContent = '';
					$('intro-title').textContent = segment.text;
					$('intro-sub').textContent = text(hi, total === 1 ? '1 question' : `${total} questions`, `${total} प्रश्न`);
					showScene('intro');
					break;
				case 'QUESTION':
					renderQuestion(segment, total, hi);
					break;
				case 'COUNTDOWN':
					runCountdown(segment);
					break;
				case 'ANSWER':
					revealAnswer(segment, hi);
					break;
				case 'OUTRO':
					$('progress').textContent = '';
					$('outro-title').textContent = segment.text;
					$('outro-sub').textContent = text(hi, 'Like & Subscribe for more', 'और क्विज़ के लिए सब्सक्राइब करें');
					showScene('outro');
					break;
			}
		}, at);
		at += segment.durationMs;
	}
	setTimeout(() => { $('end').textContent = timeline.endMarker; }, at);
}

loadTimeline().then((timeline) => {
	$('start').addEventListener('click', () => {
		$('start').classList.add('hidden');
		$('stage').classList.remove('hidden');
		play(timeline);
	}, { once: true });
}).catch((error) => {
	document.body.style.color = '#f66';
	document.body.textContent = error.message;
});
