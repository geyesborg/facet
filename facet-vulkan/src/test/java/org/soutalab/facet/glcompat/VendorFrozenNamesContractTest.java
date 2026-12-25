package org.soutalab.facet.glcompat;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Each vendor's match names are a frozen list in declaration order.
 * Order is the contract: AMD's full company names are checked before
 * NVIDIA ("Corporation" contains "ati", so the names must stay
 * specific), and UNKNOWN's empty name matches everything, so it must
 * stay last. A bare array left that order writable by any holder in
 * the package.
 */
class VendorFrozenNamesContractTest {

    @Test
    void namesAreFrozenListsInDeclarationOrder() {
        assertEquals(List.of("amd", "ati technologies", "advanced micro devices"),
                Vendor.AMD.names);
        assertEquals(List.of("intel"), Vendor.INTEL.names);
        assertEquals(List.of("mesa"), Vendor.MESA.names);
        assertEquals(List.of("nvidia"), Vendor.NVIDIA.names);
        assertEquals(List.of(""), Vendor.UNKNOWN.names);
        for (Vendor vendor : Vendor.values()) {
            Object names = vendor.names;
            List<?> frozen = assertInstanceOf(List.class, names);
            assertThrows(UnsupportedOperationException.class, frozen::clear);
            assertThrows(UnsupportedOperationException.class,
                    () -> frozen.remove(0));
        }
    }

    @Test
    void vendorRulingIsUnchanged() {
        assertEquals(Vendor.AMD, vendorOf("ATI Technologies Inc."));
        assertEquals(Vendor.AMD, vendorOf("Advanced Micro Devices, Inc."));
        assertEquals(Vendor.NVIDIA, vendorOf("NVIDIA Corporation"));
        assertEquals(Vendor.INTEL, vendorOf("Intel Corporation"));
        assertEquals(Vendor.MESA, vendorOf("Mesa"));
        assertEquals(Vendor.UNKNOWN, vendorOf("Apple Inc."));
        assertEquals(Vendor.UNKNOWN, vendorOf(""));
    }

    private static Vendor vendorOf(String glVendor) {
        return Vendor.getVendor(glVendor.toLowerCase(Locale.ROOT));
    }
}
