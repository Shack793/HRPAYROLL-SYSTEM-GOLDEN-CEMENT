package com.pms.finance.fleet.internal;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Where routes and place names come from ({@code finance.maps.*}). The defaults are OpenStreetMap's public services: road
 * routes from the OSRM router and place search from Nominatim, both for light use only. Point them at a paid or
 * self-hosted service for heavier use. An empty address turns that service off: routes are then drawn as straight
 * lines between the points chosen on the map, and place search finds only the saved places.
 */
@ConfigurationProperties("finance.maps")
public record MapsProperties(
        @DefaultValue("https://router.project-osrm.org") String routingUrl,
        @DefaultValue("https://nominatim.openstreetmap.org") String geocodingUrl,
        @DefaultValue("GoldenCementSmartProSys/1.0 (company fleet routes)") String userAgent,
        @DefaultValue("gh") String countryCodes) {
}
