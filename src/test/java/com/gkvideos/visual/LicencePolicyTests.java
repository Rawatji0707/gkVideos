package com.gkvideos.visual;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

class LicencePolicyTests {

	@Test
	void wikimediaLicencesAreReducedToCodes() {
		assertThat(LicencePolicy.normalize("pd", "Public domain")).isEqualTo("pd");
		assertThat(LicencePolicy.normalize("", "PD-US")).isEqualTo("pd");
		assertThat(LicencePolicy.normalize("cc0", "CC0")).isEqualTo("cc0");
		assertThat(LicencePolicy.normalize("cc-by-sa-4.0", "CC BY-SA 4.0")).isEqualTo("cc-by-sa");
		assertThat(LicencePolicy.normalize("cc-by-2.0", "CC BY 2.0")).isEqualTo("cc-by");
		assertThat(LicencePolicy.normalize("cc-by-nc-sa-2.0", "CC BY-NC-SA 2.0")).isEqualTo("restricted");
		assertThat(LicencePolicy.normalize("cc-by-nd-4.0", "CC BY-ND 4.0")).isEqualTo("restricted");
		assertThat(LicencePolicy.normalize("", "")).isEqualTo("unknown");
		assertThat(LicencePolicy.normalize("", "Fair use")).isEqualTo("restricted");
	}

	@Test
	void onlyAllowedCodesPass() {
		LicencePolicy strict = new LicencePolicy(new VisualProperties(true, List.of("pd", "cc0"), 0));
		assertThat(strict.allowed("pd")).isTrue();
		assertThat(strict.allowed("cc0")).isTrue();
		assertThat(strict.allowed("cc-by")).isFalse();
		assertThat(strict.allowed(null)).isFalse();
		LicencePolicy loose = new LicencePolicy(new VisualProperties(true, List.of("pd", "cc-by", "unknown"), 0));
		assertThat(loose.allowed("cc-by")).isTrue();
		assertThat(loose.allowed("unknown")).isFalse();
	}

}
