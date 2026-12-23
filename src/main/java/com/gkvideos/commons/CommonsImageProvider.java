package com.gkvideos.commons;

import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.gkvideos.video.Visual;
import com.gkvideos.visual.LicencePolicy;
import com.gkvideos.visual.VisualProvider;
import com.gkvideos.visual.VisualRequest;

/**
 * Pictures from Wikimedia Commons. Candidates are tried in order: a file named exactly like the
 * subject (flags), the subject's Wikipedia article picture, then a Commons search. A file is used
 * only when Commons reports a licence that the {@link LicencePolicy} allows.
 */
public class CommonsImageProvider implements VisualProvider {

	private static final Logger log = LoggerFactory.getLogger(CommonsImageProvider.class);

	private static final Pattern MAP_SUBJECT = Pattern.compile("(?i)\\bmaps?\\b");

	private static final List<String> IMAGE_TYPES = List.of("image/jpeg", "image/png", "image/svg+xml", "image/gif",
			"image/webp", "image/tiff");

	private final CommonsClient client;

	private final ImageDownloader downloader;

	private final LicencePolicy licences;

	private final int minWidth;

	public CommonsImageProvider(CommonsClient client, ImageDownloader downloader, LicencePolicy licences,
			int minWidth) {
		this.client = client;
		this.downloader = downloader;
		this.licences = licences;
		this.minWidth = minWidth;
	}

	@Override
	public String id() {
		return "commons";
	}

	@Override
	public String capability() {
		return "a free photo or drawing from Wikimedia Commons of a named landmark, monument, building, animal,"
				+ " plant, object or national flag (subject \"Flag of India\"). Not for maps of places.";
	}

	@Override
	public Optional<Visual> resolve(VisualRequest request) {
		String subject = request.subject();
		if (MAP_SUBJECT.matcher(subject).find()) {
			log.info("Commons skipped '{}': maps of places come from the map tool", subject);
			return Optional.empty();
		}
		List<Supplier<List<CommonsFile>>> sources = List.of(() -> client.exactFiles(subject),
				() -> client.articleImage(subject), () -> relevant(client.search(subject), subject));
		for (Supplier<List<CommonsFile>> source : sources) {
			for (CommonsFile file : source.get()) {
				String rejected = rejection(file);
				if (rejected != null) {
					log.info("Commons file '{}' skipped: {}", file.title(), rejected);
					continue;
				}
				try {
					String name = downloader.download(file.thumbUrl());
					log.info("Commons picture for '{}': {} ({})", subject, file.title(), file.licenceName());
					return Optional.of(new Visual("image",
							new ImageScene("/api/visual/images/" + name, file.width(), file.height()), file.licence(),
							attribution(file)));
				}
				catch (IOException ex) {
					log.info("Commons file '{}' could not be downloaded: {}", file.title(), ex.getMessage());
				}
				catch (InterruptedException ex) {
					Thread.currentThread().interrupt();
					return Optional.empty();
				}
			}
		}
		return Optional.empty();
	}

	String rejection(CommonsFile file) {
		if (file.nonFree()) {
			return "marked non-free";
		}
		if (!licences.allowed(file.licence())) {
			return "licence " + file.licenceName() + " (" + file.licence() + ") is not allowed";
		}
		if (!IMAGE_TYPES.contains(file.mime())) {
			return "not a picture (" + file.mime() + ")";
		}
		if (!"image/svg+xml".equals(file.mime()) && file.width() < minWidth) {
			return "too small";
		}
		if (file.thumbUrl() == null || file.thumbUrl().isBlank()) {
			return "no image URL";
		}
		return null;
	}

	/** Search results must name every main word of the subject in their title. */
	static List<CommonsFile> relevant(List<CommonsFile> files, String subject) {
		List<String> words = Arrays.stream(normalize(subject).split(" ")).filter(w -> w.length() >= 3).toList();
		return files.stream().filter(f -> {
			String title = " " + normalize(f.title()) + " ";
			return words.stream().allMatch(w -> title.contains(" " + w + " "));
		}).toList();
	}

	static String attribution(CommonsFile file) {
		String author = file.artist() == null || file.artist().isBlank() ? "Unknown author" : file.artist();
		return "Image: " + author + " · " + file.licenceName() + " · Wikimedia Commons";
	}

	private static String normalize(String text) {
		return text.toLowerCase(Locale.ROOT).replaceFirst("^file:", "").replaceAll("\\.(svg|png|jpe?g|gif|webp|tiff?)$", "")
			.replaceAll("[\\s\\p{Punct}]+", " ").strip();
	}

}
