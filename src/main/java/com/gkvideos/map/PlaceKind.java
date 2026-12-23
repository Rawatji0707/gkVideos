package com.gkvideos.map;

import java.util.Locale;

public enum PlaceKind {

	COUNTRY, STATE, CITY, RIVER, LANDMARK, ANY;

	static PlaceKind parse(String value) {
		if (value == null) {
			return null;
		}
		return switch (value.strip().toLowerCase(Locale.ROOT)) {
			case "country" -> COUNTRY;
			case "state", "province", "region" -> STATE;
			case "city", "capital", "town" -> CITY;
			case "river" -> RIVER;
			case "landmark", "monument", "place", "mountain", "lake" -> LANDMARK;
			default -> null;
		};
	}

}
