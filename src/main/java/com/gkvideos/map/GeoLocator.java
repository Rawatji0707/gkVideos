package com.gkvideos.map;

import java.util.Optional;

public interface GeoLocator {

	Optional<GeoPlace> locate(PlaceQuery query);

}
