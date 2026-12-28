package io.github.chiyomeow.chiyogram.integrations.maps;

import android.location.Location;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Applies WGS-84 to GCJ-02 coordinate offset correction for Google Maps while avoiding
 * double-transforming coordinates already adjusted in recent location callbacks.
 */
public final class LocationTransformHelper {

    private static final Set<GeodeticTransform.Coordinates> RECENT =
            Collections.synchronizedSet(Collections.newSetFromMap(new Cache<>()));

    private LocationTransformHelper() {
    }

    public static void transform(Location location) {
        if (location == null) {
            return;
        }
        final double latitude = location.getLatitude();
        final double longitude = location.getLongitude();

        GeodeticTransform.Coordinates current = new GeodeticTransform.Coordinates(latitude, longitude);
        if (RECENT.contains(current)) {
            return;
        }

        final GeodeticTransform.Coordinates trans = GeodeticTransform.transform(latitude, longitude);
        location.setLatitude(trans.latitude());
        location.setLongitude(trans.longitude());

        RECENT.add(trans);
    }

    public static class Cache<K, V> extends LinkedHashMap<K, V> {

        private static final int KMaxEntries = 128;
        private static final long serialVersionUID = 1L;

        @Override
        protected boolean removeEldestEntry(final Map.Entry<K, V> eldest) {
            return (size() > KMaxEntries);
        }
    }
}
