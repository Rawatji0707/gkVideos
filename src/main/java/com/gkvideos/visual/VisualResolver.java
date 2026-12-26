package com.gkvideos.visual;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.gkvideos.video.GkQuestion;
import com.gkvideos.video.QuestionVisual;
import com.gkvideos.video.VideoRequest;
import com.gkvideos.video.Visual;

/**
 * Tells the question writer which picture tools exist and checks every picture it asks for:
 * the tool exists, the subject really belongs to the question, the picture does not give the
 * answer away, and the tool produced an image with an allowed licence.
 */
@Component
public class VisualResolver {

	private static final Logger log = LoggerFactory.getLogger(VisualResolver.class);

	private static final Set<String> FILLER = Set.of("the", "and", "of", "in", "at", "on", "for", "with", "from",
			"map", "flag", "photo", "picture", "image", "view");

	private static final List<String> HINDI_PICTURE_CUES = List.of("दिखाया गया", "दिखाई गई", "दिखाए गए",
			"चित्र में", "इस चित्र", "तस्वीर", "मानचित्र पर", "नक्शे पर", "नक़्शे पर", "हाइलाइट", "पहचानिए", "पहचानें",
			"पहचानो", "इस झंडे", "यह झंडा", "इस स्मारक", "यह स्मारक");

	private final Map<String, VisualProvider> providers = new LinkedHashMap<>();

	private final VisualProperties props;

	private final LicencePolicy licences;

	@Autowired
	public VisualResolver(ObjectProvider<VisualProvider> providers, VisualProperties props, LicencePolicy licences) {
		this(providers.orderedStream().toList(), props, licences);
	}

	public VisualResolver(List<VisualProvider> providers, VisualProperties props, LicencePolicy licences) {
		providers.forEach(p -> this.providers.putIfAbsent(p.id().toLowerCase(Locale.ROOT), p));
		this.props = props;
		this.licences = licences;
		if (props.enabled()) {
			log.info("Picture tools: {} (licences allowed: {})", this.providers.keySet(), licences.allowedLicences());
		}
	}

	public boolean active(VideoRequest request) {
		return props.enabled() && !providers.isEmpty() && !VideoRequest.VISUALS_OFF.equals(request.visuals());
	}

	/** The picture part of the question-writing instructions; empty when pictures are off. */
	public String promptRules(VideoRequest request) {
		if (!active(request)) {
			return "";
		}
		StringBuilder text = new StringBuilder("""
				PICTURES: a question may show one picture made by one of these tools:
				""");
		providers.values().forEach(p -> text.append("- ").append(p.id()).append(": ").append(p.capability()).append('\n'));
		text.append("""
				Add a picture only when it helps: places, maps, flags, landmarks, monuments, animals, plants.
				A question whose answer is a date, number or person can still show a context picture of the
				place or thing it asks about. Leave visual null when nothing in the question can be pictured.
				Show the most specific thing the question names: the monument itself, not the city it is in.
				visual fields: provider (a tool name above), subject (the English name of what the picture
				shows), role, kind (for map: country, state, river or city) and country (English name, if any).
				- role "identify": the question asks what the picture shows, for example "Which country is
				  highlighted on the map?" (map, subject "Brazil") or "Which country's flag is this?"
				  (subject "Flag of Japan", correct answer "Japan"). subject is the correct answer, and the
				  question text must not name it. Such questions need no SOURCES because the picture shows
				  the answer, so they suit topics like flags, maps and monuments.
				- A picture of the correct answer is always role "identify", never "context".
				- Use "identify" only when the question text itself asks what is shown, highlighted or
				  pictured. An ordinary question like "Which Indian state has the largest area?" must never
				  show the correct answer (no map of Rajasthan): use a context picture or visual null.
				- role "context": the picture shows something named in the question and never the answer,
				  for example "What is the capital of Assam?" with subject "Assam".
				""");
		if (VideoRequest.VISUALS_ON.equals(request.visuals())) {
			text.append("The user asked for pictures: give every question a picture if at all possible.\n");
		}
		else {
			text.append("Most questions need no picture: leave visual null for self-contained text questions,"
					+ " and use role \"identify\" only when the question asks what is shown or highlighted.\n");
		}
		return text.toString();
	}

	/**
	 * Returns the question with its picture resolved, the question without a picture when an
	 * optional (context) picture fails, or a problem when a picture the question needs fails.
	 */
	public Resolution resolve(GkQuestion question, VideoRequest request) {
		QuestionVisual visual = question.visual();
		if (visual == null) {
			return Resolution.ok(question);
		}
		if (!active(request)) {
			return Resolution.ok(question.withVisual(null));
		}
		if (showsUnnamedAnswer(visual, question, request.hindi())) {
			visual = visual.withRole(QuestionVisual.IDENTIFY);
		}
		String checkProblem = check(visual, question, request.hindi());
		String problem = checkProblem;
		if (problem == null) {
			VisualProvider provider = providers.get(visual.provider().strip().toLowerCase(Locale.ROOT));
			Optional<Visual> made;
			try {
				made = provider.resolve(new VisualRequest(visual.subject().strip(), visual.role(), visual.kind(),
						visual.country(), question, request.hindi()));
			}
			catch (RuntimeException ex) {
				log.warn("Picture tool {} failed for '{}': {}", provider.id(), visual.subject(), ex.getMessage());
				made = Optional.empty();
			}
			if (made.isPresent() && licences.allowed(made.get().licence())) {
				log.info("Picture for \"{}\": {} '{}' ({}, licence {})", question.question(), provider.id(),
						visual.subject(), visual.role(), made.get().licence());
				return Resolution.ok(question.withVisual(visual.withResolved(made.get())),
						"Picture from " + provider.id() + ": " + visual.subject() + " (" + visual.role() + ", licence "
								+ made.get().licence() + ")");
			}
			problem = made.isPresent() ? "the picture of \"" + visual.subject() + "\" is not free to use"
					: "the " + provider.id() + " tool has no picture of \"" + visual.subject() + "\"";
		}
		// Only a question that asks about its picture needs it; any other question stays, without the picture.
		boolean required = visual.identify() && refersToPicture(question.question(), request.hindi());
		if (required) {
			log.info("Question \"{}\" dropped: {}", question.question(), problem);
			return Resolution.rejected("\"" + question.question() + "\": " + problem);
		}
		log.info("Picture for \"{}\" skipped: {}", question.question(), problem);
		return Resolution.ok(question.withVisual(null), "Picture skipped: " + problem);
	}

	/** True when the question wording cannot make sense without seeing the picture. */
	static boolean refersToPicture(String questionText, boolean hindi) {
		String lower = " " + normalize(questionText) + " ";
		if (hindi) {
			// Hindi words take suffixes (दिखाया, दिखाई), so these match anywhere.
			return HINDI_PICTURE_CUES.stream().anyMatch(lower::contains);
		}
		for (String cue : List.of("shown", "pictured", "highlighted", "identify", "this flag", "this map",
				"this monument", "this image", "this picture", "this photo", "on the map", "in the picture",
				"in the image", "flag is this", "is this flag", "monument is this", "place is this")) {
			if (lower.contains(" " + cue + " ")) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Small models often call a picture of the answer "context". That is only an identify picture when the
	 * question asks what is shown; on any other question it would reveal the answer, so check() removes it.
	 */
	private static boolean showsUnnamedAnswer(QuestionVisual visual, GkQuestion question, boolean hindi) {
		if (hindi || visual.identify() || visual.subject() == null || !refersToPicture(question.question(), false)) {
			return false;
		}
		String answer = normalize(question.answer());
		return overlaps(normalize(visual.subject()), answer) && !padded(question.question()).contains(" " + answer + " ");
	}

	private String check(QuestionVisual visual, GkQuestion question, boolean hindi) {
		if (visual.provider() == null || !providers.containsKey(visual.provider().strip().toLowerCase(Locale.ROOT))) {
			return "picture tool \"" + visual.provider() + "\" does not exist; use one of " + providers.keySet();
		}
		if (visual.subject() == null || visual.subject().isBlank()) {
			return "the picture has no subject";
		}
		if (!QuestionVisual.IDENTIFY.equals(visual.role()) && !QuestionVisual.CONTEXT.equals(visual.role())) {
			return "picture role must be identify or context";
		}
		if (visual.identify() && !refersToPicture(question.question(), hindi)) {
			return "the picture shows the answer but the question does not ask what is shown";
		}
		if (hindi) {
			// Hindi text cannot be compared with the English subject; the tools still check that it exists.
			return null;
		}
		String subject = normalize(visual.subject());
		String answer = normalize(question.answer());
		boolean namesAnswer = overlaps(subject, answer);
		if (visual.identify()) {
			if (!namesAnswer) {
				return "an identify picture must show the correct answer \"" + question.answer() + "\", not \""
						+ visual.subject() + "\"";
			}
			if (padded(question.question()).contains(" " + answer + " ")) {
				return "the question names its own answer";
			}
			return null;
		}
		if (namesAnswer) {
			return "the picture of \"" + visual.subject() + "\" would give the answer away";
		}
		if (!mentioned(subject, padded(question.question() + " " + question.explanation()))) {
			return "a context picture must show something named in the question";
		}
		return null;
	}

	/** True when the text names the subject or at least half of its words ("Taj Mahal, Agra"). */
	private static boolean mentioned(String subject, String paddedText) {
		if (paddedText.contains(" " + subject + " ")) {
			return true;
		}
		List<String> words = Arrays.stream(subject.split(" ")).filter(w -> w.length() > 2 && !FILLER.contains(w))
			.toList();
		long found = words.stream().filter(w -> paddedText.contains(" " + w + " ")).count();
		return !words.isEmpty() && found * 2 >= words.size();
	}

	private static boolean overlaps(String a, String b) {
		return !a.isEmpty() && !b.isEmpty() && (padded(a).contains(" " + b + " ") || padded(b).contains(" " + a + " "));
	}

	private static String padded(String text) {
		return " " + normalize(text) + " ";
	}

	static String normalize(String text) {
		return text == null ? "" : text.toLowerCase(Locale.ROOT).replaceAll("[\\s\\p{Punct}।]+", " ").strip();
	}

	public List<String> providerIds() {
		return List.copyOf(providers.keySet());
	}

	/** {@code note} says what happened to a suggested picture, for the job's progress messages. */
	public record Resolution(GkQuestion question, String problem, String note) {

		static Resolution ok(GkQuestion question) {
			return new Resolution(question, null, null);
		}

		static Resolution ok(GkQuestion question, String note) {
			return new Resolution(question, null, note);
		}

		static Resolution rejected(String problem) {
			return new Resolution(null, problem, "Question dropped, its picture failed: " + problem);
		}

		public boolean accepted() {
			return problem == null;
		}

	}

}
