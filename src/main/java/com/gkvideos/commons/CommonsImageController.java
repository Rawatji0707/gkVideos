package com.gkvideos.commons;

import java.nio.file.Files;
import java.nio.file.Path;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Serves downloaded pictures to the player page; only cache file names are accepted. */
@RestController
@ConditionalOnProperty(prefix = "gk.commons", name = "enabled", havingValue = "true")
public class CommonsImageController {

	private final ImageDownloader downloader;

	public CommonsImageController(ImageDownloader downloader) {
		this.downloader = downloader;
	}

	@GetMapping("/api/visual/images/{name}")
	public ResponseEntity<Resource> image(@PathVariable String name) {
		if (!ImageDownloader.CACHED_NAME.matcher(name).matches()) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid image name");
		}
		Path file = downloader.dir().resolve(name);
		if (!Files.isRegularFile(file)) {
			throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown image");
		}
		MediaType type = switch (name.substring(name.lastIndexOf('.') + 1)) {
			case "png" -> MediaType.IMAGE_PNG;
			case "gif" -> MediaType.IMAGE_GIF;
			case "webp" -> MediaType.parseMediaType("image/webp");
			default -> MediaType.IMAGE_JPEG;
		};
		return ResponseEntity.ok().contentType(type).body(new FileSystemResource(file));
	}

}
