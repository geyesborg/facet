package org.soutalab.facet.glcompat;
/*
 * Converted natively into facet from Angelica's GLSM (GTNewHorizons).
 * Original: com.gtnewhorizons.angelica.glsm (Angelica, LGPL-3.0).
 * License: LGPL-3.0 (with Mesa MIT pockets where the original file notes them).
 * See THIRD_PARTY_NOTICES.md. The supplier backend SPI (RenderBackend /
 * BackendManager) was NOT carried over; execution bottoms out on facet's
 * own DirectGlVulkanSink through DirectGlExecutor.
 */


import java.util.List;

/// Matches
public enum Vendor {
    // Real AMD drivers do not report "AMD" as GL_VENDOR: the Windows
    // driver reports "ATI Technologies Inc." (older) or "Advanced Micro
    // Devices, Inc." (newer), neither of which contains "amd", so
    // vendorIsAMD() never fired on actual AMD hardware and the AMD
    // blend-state workaround in BooleanState was dead. Match the full
    // company names, not bare "ati" - "Corporation" contains "ati", so a
    // bare substring would file NVIDIA Corporation as AMD (AMD is
    // checked first).
    AMD("amd", "ati technologies", "advanced micro devices"),
    INTEL("intel"),
    MESA("mesa"),
    NVIDIA("nvidia"),
    UNKNOWN("");

    // Frozen: match order is the contract (AMD's full company names are
    // checked before NVIDIA, UNKNOWN's "" matches everything last), and a
    // bare array left that order writable by any holder in the package.
    final List<String> names;

    Vendor(String... names) {
        this.names = List.of(names);
    }

    public static Vendor getVendor(String vendorString) {
        for (var v : values()) {
            for (var name : v.names) {
                if (vendorString.contains(name)) return v;
            }
        }

        // Shouldn't be needed as "" matches everything, but sanity checks good.
        return UNKNOWN;
    }
}
