package org.soutalab.celtium.forge.mixin;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The injector side of the fp2 coexistence shape, the counterpart of
 * {@link OverwritePriorityContractTest}. That test pins the overwriting mixins low; this
 * one pins the body-anchor injectors the triage raised (COMPAT-FP2-INJECTOR-TRIAGE-2026-11-30)
 * high. The gate is symmetric: a body-anchor injection (an INVOKE/FIELD/NEW/JUMP/CONSTANT
 * point, or a RETURN point wrapped in a Shift) into a method another mod has overwritten
 * only prepares when the injector's priority is strictly greater than the priority the
 * overwrite merged with, and a refusal fails the whole target class at startup - Facet's
 * own anchors die by the same gate fp2 died by, from the other side.
 * <p>
 * The raised set is closed and deliberate: the four classes whose anchors sit in methods
 * other mods demonstrably overwrite (renderWorldPass, loadTexture, setupModelRegistry, the
 * font draw methods), plus the RenderGlobal anchors, which had to leave
 * {@code RenderGlobalMixin} entirely - that class carries the {@code @Overwrite} set and
 * sits at the shared low priority, and priority is a class property, so its anchors were
 * the lowest gate position in the tree. The remaining anchor carriers stay at the default
 * and are recorded in the ledger instead; raising a class that is not in this set is a
 * ruling change, not a drive-by.
 * <ul>
 * <li>every raised class declares the shared high priority;</li>
 * <li>{@code RenderGlobalMixin} keeps no body anchors - the split is total, so its low
 * priority can never gate an anchor of Facet's own again;</li>
 * <li>the split left the overwrite side untouched: {@code RenderGlobalMixin} still
 * declares the shared low priority and still carries its six {@code @Overwrite}
 * methods (the global census itself is pinned by {@link OverwritePriorityContractTest}).</li>
 * </ul>
 */
class InjectorPriorityContractTest {

    /** The shared priority of the raised injector classes: far above the default 1000 other mods carry. */
    private static final int RAISED_PRIORITY = 2000;

    /** The shared priority of every overwriting mixin, as pinned by the counterpart test. */
    private static final int OVERWRITE_PRIORITY = 100;

    /** The @Overwrite methods RenderGlobalMixin carries; the split must not move any of them. */
    private static final int RENDER_GLOBAL_OVERWRITES = 6;

    /** The raised classes, as paths under the mixin package. A closed set: see the class javadoc. */
    private static final String[] RAISED_CLASSES = {
            "core/EntityRendererMixin.java",
            "core/TextureMapParallelMixin.java",
            "core/model/ModelLoaderPhaseMixin.java",
            "core/FontRendererMixin.java",
            "core/terrain/RenderGlobalAnchorMixin.java",
    };

    /** The class-level @Mixin annotation, with its argument list when it has one. */
    private static final Pattern MIXIN_ANNOTATION =
            Pattern.compile("(?m)^@Mixin\\s*(?:\\(([^)]*)\\))?");

    private static final Pattern PRIORITY_ATTRIBUTE =
            Pattern.compile("priority\\s*=\\s*(\\d+)");

    /** An @Overwrite used as an annotation: at a line start, not a javadoc mention inside {@code {@code ...}}. */
    private static final Pattern OVERWRITE_USE =
            Pattern.compile("(?m)^\\s*@(?:org\\.spongepowered\\.asm\\.mixin\\.)?Overwrite(?![\\w$])");

    /** An @Redirect used as an annotation, on the same line-start rule. */
    private static final Pattern REDIRECT_USE =
            Pattern.compile("(?m)^\\s*@(?:org\\.spongepowered\\.asm\\.mixin\\.injection\\.)?Redirect(?![\\w$])");

    /** A body-anchor injection point: an @At naming a point inside a method body, not a boundary. */
    private static final Pattern BODY_ANCHOR_POINT =
            Pattern.compile("@At\\(\\s*value\\s*=\\s*\"(INVOKE|FIELD|NEW|JUMP|CONSTANT)\"");

    @Test
    void raisedInjectorClassesDeclareTheSharedHighPriority() throws Exception {
        for (String raised : RAISED_CLASSES) {
            Path source = mixinRoot().resolve(raised);
            assertTrue(Files.isRegularFile(source), raised + " is a raised class but is missing");
            String text = read(source);
            Matcher mixin = MIXIN_ANNOTATION.matcher(text);
            assertTrue(mixin.find(), raised + " carries no class-level @Mixin");
            String arguments = mixin.group(1);
            assertTrue(arguments != null,
                    raised + " declares no @Mixin arguments: at the default priority a foreign "
                            + "@Overwrite of its anchor's target closes the merged-priority gate "
                            + "on Facet's own handler and the target class dies at startup");
            Matcher priority = PRIORITY_ATTRIBUTE.matcher(arguments);
            assertTrue(priority.find(),
                    raised + " declares no priority: at the default a foreign @Overwrite of "
                            + "its anchor's target closes the merged-priority gate on Facet's "
                            + "own handler and the target class dies at startup");
            assertEquals(RAISED_PRIORITY, Integer.parseInt(priority.group(1)),
                    raised + " must declare the shared raised priority " + RAISED_PRIORITY
                            + ", far above the default other mods overwrite at, so Facet's "
                            + "body anchors pass the merged-priority gate strictly");
        }
    }

    @Test
    void renderGlobalMixinKeepsNoBodyAnchors() throws Exception {
        String text = read(mixinRoot().resolve(Paths.get("core", "terrain", "RenderGlobalMixin.java")));
        assertFalse(BODY_ANCHOR_POINT.matcher(text).find(),
                "RenderGlobalMixin carries a body-anchor injection point again. It sits at the "
                        + "shared overwriting priority " + OVERWRITE_PRIORITY + ", so any "
                        + "foreign @Overwrite of the anchored method at all closes the gate on "
                        + "it and RenderGlobal fails to load; body anchors into RenderGlobal "
                        + "belong in RenderGlobalAnchorMixin, at the raised priority");
        assertFalse(REDIRECT_USE.matcher(text).find(),
                "RenderGlobalMixin carries an @Redirect again. Every @Redirect is a body "
                        + "anchor; body anchors into RenderGlobal belong in "
                        + "RenderGlobalAnchorMixin, at the raised priority");
    }

    @Test
    void theSplitLeftTheOverwriteSideUntouched() throws Exception {
        String text = read(mixinRoot().resolve(Paths.get("core", "terrain", "RenderGlobalMixin.java")));
        Matcher mixin = MIXIN_ANNOTATION.matcher(text);
        assertTrue(mixin.find(), "RenderGlobalMixin carries no class-level @Mixin");
        String arguments = mixin.group(1);
        assertTrue(arguments != null, "RenderGlobalMixin declares no @Mixin arguments");
        Matcher priority = PRIORITY_ATTRIBUTE.matcher(arguments);
        assertTrue(priority.find(), "RenderGlobalMixin declares no priority");
        assertEquals(OVERWRITE_PRIORITY, Integer.parseInt(priority.group(1)),
                "RenderGlobalMixin must stay at the shared overwriting priority "
                        + OVERWRITE_PRIORITY + ": raising it to shelter its former anchors "
                        + "would close the merged-priority gate on foreign injections into "
                        + "its overwritten methods again (the fp2 shape, reversed)");
        int overwrites = 0;
        Matcher uses = OVERWRITE_USE.matcher(text);
        while (uses.find()) {
            overwrites++;
        }
        assertEquals(RENDER_GLOBAL_OVERWRITES, overwrites,
                "the split moved an @Overwrite out of RenderGlobalMixin (or added one): its "
                        + "six overwritten methods are the overwrite side of the gate and stay "
                        + "in the class that sits at the low priority");
    }

    private static String read(Path source) throws Exception {
        return Files.readString(source).replace("\r\n", "\n");
    }

    /** Test working directories differ between the module gate and a repo-root run; both shapes are tried. */
    private static Path mixinRoot() {
        String packagePath = "org/soutalab/celtium/forge/mixin";
        Path[] candidates = {
                Paths.get("forge122/src/main/java").resolve(packagePath),
                Paths.get("src/main/java").resolve(packagePath),
                Paths.get("../forge122/src/main/java").resolve(packagePath),
        };
        for (Path candidate : candidates) {
            if (Files.isDirectory(candidate)) {
                return candidate;
            }
        }
        return candidates[0];
    }
}
