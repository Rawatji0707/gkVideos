package com.gkvideos.map;

import java.util.ArrayList;
import java.util.List;

/** A place the model named for a question; coordinates are always looked up by code. */
public record PlaceQuery(PlaceKind kind, String name, List<String> altNames, String country) {

	public PlaceQuery {
		altNames = altNames == null ? List.of() : List.copyOf(altNames);
	}

	/** The name, its alternatives and any known alias, without duplicates. */
	public List<String> allNames() {
		List<String> names = new ArrayList<>();
		names.add(name);
		names.addAll(altNames);
		for (String n : List.copyOf(names)) {
			String alias = GeoNames.alias(n);
			if (alias != null) {
				names.add(alias);
			}
		}
		return names.stream().filter(n -> n != null && !n.isBlank()).distinct().toList();
	}

}
