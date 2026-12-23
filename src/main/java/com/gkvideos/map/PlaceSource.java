package com.gkvideos.map;

import java.util.List;
import java.util.Map;

import com.gkvideos.video.GkQuestion;
import com.gkvideos.video.VideoRequest;

/** Decides which questions deserve a map and names the place for each, keyed by question number. */
public interface PlaceSource {

	Map<Integer, PlaceQuery> places(VideoRequest request, List<GkQuestion> questions);

}
