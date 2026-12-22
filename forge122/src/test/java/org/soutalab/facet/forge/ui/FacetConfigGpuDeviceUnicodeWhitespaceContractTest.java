package org.soutalab.facet.forge.ui;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Config whitespace is ASCII: a Unicode-whitespace/FS-GS-RS-US-only
 * {@code presentation.gpuDevice} is a literal (non-matching) device
 * name, not a blank one. Only an ASCII-blank value defaults to
 * {@code auto}; {@code String.isBlank} also reads the Unicode/control
 * forms as blank, so such a name was silently rewritten to
 * {@code auto} (which an NBSP-only name already was not).
 * {@code EarlyGpuDevicePreference} already reads this same field
 * with an ASCII-blank gate.
 */
class FacetConfigGpuDeviceUnicodeWhitespaceContractTest {

    private static String sanitized(String gpuDevice) {
        FacetConfig config = new FacetConfig();
        config.presentation.gpuDevice = gpuDevice;
        FacetConfig.sanitizeValues(config);
        return config.presentation.gpuDevice;
    }

    @Test
    void unicodeWhitespaceOnlyGpuDeviceIsLiteralNotBlank() {
        assertEquals("\u2003", sanitized("\u2003"));
        assertEquals("\u001c", sanitized("\u001c"));
        assertEquals("\u001f", sanitized("\u001f"));
        assertEquals("\u00a0", sanitized("\u00a0"));
        assertEquals("\u2003auto", sanitized("\u2003auto"));
    }

    @Test
    void asciiBlankAndCanonicalGpuDevicesAreUnchanged() {
        assertEquals("auto", sanitized("auto"));
        assertEquals("RTX 4080", sanitized("RTX 4080"));
        assertEquals("auto", sanitized(""));
        assertEquals("auto", sanitized("  \t\u000b\f"));
        assertEquals("auto", sanitized(null));
    }
}
