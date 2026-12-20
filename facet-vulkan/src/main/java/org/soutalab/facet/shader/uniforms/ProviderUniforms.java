/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 * Pure Java frame-state snapshot supplying built-in shader pack uniforms with zero GLSM or
 * Minecraft class dependencies inside :facet-vulkan.
 */
package org.soutalab.facet.shader.uniforms;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The provider-prefixed harvested uniforms that are inert by design on
 * MC 1.12.2: packs written for Iris spell uniforms whose supply belongs to a
 * rendering mod that does not exist here — Distant Horizons ({@code dh*}:
 * {@code dhFarPlane}, {@code dhProjection}, {@code dhRenderDistance}...),
 * Colorwheel/Flywheel ({@code clrwl_*}: Create's shader companion) and Voxy
 * ({@code vx*}: {@code vxProj}, {@code vxRenderDistance}...). Without the
 * provider there is no second render pass and no sensible value, so these
 * members correctly keep the zero writer — the pack's provider-gated
 * effects stay off, exactly as they behave on a host without the mod. The
 * pack compile reports them separately from the generic unsupplied list so
 * the names surface as "inert by design, provider absent" instead of
 * reading as an accidental gap.
 */
public final class ProviderUniforms {

    private ProviderUniforms() {
    }

    /**
     * The rendering provider a harvested uniform name belongs to, or
     * {@code null} when the name is not provider-prefixed. Matching is
     * case-sensitive on the prefix: {@code dh*} names are camelCase
     * ({@code dhFarPlane}), {@code clrwl_*}/{@code vx*} carry their own
     * prefixes.
     */
    public static String providerOf(String name) {
        if (name.length() >= 3 && name.charAt(0) == 'd' && name.charAt(1) == 'h'
                && (name.charAt(2) == '_' || Character.isUpperCase(name.charAt(2)))) {
            return "DistantHorizons";
        }
        if (name.startsWith("clrwl_") || name.startsWith("clrwl")) {
            return "Colorwheel";
        }
        if (name.length() >= 3 && name.charAt(0) == 'v' && name.charAt(1) == 'x'
                && (name.charAt(2) == '_' || Character.isUpperCase(name.charAt(2)))) {
            return "Voxy";
        }
        return null;
    }

    /**
     * Groups unsupplied member names by provider, in harvest order.
     * Non-provider names are not included in the result.
     */
    public static Map<String, List<String>> groupByProvider(List<String> unsuppliedNames) {
        Map<String, List<String>> grouped = new LinkedHashMap<>();
        for (String name : unsuppliedNames) {
            String provider = providerOf(name);
            if (provider != null) {
                grouped.computeIfAbsent(provider, k -> new ArrayList<>()).add(name);
            }
        }
        return grouped;
    }
}
