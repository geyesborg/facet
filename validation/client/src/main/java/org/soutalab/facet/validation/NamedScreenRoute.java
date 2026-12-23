package org.soutalab.facet.validation;

/**
 * Pure classification of a named-screen request into the route that opens it.
 * <p>
 * Most named screens are vanilla classes the fixture constructs directly. The Xaero WorldMap
 * screen is not: its jar is a leg-instance mod, not a validation dependency, so that route is
 * reflective (see {@code ValidationClient.facet$openXaeroMap}) and must still be reachable when
 * the mod is absent, in which case the reflective attempt fails by name rather than the fixture
 * failing to load. This extraction carries no Minecraft or Xaero type, so the classification
 * itself can be exercised device-free.
 */
final class NamedScreenRoute {

    private NamedScreenRoute() {
    }

    /** {@return whether the request names the Xaero WorldMap screen}. */
    static boolean isXaeroMap(String request) {
        return request != null && "xaeromap".equalsIgnoreCase(request);
    }

    /** {@return "xaeromap" for the reflective Xaero route, "direct" for every other request}. */
    static String routeKind(String request) {
        return isXaeroMap(request) ? "xaeromap" : "direct";
    }
}
