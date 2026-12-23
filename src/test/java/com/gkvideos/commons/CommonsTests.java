package com.gkvideos.commons;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.gkvideos.visual.LicencePolicy;
import com.gkvideos.visual.VisualProperties;
import com.gkvideos.visual.VisualRequest;

class CommonsTests {

	@TempDir
	Path temp;

	private final LicencePolicy strict = new LicencePolicy(new VisualProperties(true, List.of("pd", "cc0"), 0));

	@Test
	void parsesImageInfoInSearchOrderWithLicences() throws IOException {
		List<CommonsFile> files = CommonsClient.parse(fixture(), true);

		assertThat(files).extracting(CommonsFile::title)
			.containsExactly("File:Taj Mahal 1900.jpg", "File:Taj Mahal sunset.jpg", "File:Agra Fort.jpg");
		CommonsFile old = files.get(0);
		assertThat(old.licence()).isEqualTo("pd");
		assertThat(old.thumbUrl()).isEqualTo("https://upload.wikimedia.org/thumb/taj-1900-800.jpg");
		assertThat(old.width()).isEqualTo(800);
		assertThat(old.artist()).isEqualTo("Unknown author");
		assertThat(files.get(1).licence()).isEqualTo("cc-by-sa");
		assertThat(files.get(1).artist()).isEqualTo("Someone");
		assertThat(files.get(2).nonFree()).isTrue();
	}

	@Test
	void onlyFreeRealPicturesAreAccepted() throws IOException {
		CommonsImageProvider provider = new CommonsImageProvider(null, null, strict, 300);
		List<CommonsFile> files = CommonsClient.parse(fixture(), true);

		assertThat(provider.rejection(files.get(0))).isNull();
		assertThat(provider.rejection(files.get(1))).contains("not allowed");
		assertThat(provider.rejection(files.get(2))).contains("non-free");
		CommonsFile pdf = new CommonsFile("File:x.pdf", "https://upload.wikimedia.org/x.png", 800, 600,
				"application/pdf", "pd", "Public domain", "A", false, "");
		assertThat(provider.rejection(pdf)).contains("not a picture");
		CommonsFile tiny = new CommonsFile("File:x.jpg", "https://upload.wikimedia.org/x.jpg", 120, 90,
				"image/jpeg", "pd", "Public domain", "A", false, "");
		assertThat(provider.rejection(tiny)).contains("too small");
	}

	@Test
	void mapsAreLeftToTheMapTool() {
		CommonsImageProvider provider = new CommonsImageProvider(null, null, strict, 300);
		assertThat(provider.resolve(new VisualRequest("Map of Brunei", "context", null, null, null, false))).isEmpty();
	}

	@Test
	void searchResultsMustNameTheSubject() throws IOException {
		List<CommonsFile> files = CommonsClient.parse(fixture(), true);
		assertThat(CommonsImageProvider.relevant(files, "Taj Mahal")).extracting(CommonsFile::title)
			.containsExactly("File:Taj Mahal 1900.jpg", "File:Taj Mahal sunset.jpg");
	}

	@Test
	void attributionNamesAuthorAndLicenceButNotTheSubject() throws IOException {
		CommonsFile file = CommonsClient.parse(fixture(), true).get(0);
		assertThat(CommonsImageProvider.attribution(file))
			.isEqualTo("Image: Unknown author · Public domain · Wikimedia Commons")
			.doesNotContain("Taj");
	}

	@Test
	void downloaderChecksHostAndFileType() {
		ImageDownloader downloader = new ImageDownloader(temp, "test", 1000, Set.of("upload.wikimedia.org"));
		assertThatThrownBy(() -> downloader.download("https://example.com/a.jpg")).hasMessageContaining("not allowed");
		assertThatThrownBy(() -> downloader.download("http://upload.wikimedia.org/a.jpg"))
			.hasMessageContaining("not allowed");
		assertThat(ImageDownloader.imageType(new byte[] { (byte) 0xff, (byte) 0xd8, (byte) 0xff, 0 })).isEqualTo("jpg");
		assertThat(ImageDownloader.imageType(new byte[] { (byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10 })).isEqualTo("png");
		assertThat(ImageDownloader.imageType("<svg onload=alert(1)>".getBytes(StandardCharsets.UTF_8))).isNull();
		assertThat(ImageDownloader.CACHED_NAME.matcher("a".repeat(64) + ".jpg").matches()).isTrue();
		assertThat(ImageDownloader.CACHED_NAME.matcher("../../secret.jpg").matches()).isFalse();
	}

	private static String fixture() throws IOException {
		try (InputStream in = CommonsTests.class.getClassLoader().getResourceAsStream("commons/imageinfo.json")) {
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
	}

}
