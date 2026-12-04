/*
 * Derived from Iris / Angelica shader pack interpreter (LGPL-3.0).
 * Adapted natively for Facet Vulkan 1.3 (no GLSM / Minecraft I18n dependency).
 */
package org.soutalab.facet.shader.features;

import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;

public enum FeatureFlags {
    // Not engine-supported (Complementary audit INT-06): publishing this flag
    // sends every pack down its hardware-sampler branch. The spellings
    // themselves (shadowtex0HW / shadowtex1HW) do resolve - the binding-name
    // seats map them onto the shadow depth targets (ledger R-208), so a pack
    // that uses them anyway no longer loses its shadows to the 1x1 fallback.
    // Publication is still a separate step: re-enable only with a leg that
    // verifies the packs' HW branch end to end, since the original defect
    // was advertising ahead of the supply.
    SEPARATE_HARDWARE_SAMPLERS(false, caps -> true),
    PER_BUFFER_BLENDING(true, PackCompilerCapabilities::supportsBufferBlending),
    COMPUTE_SHADERS(true, PackCompilerCapabilities::supportsCompute),
    ENTITY_TRANSLUCENT(true, caps -> true),
    // Engine-supported: at_midBlock is supplied to terrain programs from the
    // mid-block column (per-corner block-centre offsets + block light emission,
    // hunt bundle L-I / C4-04). vaEmission belongs to the entity path, not this
    // flag's terrain contract.
    BLOCK_EMISSION_ATTRIBUTE(true, caps -> true),
    CUSTOM_IMAGES(true, PackCompilerCapabilities::supportsImageLoadStore),
    SSBO(true, PackCompilerCapabilities::supportsSSBO),
    HIGHER_SHADOWCOLOR(true, caps -> true),
    // Not engine-supported (INT-06): tessellation sources are held by
    // ProgramSource but no compile path consumes them, whatever the hardware
    // reports. Re-enable only with the tessellation pipeline.
    TESSELLATION_SHADERS(false, PackCompilerCapabilities::supportsTesselation),
    // Engine-supported: the reversed-culling execution form is the unified
    // shadow culling pass's safe-zone OR bypass (TerrainCullStage.shadowSectionVisible) -
    // sections within the pack's voxelDistance of the player bypass both
    // frustum tests and are never culled, the unified culling is retained
    // outside it - wired with the shadow.culling consumption
    // (PACK-TOGGLES-WIRE-FIX-2026-12-01). The INT-06 hold this
    // flag sat under named exactly this missing form.
    REVERSED_CULLING(true, caps -> true),
    CAN_DISABLE_WEATHER(true, caps -> true),
    UNKNOWN(false, caps -> false);

    private final boolean engineSupported;
    private final Predicate<PackCompilerCapabilities> hardwareRequirement;

    FeatureFlags(boolean engineSupported, Predicate<PackCompilerCapabilities> hardwareRequirement) {
        this.engineSupported = engineSupported;
        this.hardwareRequirement = hardwareRequirement;
    }

    public static String getInvalidStatus(List<FeatureFlags> invalidFeatureFlags) {
        return getInvalidStatus(invalidFeatureFlags, PackCompilerCapabilities.active());
    }

    public static String getInvalidStatus(List<FeatureFlags> invalidFeatureFlags, PackCompilerCapabilities caps) {
        boolean unsupportedHardware = false;
        boolean unsupportedEngine = false;
        for (FeatureFlags flag : invalidFeatureFlags) {
            unsupportedEngine |= !flag.engineSupported;
            unsupportedHardware |= !flag.hardwareRequirement.test(caps);
        }

        if (unsupportedEngine) {
            if (unsupportedHardware) {
                return "Unsupported by Facet shader engine and hardware";
            }
            return "Unsupported by Facet shader engine";
        } else if (unsupportedHardware) {
            return "Unsupported by Vulkan device hardware";
        } else {
            return null;
        }
    }

    public String getHumanReadableName() {
        String lower = name().replace('_', ' ').toLowerCase(Locale.ROOT);
        StringBuilder out = new StringBuilder(lower.length());
        boolean cap = true;
        for (int i = 0; i < lower.length(); i++) {
            char c = lower.charAt(i);
            if (c == ' ') {
                cap = true;
                out.append(c);
            } else if (cap) {
                out.append(Character.toUpperCase(c));
                cap = false;
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }

    public boolean isUsable() {
        return isUsable(PackCompilerCapabilities.active());
    }

    public boolean isUsable(PackCompilerCapabilities caps) {
        return engineSupported && hardwareRequirement.test(caps);
    }

    public static boolean isInvalid(String name) {
        return isInvalid(name, PackCompilerCapabilities.active());
    }

    public static boolean isInvalid(String name, PackCompilerCapabilities caps) {
        FeatureFlags flag = getValue(name);
        return flag == UNKNOWN || !flag.isUsable(caps);
    }

    public static FeatureFlags getValue(String value) {
        if (value == null) {
            return UNKNOWN;
        }
        if (value.equalsIgnoreCase("TESSELATION_SHADERS")) {
            value = "TESSELLATION_SHADERS";
        }
        try {
            return FeatureFlags.valueOf(value.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return UNKNOWN;
        }
    }
}
