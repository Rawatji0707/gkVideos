package com.gkvideos.map;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.gkvideos.video.GkQuestion;
import com.gkvideos.video.QuestionVisual;
import com.gkvideos.video.Visual;
import com.gkvideos.visual.VisualRequest;

class MapVisualProviderTests {

	private final MapDataService data = MapFixtures.loaded();

	private final MapVisualProvider provider = new MapVisualProvider(data, new LocalGazetteer(data));

	private final GkQuestion question = new GkQuestion("Which Indian state is highlighted on the map?",
			List.of("Goa", "Kerala", "Assam", "Sikkim"), 1, "");

	@Test
	void identifyPicturesHaveNoNameAndShowTheNeighbourhood() {
		Visual visual = provider.resolve(new VisualRequest("Kerala", QuestionVisual.IDENTIFY, "state", "India", question,
				false)).orElseThrow();
		MapScene scene = (MapScene) visual.data();
		assertThat(visual.plugin()).isEqualTo("map");
		assertThat(visual.licence()).isEqualTo("pd");
		assertThat(scene.labelled()).isFalse();
		assertThat(scene.label()).isEmpty();
		assertThat(scene.type()).isEqualTo(MapScene.REGION);
		assertThat(scene.view()[2] - scene.view()[0]).isGreaterThan(2.6 * 2);
	}

	@Test
	void contextPicturesKeepTheName() {
		Visual visual = provider.resolve(new VisualRequest("Kerala", QuestionVisual.CONTEXT, "state", "India", question,
				false)).orElseThrow();
		assertThat(((MapScene) visual.data()).label()).isEqualTo("Kerala");
	}

	@Test
	void unknownPlacesAndLandmarksGiveNoPicture() {
		assertThat(provider.resolve(new VisualRequest("Atlantis", QuestionVisual.IDENTIFY, "country", null, question,
				false))).isEmpty();
		assertThat(provider.resolve(new VisualRequest("Taj Mahal", QuestionVisual.IDENTIFY, "landmark", "India",
				question, false))).isEmpty();
	}

}
