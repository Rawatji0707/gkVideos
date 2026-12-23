package com.gkvideos.map;

import java.util.List;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Tries each locator in order and returns the first place found; a failing locator is skipped. */
public class ChainedLocator implements GeoLocator {

	private static final Logger log = LoggerFactory.getLogger(ChainedLocator.class);

	private final List<GeoLocator> locators;

	public ChainedLocator(List<GeoLocator> locators) {
		this.locators = List.copyOf(locators);
	}

	@Override
	public Optional<GeoPlace> locate(PlaceQuery query) {
		for (GeoLocator locator : locators) {
			try {
				Optional<GeoPlace> place = locator.locate(query);
				if (place.isPresent()) {
					return place;
				}
			}
			catch (RuntimeException ex) {
				log.warn("{} could not locate '{}': {}", locator.getClass().getSimpleName(), query.name(),
						ex.getMessage());
			}
		}
		return Optional.empty();
	}

	/** Wraps a locator so every answer, including "not found", is cached. */
	public static GeoLocator cached(GeoLocator locator, GeoCache cache) {
		return query -> cache.get(query, () -> locator.locate(query));
	}

}
