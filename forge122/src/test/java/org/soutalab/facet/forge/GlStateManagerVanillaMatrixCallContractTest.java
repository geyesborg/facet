package org.soutalab.facet.forge;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Regression contract for #1541 / #1542 / #1130: in {@code SINGLE_TABLE} mode,
 * {@code GlStateManagerMixin} cancels the vanilla {@code GlStateManager} matrix methods
 * ({@code info.cancel()}), so the vanilla {@code GL11.*} call never executes.
 * Setting {@code FacetGllessHint.vanillaMatrixCall} on a cancelled path leaves the one-shot
 * flag permanently armed and causes the next mod raw {@code GL11} matrix call of the same
 * kind (GVCR2 guns, GVCR2 vehicles, GVCR2 riding HUD) to be silently dropped.
 */
final class GlStateManagerVanillaMatrixCallContractTest {

    @Test
    void cancelledSingleTableMatrixHooksNeverArmVanillaMatrixCall() throws IOException {
        Path mixinPath = Path.of("src/main/java/org/soutalab/facet/forge/mixin/core/GlStateManagerMixin.java");
        String source = Files.readString(mixinPath, StandardCharsets.UTF_8);

        // No SINGLE_TABLE branch in GlStateManagerMixin may assign vanillaMatrixCall before info.cancel() / return true
        Pattern singleTableWithVanillaFlag = Pattern.compile(
                "if\\s*\\([^)]*SINGLE_TABLE\\)\\s*\\{[^}]*vanillaMatrixCall\\s*=",
                Pattern.DOTALL);
        Matcher m1 = singleTableWithVanillaFlag.matcher(source);
        assertFalse(m1.find(),
                "SINGLE_TABLE branch must never set FacetGllessHint.vanillaMatrixCall before cancelling vanilla GL11");

        // None of the translate/scale/rotate hooks may assign vanillaMatrixCall unconditionally before info.cancel()
        String[] delegatedHooks = {
                "facet$translate(double",
                "facet$translateFloat(float",
                "facet$scaleDouble(double",
                "facet$rotate(float",
                "facet$scale(float"
        };
        for (String sig : delegatedHooks) {
            int idx = source.indexOf(sig);
            assertTrue(idx > 0, "Expected hook " + sig + " in GlStateManagerMixin.java");
            String body = source.substring(idx, Math.min(source.length(), idx + 450));
            int cancelIdx = body.indexOf("info.cancel()");
            int flagIdx = body.indexOf("vanillaMatrixCall =");
            assertTrue(cancelIdx > 0 && flagIdx > 0, "Expected both info.cancel() and vanillaMatrixCall in " + sig);
            assertTrue(flagIdx > cancelIdx,
                    sig + " must only set vanillaMatrixCall in the non-cancelled else branch, after info.cancel()");
        }
    }
}
