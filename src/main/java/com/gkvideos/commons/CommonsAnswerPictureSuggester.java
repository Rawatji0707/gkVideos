package com.gkvideos.commons;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.gkvideos.video.AnswerPicture;
import com.gkvideos.video.AnswerPictureSuggester;
import com.gkvideos.video.GkQuestion;
import com.gkvideos.video.VideoRequest;
import com.gkvideos.video.Visual;
import com.gkvideos.visual.LicencePolicy;
import com.gkvideos.visual.VisualProvider;
import com.gkvideos.visual.VisualRequest;

/**
 * Finds a free picture of each answer, searching Wikimedia Commons for the answer's name. Only files
 * whose licence the {@link LicencePolicy} allows are suggested (by default public domain and CC0, which
 * need no credit); the licence is checked again here on top of the provider's own check. Questions that
 * already show a picture get none, and answers that cannot be pictured (numbers, "none of these") are skipped.
 * Nothing is shown unless the user keeps the picture in review.
 */
public class CommonsAnswerPictureSuggester implements AnswerPictureSuggester {

	private static final Logger log = LoggerFactory.getLogger(CommonsAnswerPictureSuggester.class);

	private static final Set<String> GENERIC = Set.of("all of the above", "none of the above", "none of these",
			"all of these", "both of these", "both a and b", "neither", "yes", "no", "true", "false", "all", "none",
			"उपरोक्त सभी", "इनमें से कोई नहीं", "इनमें से कोई नहीं।", "सभी", "कोई नहीं", "दोनों");

	private final VisualProvider provider;

	private final LicencePolicy licences;

	public CommonsAnswerPictureSuggester(VisualProvider provider, LicencePolicy licences) {
		this.provider = provider;
		this.licences = licences;
	}

	@Override
	public Map<Integer, AnswerPicture> suggest(VideoRequest request, List<GkQuestion> questions) {
		Map<Integer, AnswerPicture> result = new LinkedHashMap<>();
		if (VideoRequest.VISUALS_OFF.equals(request.visuals())) {
			return result;
		}
		for (int i = 0; i < questions.size(); i++) {
			GkQuestion question = questions.get(i);
			if (question.hasPicture() || !pictureWorthy(question.answer())) {
				continue;
			}
			for (String subject : subjects(question, request.hindi())) {
				Optional<AnswerPicture> found = find(subject, question, request.hindi());
				if (found.isPresent()) {
					result.put(i, found.get());
					break;
				}
			}
		}
		return result;
	}

	private Optional<AnswerPicture> find(String subject, GkQuestion question, boolean hindi) {
		try {
			Optional<Visual> visual = provider
				.resolve(new VisualRequest(subject, "context", null, null, question, hindi));
			if (visual.isEmpty()) {
				return Optional.empty();
			}
			Visual picture = visual.get();
			if (!licences.allowed(picture.licence()) || !(picture.data() instanceof ImageScene scene)) {
				log.info("Answer picture for '{}' skipped: licence {} is not allowed", subject, picture.licence());
				return Optional.empty();
			}
			log.info("Answer picture for '{}': {} ({})", subject, scene.url(), picture.licence());
			return Optional.of(new AnswerPicture(subject, scene.url(), picture.licence(), picture.attribution()));
		}
		catch (RuntimeException ex) {
			log.warn("Answer picture search for '{}' failed: {}", subject, ex.getMessage());
			return Optional.empty();
		}
	}

	/**
	 * The names to search, best first: the answer, then its main part before a comma or bracket
	 * ("Kailasa Temple, Ellora" -> "Kailasa Temple"). A Hindi answer is searched after the English place
	 * name when the question has an answer map, because Commons is searched in English.
	 */
	static List<String> subjects(GkQuestion question, boolean hindi) {
		Set<String> names = new LinkedHashSet<>();
		if (hindi && question.answerMap() != null && question.answerMap().name() != null) {
			names.add(question.answerMap().name().strip());
		}
		String answer = question.answer().strip();
		names.add(answer);
		String main = answer.replaceAll("\\s*[(\\[].*$", "").replaceAll("\\s*,.*$", "").strip();
		if (!main.isEmpty()) {
			names.add(main);
		}
		return new ArrayList<>(names);
	}

	/** True when the answer is a thing, place or person a picture could show: no digits, not "none of these". */
	static boolean pictureWorthy(String answer) {
		String text = answer == null ? "" : answer.strip();
		long letters = text.chars().filter(Character::isLetter).count();
		boolean digits = text.chars().anyMatch(Character::isDigit);
		return letters >= 3 && !digits && !GENERIC.contains(text.toLowerCase(Locale.ROOT).replaceAll("[.!]+$", ""));
	}

}
