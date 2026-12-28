package org.soutalab.facet.shader.shaderpack.option;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.shaderpack.include.AbsolutePackPath;

/**
 * Canonicalising a numeric profile value built a BigDecimal for the
 * value and one for every allowed spelling, per profile entry, just
 * to compare numeric equality. An ASCII decimal token is now scanned
 * in place (first/last significant digit plus that digit's decimal
 * weight) and compared against each allowed spelling scanned the
 * same way. A token the scan does not rule on -- BigDecimal also
 * reads non-ASCII decimal digits, and refuses a scale outside int
 * range -- keeps the BigDecimal reading whole.
 */
class ProfileNumericSpellingScanContractTest {

    private static OptionSet options(String name, String bracket, String defaultValue) {
        OptionSet.Builder builder = OptionSet.builder();
        OptionLocation location = new OptionLocation(
                AbsolutePackPath.fromAbsolutePath("/profile-numeric-spelling-test"), 0);
        builder.addStringOption(location,
                StringOption.create(OptionType.DEFINE, name, bracket, defaultValue));
        return builder.build();
    }

    private static String stored(OptionSet options, String entry) {
        Map<String, List<String>> tree = new LinkedHashMap<>();
        tree.put("p", List.of(entry));
        Map<String, Profile> profiles = new LinkedHashMap<>();
        ProfileSet.fromTree(tree, options).forEach(profiles::put);
        Profile profile = profiles.get("p");
        return profile.optionValues.values().iterator().next();
    }

    @Test
    void equalSpellingsCanonicaliseAcrossForms() {
        OptionSet options = options("QUALITY", "[0.5 1.0 2.0 10.0 123.45]", "1.0");
        assertEquals("1.0", stored(options, "QUALITY=1"));
        assertEquals("1.0", stored(options, "QUALITY=+01.00"));
        assertEquals("1.0", stored(options, "QUALITY=1."));
        assertEquals("1.0", stored(options, "QUALITY=10e-1"));
        assertEquals("0.5", stored(options, "QUALITY=.5"));
        assertEquals("0.5", stored(options, "QUALITY=50e-2"));
        assertEquals("2.0", stored(options, "QUALITY=2.00"));
        assertEquals("10.0", stored(options, "QUALITY=1e1"));
        assertEquals("123.45", stored(options, "QUALITY=12345e-2"));
        assertEquals("123.45", stored(options, "QUALITY=0123.4500"));
    }

    @Test
    void signedZeroAndNegativesKeepTheirSign() {
        OptionSet options = options("OFFSET", "[-0.0 0.0 -1.0 1.0]", "0.0");
        assertEquals("-0.0", stored(options, "OFFSET=-0"));
        assertEquals("0.0", stored(options, "OFFSET=+0.00"));
        assertEquals("0.0", stored(options, "OFFSET=0e5"));
        assertEquals("-1.0", stored(options, "OFFSET=-1"));
        assertEquals("1.0", stored(options, "OFFSET=+1"));
    }

    @Test
    void unequalInvalidAndAmbiguousSpellingsStayAsWritten() {
        OptionSet options = options("QUALITY", "[0.5 1.0 2.0]", "1.0");
        assertEquals("3", stored(options, "QUALITY=3"));
        assertEquals("1.5", stored(options, "QUALITY=1.5"));
        assertEquals("-1", stored(options, "QUALITY=-1"));
        assertEquals("high", stored(options, "QUALITY=high"));
        assertEquals("1..0", stored(options, "QUALITY=1..0"));
        assertEquals("1e", stored(options, "QUALITY=1e"));
        assertEquals(".", stored(options, "QUALITY=."));

        OptionSet ambiguous = options("SCALE", "[1 1.0]", "1");
        assertEquals("1.00", stored(ambiguous, "SCALE=1.00"));
        assertEquals("1e0", stored(ambiguous, "SCALE=1e0"));
    }

    @Test
    void longDigitsCompareExactly() {
        OptionSet options = options("PRECISE",
                "[12345678901234567890.5 0.00000000000000000000000001]", "12345678901234567890.5");
        assertEquals("12345678901234567890.5",
                stored(options, "PRECISE=123456789012345678905e-1"));
        assertEquals("0.00000000000000000000000001", stored(options, "PRECISE=1e-26"));
        // One digit off in the last place is a different value, however
        // close a double would read it.
        assertEquals("12345678901234567890.6",
                stored(options, "PRECISE=12345678901234567890.6"));
    }

    @Test
    void fallbackTokensKeepTheBigDecimalRuling() {
        OptionSet options = options("QUALITY", "[0.5 1.0 2.0]", "1.0");
        // BigDecimal reads Arabic-Indic digits, so this canonicalises
        // exactly as it did before the scan.
        assertEquals("1.0", stored(options, "QUALITY=١.٠"));
        // A scale outside int range is refused by BigDecimal, so the
        // spelling stays as written instead of matching 1.0.
        assertEquals("1e2147483649", stored(options, "QUALITY=1e2147483649"));
        assertEquals("1e-2147483648", stored(options, "QUALITY=1e-2147483648"));
        // A large but in-range exponent simply matches nothing.
        assertEquals("1e1000001", stored(options, "QUALITY=1e1000001"));
    }
}
