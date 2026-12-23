package com.gkvideos.visual;

import java.util.Optional;

import com.gkvideos.video.Visual;

/**
 * A picture tool. Implementations live in their own optional modules; the core only lists
 * their {@link #capability()} to the model and calls {@link #resolve} with what it chose.
 */
public interface VisualProvider {

	/** Short name the model uses to pick this tool, for example "map". */
	String id();

	/** One or two sentences telling the model what this tool can show and which fields it needs. */
	String capability();

	/** Produces the picture, or empty when this tool cannot show the subject. */
	Optional<Visual> resolve(VisualRequest request);

}
