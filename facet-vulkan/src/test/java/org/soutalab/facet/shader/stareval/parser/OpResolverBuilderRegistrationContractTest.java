package org.soutalab.facet.shader.stareval.parser;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.stareval.exception.ParseException;

/**
 * {@code OpResolver.Builder.multiChar} put the new operator into its
 * table first and only then checked the displaced value, so a
 * duplicate registration threw after it had already replaced the
 * original operator — a caller that caught the throw and built
 * anyway got the duplicate. A null operator was filed too, which
 * also made the duplicate check ({@code previous != null}) pass
 * silently for the next registration, and a null trailing string
 * only surfaced as an NPE inside {@code build()}. Registration now
 * refuses duplicates and nulls before the table changes.
 */
class OpResolverBuilderRegistrationContractTest {

    @Test
    void duplicateRegistrationRefusesAndKeepsTheOriginal() throws ParseException {
        OpResolver.Builder<String> builder = new OpResolver.Builder<>();
        builder.singleChar("lt");
        builder.multiChar("=", "le");
        assertThrows(RuntimeException.class, () -> builder.multiChar("=", "duplicate"));
        assertThrows(RuntimeException.class, () -> builder.singleChar("duplicate"));
        OpResolver<String> resolver = builder.build();
        // Input sits after the shared first character, as in Tokenizer.
        assertEquals("le", resolver.resolve(new StringReader("=")));
        assertEquals("lt", resolver.resolve(new StringReader("x")));
    }

    @Test
    void nullRegistrationRefusesAndFilesNothing() throws ParseException {
        OpResolver.Builder<String> builder = new OpResolver.Builder<>();
        assertThrows(NullPointerException.class, () -> builder.singleChar(null));
        assertThrows(NullPointerException.class, () -> builder.multiChar(null, "eq"));
        assertThrows(NullPointerException.class, () -> builder.multiChar("=", null));
        // Nothing was filed, so the real registrations still land
        // and no phantom duplicate is reported for them.
        builder.singleChar("lt");
        builder.multiChar("=", "le");
        OpResolver<String> resolver = builder.build();
        assertEquals("le", resolver.resolve(new StringReader("=")));
        assertEquals("lt", resolver.resolve(new StringReader("x")));
    }

    @Test
    void neighbouringShapesAreUnchanged() throws ParseException {
        OpResolver.Builder<String> dualOnly = new OpResolver.Builder<>();
        dualOnly.multiChar("=", "eq");
        assertEquals("eq", dualOnly.build().resolve(new StringReader("=")));

        OpResolver.Builder<String> multi = new OpResolver.Builder<>();
        multi.singleChar("lt");
        multi.multiChar("=", "le");
        multi.multiChar("<", "shl");
        OpResolver<String> resolver = multi.build();
        assertEquals("le", resolver.resolve(new StringReader("=")));
        assertEquals("shl", resolver.resolve(new StringReader("<")));
        assertEquals("lt", resolver.resolve(new StringReader("x")));

        assertThrows(RuntimeException.class, () -> new OpResolver.Builder<>().build());
    }
}
