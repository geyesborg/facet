package org.soutalab.facet.forge.mixin;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The item 29(b) hand-brightness pin (ITEM29B-FIX0840-SEAT-2026-12-09 sections 4 and 6): a first-person
 * renderer that supplies no light-map coordinate of its own (the GVCR2 family) shades with the resident
 * unit-1 residue, so the hand section must open by re-supplying the local player's own brightness pair -
 * the value real GL holds there from vanilla's held-item supply - into both mirrors a coordinate-less
 * draw can read. The mixin only runs inside the game, so the firing condition and the value passing are
 * source shapes: these pins hold the seat (the HEAD of the existing {@code func_78476_b} hand bracket,
 * after the bracket opens), the unpacking (the {@code getBrightnessForRender()} pair, low half then high
 * half), and the supply through {@code OpenGlHelper.setLightmapTextureCoords}, whose {@code LightmapCoordsMixin}
 * head hook performs the dual transfer (backend coordinate and GLSM mirror), so a later refactor cannot quietly move the pin out of the hand window, feed it a different
 * entity's brightness, or drop one of the two mirrors and leave the display-list replay shading with
 * the stale residue again.
 */
class HandBrightnessPinContractTest {

    private static String source(String relative) throws IOException {
        Path[] candidates = {
                Paths.get("forge122/src/main/java").resolve(relative),
                Paths.get("src/main/java").resolve(relative),
                Paths.get("../forge122/src/main/java").resolve(relative),
        };
        for (Path candidate : candidates) {
            if (Files.isRegularFile(candidate)) {
                return Files.readString(candidate).replace("\r\n", "\n");
            }
        }
        return Files.readString(candidates[0]);
    }

    private static String entityRendererMixin() throws IOException {
        return source("org/soutalab/facet/forge/mixin/core/EntityRendererMixin.java");
    }

    /** The pin helper's body: from its signature to the next injector in the file. */
    private static String pinBody(String mixin) {
        int seat = mixin.indexOf("private static void facet$seedHandLightmapFromPlayer()");
        assertTrue(seat >= 0, "the hand brightness pin helper was not found");
        int end = mixin.indexOf("@Inject", seat);
        return mixin.substring(seat, end > seat ? end : mixin.length());
    }

    @Test
    void pinFiresAtTheHeadOfTheHandBracketAfterItOpens() throws IOException {
        String mixin = entityRendererMixin();
        int hook = mixin.indexOf("private void facet$handPassTimedBegin(");
        assertTrue(hook >= 0, "the hand bracket HEAD hook was not found");
        String head = mixin.substring(0, hook);
        assertTrue(head.contains("@Inject(method = \"func_78476_b\", at = @At(\"HEAD\"), require = 0)"),
                "the begin hook must sit at the HEAD of func_78476_b (renderHand)");
        int begin = mixin.indexOf("FramePassTimings.begin(\"hand\")", hook);
        int pin = mixin.indexOf("facet$seedHandLightmapFromPlayer();", hook);
        assertTrue(begin > hook && pin > begin,
                "the pin fires inside the HEAD hook, after the hand bracket opens");
    }

    @Test
    void pinUnpacksTheLocalPlayersPair() throws IOException {
        String body = pinBody(entityRendererMixin());
        assertTrue(body.contains("Minecraft.getMinecraft().getRenderViewEntity()"),
                "the pin reads the render view entity, the entity vanilla's hand supply reads");
        assertTrue(body.contains("if (viewEntity == null)"),
                "the pin must stand down when there is no render view entity");
        int packed = body.indexOf("viewEntity.getBrightnessForRender()");
        int x = body.indexOf("packed & 0xFFFF");
        int y = body.indexOf("(packed >> 16) & 0xFFFF");
        assertTrue(packed >= 0 && x > packed && y > x,
                "the pair is the player's getBrightnessForRender() value, low half then high half");
    }

    @Test
    void pinFeedsBothMirrorsWithTheLightmapUnit() throws IOException {
        String body = pinBody(entityRendererMixin());
        int unpacked = body.indexOf("(packed >> 16) & 0xFFFF");
        int supply = body.indexOf("OpenGlHelper.setLightmapTextureCoords(");
        int supplyEnd = supply < 0 ? -1 : body.indexOf("));", supply);
        assertTrue(supply >= 0 && unpacked > supply && supplyEnd > unpacked,
                "the pair is supplied as the arguments of the OpenGlHelper call (the unpack is inline "
                        + "in the call), so LightmapCoordsMixin's head hook performs the dual forward "
                        + "to the backend and the GLSM mirror");
        assertTrue(body.contains("OpenGlHelper.lightmapTexUnit"),
                "the supply names the light-map unit, like LightmapCoordsMixin's forward");
    }

    @Test
    void pinReportsThePairItSupplied() throws IOException {
        String body = pinBody(entityRendererMixin());
        int supply = body.indexOf("OpenGlHelper.setLightmapTextureCoords(");
        int report = body.indexOf("FACET_HAND_LIGHT");
        assertTrue(supply >= 0 && report > supply,
                "the pin reports the pair after supplying it, so a leg can prove the pin fired");
        assertTrue(body.contains("facet$handLightLastPacked"),
                "the report is value-change gated, not a per-frame flood");
        assertTrue(body.contains("FACET_HAND_LIGHT_PRINT_LIMIT"),
                "the report is capped like the other FACET_DLREC_* instruments");
    }

    @Test
    void pinDoesNotRefireAtTheEndOfTheHandBracket() throws IOException {
        String mixin = entityRendererMixin();
        int end = mixin.indexOf("private void facet$handPassTimedEnd(");
        assertTrue(end >= 0, "the hand bracket RETURN hook was not found");
        int close = mixin.indexOf("\n    }", end);
        assertFalse(mixin.substring(end, close).contains("facet$seedHandLightmapFromPlayer"),
                "the pin belongs to the start of the first-person scope only");
    }
}
