package com.gkvideos.video;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PictureUploadsTests {

	@TempDir
	Path dir;

	@Test
	void refusesAnythingButAPicture() {
		PictureUploads uploads = new PictureUploads(dir, "ffmpeg");

		assertThatThrownBy(() -> uploads.store(new byte[0])).hasMessageContaining("empty");
		assertThatThrownBy(() -> uploads.store("<html>not a picture</html>".getBytes()))
			.hasMessageContaining("JPEG, PNG, GIF or WebP");
		assertThatThrownBy(() -> uploads.store(new byte[(int) PictureUploads.MAX_BYTES + 1]))
			.hasMessageContaining("larger than");
	}

	@Test
	void storesAShrunkJpegNamedByItsContent() throws Exception {
		assumeTrue(ffmpegAvailable(), "ffmpeg is not installed");
		BufferedImage image = new BufferedImage(2000, 1500, BufferedImage.TYPE_INT_RGB);
		var g = image.createGraphics();
		g.setColor(Color.ORANGE);
		g.fillRect(0, 0, 2000, 1500);
		g.dispose();
		ByteArrayOutputStream png = new ByteArrayOutputStream();
		ImageIO.write(image, "png", png);
		PictureUploads uploads = new PictureUploads(dir, "ffmpeg");

		String name = uploads.store(png.toByteArray());

		assertThat(name).matches(PictureUploads.NAME);
		assertThat(uploads.store(png.toByteArray())).isEqualTo(name);
		BufferedImage stored = ImageIO.read(dir.resolve(name).toFile());
		assertThat(stored.getWidth()).isEqualTo(PictureUploads.MAX_WIDTH);
		assertThat(stored.getHeight()).isEqualTo(810);
		try (var files = Files.list(dir)) {
			assertThat(files.map(f -> f.getFileName().toString())).containsExactly(name);
		}
	}

	private static boolean ffmpegAvailable() {
		try {
			ProcessRunner.run(List.of("ffmpeg", "-version"), Duration.ofSeconds(20));
			return true;
		}
		catch (RuntimeException ex) {
			return false;
		}
	}

}
