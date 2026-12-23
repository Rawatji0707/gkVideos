package com.gkvideos.video;

/**
 * The picture shown with a question. The model names the tool ({@code provider}), what the
 * picture shows ({@code subject}) and its {@code role}; {@code resolved} is filled in by code
 * once the tool has produced a picture that passed every check.
 */
public record QuestionVisual(String provider, String subject, String role, String kind, String country,
		Visual resolved) {

	/** The question asks what the picture shows, so the subject is the answer. */
	public static final String IDENTIFY = "identify";

	/** The picture shows something named in the question and must not give the answer away. */
	public static final String CONTEXT = "context";

	public boolean identify() {
		return IDENTIFY.equals(role);
	}

	public QuestionVisual withRole(String newRole) {
		return new QuestionVisual(provider, subject, newRole, kind, country, resolved);
	}

	public QuestionVisual withResolved(Visual visual) {
		return new QuestionVisual(provider, subject, role, kind, country, visual);
	}

}
