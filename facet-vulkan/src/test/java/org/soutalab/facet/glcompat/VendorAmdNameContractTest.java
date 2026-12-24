package org.soutalab.facet.glcompat;

import org.junit.jupiter.api.Test;

import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Real AMD drivers do not report "AMD" as GL_VENDOR: the Windows driver
 * reports "ATI Technologies Inc." (older) or "Advanced Micro Devices,
 * Inc." (newer), and neither contains "amd", so {@code vendorIsAMD()}
 * never fired on actual AMD hardware and the AMD blend-state workaround
 * in BooleanState was dead. The full company names match instead; bare
 * "ati" must not, because "Corporation" contains "ati" and AMD is
 * checked before NVIDIA. Inputs are lowercased with Locale.ROOT the way
 * the GLStateManager caller does.
 */
class VendorAmdNameContractTest {

    private static Vendor vendorOf(String glVendor) {
        return Vendor.getVendor(glVendor.toLowerCase(Locale.ROOT));
    }

    @Test
    void atiTechnologiesReportsAsAmd() {
        assertEquals(Vendor.AMD, vendorOf("ATI Technologies Inc."));
    }

    @Test
    void advancedMicroDevicesReportsAsAmd() {
        assertEquals(Vendor.AMD, vendorOf("Advanced Micro Devices, Inc."));
        assertEquals(Vendor.AMD, vendorOf("AMD"));
    }

    @Test
    void neighboursAreUnchanged() {
        // "Corporation" contains "ati": the AMD names must stay specific
        // enough that this still files as NVIDIA, not AMD.
        assertEquals(Vendor.NVIDIA, vendorOf("NVIDIA Corporation"));
        assertEquals(Vendor.INTEL, vendorOf("Intel Corporation"));
        assertEquals(Vendor.MESA, vendorOf("Mesa"));
        assertEquals(Vendor.UNKNOWN, vendorOf("Apple Inc."));
        assertEquals(Vendor.UNKNOWN, vendorOf(""));
    }
}
