package org.soutalab.facet.forge.mixin.features.textures;

import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.impl.extensions.SpriteExtension;
import org.soutalab.facet.vulkan.FacetBackend;
import org.soutalab.facet.vulkan.FacetBackends;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;

import java.lang.annotation.Annotation;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The visible-only animation gate's shape, pinned by three measured startup deaths on the
 * VanillaFix legs. The gate used to be an expression injector inside {@code updateAnimations}:
 * first aimed at the {@code List.iterator()} call, which VanillaFix's {@code @Overwrite} of that
 * method makes ambiguous (its pass calls it twice) - the whole mixin failed prepare and with it
 * the TextureMap class (leg run-compat445a). Retargeted at the read of the sprite list itself,
 * the helper behind it was a non-private static {@code @Unique} method, which Mixin rejects
 * outright (leg run-compat445d), and once that was fixed the FIELD target still did not resolve
 * in the overwritten body, whose field reference is owned by VanillaFix's shadow rather than by
 * TextureMap (leg run-compat445f). The gate is therefore a cancellable HEAD inject that runs the
 * pass itself while the option is on - the method boundary is the only aim that applied in both
 * body shapes - and these tests hold that shape, plus the private-static rule the second death
 * taught. Shapes are read by reflection; the class is loaded but not initialized.
 * <p>
 * Two further pins read the source, in the shape {@code DeferredPatchBatchOrderTest}
 * established: the gate's cancel also cancels the RETURN handlers, the animation batch's
 * close among them, so with the option on the bracket the HEAD begin opens was never
 * closed and every later patch stayed deferred until the staging ring wrapped (R-125
 * audit, §7-1). The gate therefore closes the bracket itself at the end of its own pass,
 * through the same close the RETURN handler delegates to.
 * <p>
 * Structural pin per AGENTS.md: the gate's HEAD shape and the bracket-close
 * ordering are game-bound (a foreign @Overwrite decides what survives) and
 * stay reflection/source-form, explicitly labelled as such; the animation
 * count discipline and the shared batch close execute below against the
 * production seats directly.
 */
class TextureAtlasMixinTest {

    @Test
    void theVisibleOnlyGateIsACancellableHeadInject() throws Exception {
        List<Method> gates = new ArrayList<>();
        for (Method method : mixinClass().getDeclaredMethods()) {
            Inject inject = method.getAnnotation(Inject.class);
            if (inject != null && inject.cancellable()
                    && Arrays.asList(inject.method()).contains("updateAnimations")) {
                gates.add(method);
            }
        }
        assertEquals(1, gates.size(),
                "exactly one cancellable gate on updateAnimations is expected");

        At[] ats = gates.get(0).getAnnotation(Inject.class).at();
        assertEquals(1, ats.length, "the gate must carry exactly one @At");
        assertEquals("HEAD", ats[0].value(),
                "the gate must sit at the method boundary: expression targets inside "
                        + "updateAnimations do not survive a foreign @Overwrite of that method");
    }

    @Test
    void updateAnimationsInjectorsStayAtTheMethodBoundary() throws Exception {
        // HEAD and RETURN are the only injection points whose existence does not depend on the
        // body a foreign @Overwrite substitutes. Any injector selecting updateAnimations must
        // use only those, or the VanillaFix shape kills the mixin again.
        for (Method method : mixinClass().getDeclaredMethods()) {
            for (Annotation annotation : method.getDeclaredAnnotations()) {
                if (!methodSelectors(annotation).contains("updateAnimations")) {
                    continue;
                }
                for (At at : atValues(annotation)) {
                    assertTrue(at.value().equals("HEAD") || at.value().equals("RETURN"),
                            method.getName() + " aims @" + at.value() + " inside updateAnimations; "
                                    + "only HEAD/RETURN survive a foreign @Overwrite of that method");
                }
            }
        }
    }

    @Test
    void noInjectorTargetsTheAmbiguousIteratorCall() throws Exception {
        for (Method method : mixinClass().getDeclaredMethods()) {
            for (Annotation annotation : method.getDeclaredAnnotations()) {
                for (At at : atValues(annotation)) {
                    assertFalse(at.target().contains("List;iterator()"),
                            method.getName() + " targets the List.iterator() call, which a foreign "
                                    + "@Overwrite of updateAnimations makes ambiguous");
                }
            }
        }
    }

    @Test
    void uniqueStaticHelpersArePrivate() throws Exception {
        // Mixin rejects a mixin class that declares a non-private static method
        // (InvalidMixinException: "contains non-private static method"), aborting the whole
        // mixin and its target class - measured on leg run-compat445d, where a filtering-view
        // helper without `private` killed TextureMap at startup. Every @Unique static helper
        // in this class must therefore be private.
        boolean foundHelper = false;
        for (Method method : mixinClass().getDeclaredMethods()) {
            if (!Modifier.isStatic(method.getModifiers())) {
                continue;
            }
            if (method.getName().equals("facet$reportAnimationFailure")) {
                foundHelper = true;
            }
            if (method.isAnnotationPresent(org.spongepowered.asm.mixin.Unique.class)) {
                assertTrue(Modifier.isPrivate(method.getModifiers()),
                        "@Unique static helper " + method.getName() + " must be private, "
                                + "or Mixin rejects the whole mixin class at apply time");
            }
        }
        assertTrue(foundHelper, "the facet$reportAnimationFailure helper is expected to exist");
    }

    @Test
    void theGateClosesTheBatchBracketInFinallyAfterItsPass() throws Exception {
        String source = mixinSource();
        String gate = methodBody(source, "private void facet$animateOnlyVisible(CallbackInfo ci) {");
        assertTrue(gate.contains("facet$runVisibleAnimationPass(this.listAnimatedSprites,"),
                "the gate delegates its pass to the exception-safe helper");
        assertTrue(gate.contains("() -> facet$finishVisibleAnimationPass()"),
                "the gate hands the helper the shared finish close, which the helper runs in "
                        + "finally: the cancel skips the RETURN close along with the body, and a "
                        + "bracket left open holds later patches deferred until the staging ring "
                        + "wraps (R-125 audit, §7-1)");
        String pass = methodBody(source, "private static void facet$runVisibleAnimationPass(");
        int update = pass.indexOf("sprite.updateAnimation();");
        int finallyStart = pass.indexOf("} finally {");
        int close = pass.indexOf("close.run();", finallyStart);
        assertTrue(update >= 0, "the helper runs the sprite pass itself");
        assertTrue(finallyStart > update, "the pass body sits inside a try with a finally");
        assertTrue(close > finallyStart, "the finally runs the close callback");
        String finish = methodBody(source, "private void facet$finishVisibleAnimationPass() {");
        assertTrue(finish.indexOf("facet$closeAnimationUploads();") > finish.indexOf("try {"),
                "the finish helper closes the animation upload bracket");
        assertTrue(finish.indexOf("facet$finishAnimationCount(true);") > finish.indexOf("finally {"),
                "the finish helper finishes the tick count even if the batch close throws");
    }

    @Test
    void theCancellingGatePublishesItsOwnAnimationCount() throws Exception {
        String source = mixinSource();
        String gate = methodBody(source, "private void facet$animateOnlyVisible(CallbackInfo ci) {");
        String pass = methodBody(source, "private static void facet$runVisibleAnimationPass(");
        String finish = methodBody(source, "private void facet$finishVisibleAnimationPass() {");
        int beginCount = source.indexOf("facet$beginAnimationCount(true);");
        assertTrue(beginCount >= 0 && beginCount < source.indexOf("facet$animTotal++;"),
                "the gate begins the count before its pass accumulates the sprites");
        assertTrue(gate.contains("facet$beginAnimationCount(true);"));
        assertTrue(pass.contains("facet$animTotal++;"));
        assertTrue(pass.contains("sprite.updateAnimation();"));
        assertTrue(finish.contains("facet$finishAnimationCount(true);"));
        String vanillaPass = methodBody(source, "private void facet$countAnimationTicks(CallbackInfo ci) {");
        assertTrue(vanillaPass.contains("facet$finishAnimationCount(false);"));
        String begin = methodBody(source, "private static void facet$beginAnimationCount(boolean gated) {");
        assertTrue(begin.contains("facet$animCountGated != gated"));
        assertTrue(begin.contains("facet$resetAnimationCount();"));
    }

    @Test
    void theReturnCloseAndTheGateShareTheSameBatchClose() throws Exception {
        String source = mixinSource();
        String end = methodBody(source,
                "private void facet$endAnimationUploads(CallbackInfo ci) {");
        assertTrue(end.contains("facet$closeAnimationUploads();"),
                "the RETURN close delegates to the shared close, so the gated and ungated "
                        + "paths cannot drift apart");
        String close = methodBody(source, "private void facet$closeAnimationUploads() {");
        assertTrue(close.contains("backend.endAnimationUploads();"),
                "the shared close ends the backend's animation bracket");
        assertTrue(close.contains("FramePassTimings.end(\"anim\")"),
                "the shared close ends the anim span the HEAD begin opened, after the "
                        + "batch's submission");
    }

    private static java.lang.reflect.Field animField(String name) throws Exception {
        java.lang.reflect.Field field = mixinClass().getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static void animHelper(String name, Class<?>... params) throws Exception {
        java.lang.reflect.Method method = mixinClass().getDeclaredMethod(name, params);
        method.setAccessible(true);
        if (params.length == 0) {
            method.invoke(null);
        }
    }

    private static void beginCount(boolean gated) throws Exception {
        java.lang.reflect.Method method = mixinClass()
                .getDeclaredMethod("facet$beginAnimationCount", boolean.class);
        method.setAccessible(true);
        method.invoke(null, gated);
    }

    private static void finishCount(boolean gated) throws Exception {
        java.lang.reflect.Method method = mixinClass()
                .getDeclaredMethod("facet$finishAnimationCount", boolean.class);
        method.setAccessible(true);
        method.invoke(null, gated);
    }

    @Test
    void animationCountResetsOnlyWhenTheGateFlips() throws Exception {
        // Execution of the count discipline the gate and the RETURN counter
        // share: same-mode begins keep accumulating, a gate flip starts a
        // fresh window, and the window's end publishes and resets.
        boolean originalGated = animField("facet$animCountGated").getBoolean(null);
        try {
            animHelper("facet$resetAnimationCount");
            animField("facet$animCountGated").setBoolean(null, false);
            beginCount(false);
            animField("facet$animTotal").setLong(null, 10L);
            animField("facet$animTicked").setLong(null, 10L);
            beginCount(false);
            assertEquals(10L, animField("facet$animTotal").getLong(null),
                    "a same-mode begin does not reset the window");
            beginCount(true);
            assertEquals(0L, animField("facet$animTotal").getLong(null),
                    "flipping to the gated pass starts a fresh count");
            assertTrue(animField("facet$animCountGated").getBoolean(null));
            animField("facet$animTotal").setLong(null, 7L);
            animField("facet$animCalls").setLong(null, 199L);
            finishCount(true);
            assertEquals(0L, animField("facet$animCalls").getLong(null),
                    "the 200-call window publishes and resets");
            assertEquals(0L, animField("facet$animTotal").getLong(null));
            finishCount(true);
            assertEquals(1L, animField("facet$animCalls").getLong(null),
                    "the next window counts from zero");
        } finally {
            animHelper("facet$resetAnimationCount");
            animField("facet$animCountGated").setBoolean(null, originalGated);
        }
    }

    @Test
    void sharedBatchCloseRunsWithoutABackendOrAnOpenBracket() throws Exception {
        // Execution: the close both the gate and the RETURN handler delegate
        // to is safe when nothing is open - no backend registered in the
        // unit environment, and the anim span's end is a no-op unopened -
        // so a gate pass can always close what its cancel skipped.
        Object mixin = org.soutalab.facet.vulkan.TestInstances.allocate(mixinClass());
        java.lang.reflect.Method close = mixinClass()
                .getDeclaredMethod("facet$closeAnimationUploads");
        close.setAccessible(true);
        assertDoesNotThrow(() -> close.invoke(mixin));
        java.lang.reflect.Method end = mixinClass().getDeclaredMethod(
                "facet$endAnimationUploads",
                org.spongepowered.asm.mixin.injection.callback.CallbackInfo.class);
        end.setAccessible(true);
        assertDoesNotThrow(() -> end.invoke(mixin,
                new org.spongepowered.asm.mixin.injection.callback.CallbackInfo("updateAnimations", false)));
        // And with the anim bracket open, the same close ends it cleanly.
        org.soutalab.facet.vulkan.FramePassTimings.begin("anim");
        assertDoesNotThrow(() -> close.invoke(mixin));
    }

    private static final class RecordingBackend implements FacetBackend {
        int beginCalls;
        int endCalls;
        int lastGlTextureId = -1;

        @Override
        public String getName() {
            return "recording";
        }

        @Override
        public void updateTimings() {
        }

        @Override
        public String getTransferQueueDebugString() {
            return "";
        }

        @Override
        public void delete() {
        }

        @Override
        public void beginAnimationUploads(int glTextureId) {
            this.beginCalls++;
            this.lastGlTextureId = glTextureId;
        }

        @Override
        public void endAnimationUploads() {
            this.endCalls++;
        }
    }

    private static final class FakeSprite extends TextureAtlasSprite implements SpriteExtension {
        private final boolean shouldUpdate;
        private final IllegalStateException shouldUpdateFailure;
        private final IllegalStateException updateFailure;
        int updates;

        FakeSprite(String name, boolean shouldUpdate) {
            this(name, shouldUpdate, null, null);
        }

        FakeSprite(String name, boolean shouldUpdate, IllegalStateException shouldUpdateFailure,
                IllegalStateException updateFailure) {
            super(name);
            this.shouldUpdate = shouldUpdate;
            this.shouldUpdateFailure = shouldUpdateFailure;
            this.updateFailure = updateFailure;
        }

        @Override
        public void celeritas$markActive() {
        }

        @Override
        public boolean celeritas$shouldUpdate() {
            if (this.shouldUpdateFailure != null) {
                throw this.shouldUpdateFailure;
            }
            return this.shouldUpdate;
        }

        @Override
        public void updateAnimation() {
            this.updates++;
            if (this.updateFailure != null) {
                throw this.updateFailure;
            }
        }
    }

    private static void invokeVisibleAnimationPass(List<TextureAtlasSprite> sprites,
            Runnable setup, Runnable close) throws Exception {
        Method run = mixinClass().getDeclaredMethod("facet$runVisibleAnimationPass",
                List.class, Runnable.class, Runnable.class);
        run.setAccessible(true);
        run.invoke(null, sprites, setup, close);
    }

    private static Runnable productionClose(Object mixin, AtomicInteger closes) throws Exception {
        Method finish = mixinClass().getDeclaredMethod("facet$finishVisibleAnimationPass");
        finish.setAccessible(true);
        return () -> {
            closes.incrementAndGet();
            try {
                finish.invoke(mixin);
            } catch (ReflectiveOperationException e) {
                throw new RuntimeException(e);
            }
        };
    }

    @Test
    void visibleAnimationPassClosesBatchAndFinishesCountOnceOnTheNormalPath() throws Exception {
        Object mixin = org.soutalab.facet.vulkan.TestInstances.allocate(mixinClass());
        RecordingBackend backend = new RecordingBackend();
        boolean originalGated = animField("facet$animCountGated").getBoolean(null);
        FacetBackend previous = FacetBackends.current();
        try {
            FacetBackends.install(backend);
            animHelper("facet$resetAnimationCount");
            animField("facet$animCountGated").setBoolean(null, true);
            FakeSprite active = new FakeSprite("test:blocks/active", true);
            FakeSprite still = new FakeSprite("test:blocks/still", false);
            AtomicInteger closes = new AtomicInteger();
            invokeVisibleAnimationPass(List.of(active, still), () -> { },
                    productionClose(mixin, closes));
            assertEquals(1, closes.get(), "the finally closes the pass exactly once");
            assertEquals(1, backend.endCalls, "the batch closes exactly once on the normal path");
            assertEquals(1L, animField("facet$animCalls").getLong(null),
                    "the tick count finishes exactly once on the normal path");
            assertEquals(2L, animField("facet$animTotal").getLong(null));
            assertEquals(1L, animField("facet$animTicked").getLong(null));
            assertEquals(1, active.updates, "an active sprite ticks once");
            assertEquals(0, still.updates, "an inactive sprite does not tick");
        } finally {
            FacetBackends.install(previous);
            animHelper("facet$resetAnimationCount");
            animField("facet$animCountGated").setBoolean(null, originalGated);
        }
    }

    @Test
    void visibleAnimationPassRunsSetupBeforeTheFirstSpriteCallback() throws Exception {
        List<String> events = new ArrayList<>();
        class OrderedSprite extends TextureAtlasSprite implements SpriteExtension {
            OrderedSprite(String name) {
                super(name);
            }

            @Override
            public void celeritas$markActive() {
            }

            @Override
            public boolean celeritas$shouldUpdate() {
                events.add("shouldUpdate");
                return true;
            }

            @Override
            public void updateAnimation() {
                events.add("updateAnimation");
            }
        }
        animHelper("facet$resetAnimationCount");
        try {
            invokeVisibleAnimationPass(List.of(new OrderedSprite("test:blocks/portal")),
                    () -> events.add("setup"), () -> events.add("close"));
            assertEquals(List.of("setup", "shouldUpdate", "updateAnimation", "close"), events,
                    "the pass runs its setup - the gate's resident-set feed - before the first "
                            + "sprite callback, and closes only after the loop");
        } finally {
            animHelper("facet$resetAnimationCount");
        }
    }

    @Test
    void visibleAnimationPassClosesBatchAndFinishesCountWhenShouldUpdateThrows() throws Exception {
        assertPassFailureClosesOnce(List.of(new FakeSprite("test:blocks/active", true,
                        new IllegalStateException("shouldUpdate failed"), null)),
                () -> { }, "shouldUpdate failed");
    }

    @Test
    void visibleAnimationPassClosesBatchAndFinishesCountWhenUpdateAnimationThrows() throws Exception {
        assertPassFailureClosesOnce(List.of(new FakeSprite("test:blocks/active", true,
                        null, new IllegalStateException("updateAnimation failed"))),
                () -> { }, "updateAnimation failed");
    }

    @Test
    void visibleAnimationPassClosesBatchAndFinishesCountWhenSetupThrows() throws Exception {
        assertPassFailureClosesOnce(List.of(), () -> {
            throw new IllegalStateException("setup failed");
        }, "setup failed");
    }

    private static void assertPassFailureClosesOnce(List<TextureAtlasSprite> sprites,
            Runnable setup, String expectedFailure) throws Exception {
        Object mixin = org.soutalab.facet.vulkan.TestInstances.allocate(mixinClass());
        RecordingBackend backend = new RecordingBackend();
        boolean originalGated = animField("facet$animCountGated").getBoolean(null);
        FacetBackend previous = FacetBackends.current();
        try {
            FacetBackends.install(backend);
            animHelper("facet$resetAnimationCount");
            animField("facet$animCountGated").setBoolean(null, true);
            AtomicInteger closes = new AtomicInteger();
            InvocationTargetException failure = assertThrows(InvocationTargetException.class,
                    () -> invokeVisibleAnimationPass(sprites, setup,
                            productionClose(mixin, closes)));
            assertEquals(expectedFailure, failure.getCause().getMessage(),
                    "the sprite/setup failure propagates unchanged");
            assertEquals(1, closes.get(), "the finally closes the pass exactly once on failure");
            assertEquals(1, backend.endCalls, "the batch closes exactly once on failure");
            assertEquals(1L, animField("facet$animCalls").getLong(null),
                    "the tick count finishes exactly once on failure");
        } finally {
            FacetBackends.install(previous);
            animHelper("facet$resetAnimationCount");
            animField("facet$animCountGated").setBoolean(null, originalGated);
        }
    }

    private static String mixinSource() throws Exception {
        return Files.readString(findRepoFile(
                "forge122/src/main/java/org/soutalab/facet/forge/mixin/features/textures/TextureAtlasMixin.java",
                "src/main/java/org/soutalab/facet/forge/mixin/features/textures/TextureAtlasMixin.java"))
                .replace("\r\n", "\n");
    }

    /** One handler's body, from its declaration to its closing brace at mixin-member indent. */
    private static String methodBody(String source, String declaration) {
        int start = source.indexOf(declaration);
        assertTrue(start >= 0, declaration + " is declared");
        int end = source.indexOf("\n    }\n", start);
        assertTrue(end > start, declaration + " closes");
        return source.substring(start, end);
    }

    /** Test working directories differ between the module gate and a repo-root run; both shapes are tried. */
    private static Path findRepoFile(String repoRelative, String moduleRelative) {
        Path direct = Paths.get(repoRelative);
        if (Files.exists(direct)) {
            return direct;
        }
        Path fromModule = Paths.get(moduleRelative);
        if (Files.exists(fromModule)) {
            return fromModule;
        }
        Path up = Paths.get("..").resolve(repoRelative);
        if (Files.exists(up)) {
            return up;
        }
        return direct;
    }

    private static Class<?> mixinClass() throws Exception {
        return Class.forName("org.soutalab.facet.forge.mixin.features.textures.TextureAtlasMixin",
                false, TextureAtlasMixinTest.class.getClassLoader());
    }

    /** The {@code method} element of an injector annotation, as a list of selectors. */
    private static List<String> methodSelectors(Annotation annotation) {
        List<String> selectors = new ArrayList<>();
        Object value;
        try {
            value = annotation.annotationType().getMethod("method").invoke(annotation);
        } catch (ReflectiveOperationException e) {
            return selectors;
        }
        if (value instanceof String) {
            selectors.add((String) value);
        } else if (value instanceof String[]) {
            selectors.addAll(Arrays.asList((String[]) value));
        }
        return selectors;
    }

    /** The {@code at} element of an injector annotation: a single @At, or an @At[] as on @Inject. */
    private static List<At> atValues(Annotation annotation) {
        List<At> values = new ArrayList<>();
        Object at;
        try {
            Method element = annotation.annotationType().getMethod("at");
            at = element.invoke(annotation);
        } catch (ReflectiveOperationException e) {
            return values;
        }
        if (at instanceof At) {
            values.add((At) at);
        } else if (at instanceof At[]) {
            values.addAll(Arrays.asList((At[]) at));
        }
        return values;
    }
}
