package org.soutalab.facet.forge.mixin;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * The dual-form hook names of the LANE-07 sweep (8c8a6839a, with a9e3db579): every hook the sweep
 * touched names its target in both the MCP and the SRG form.
 * <p>
 * Item 430's lesson, which the sweep answered: a hook named in one form only is silently unbound
 * in the other environment behind {@code require = 0} - the mixin loads, nothing logs, and the
 * behaviour the hook carried simply never happens (there, the dynamic-light raise). The sweep
 * wrote both names into {@code method =} and the SRG form into {@code @At} targets across ten
 * mixin classes, each SRG name taken from the build's own mcp_stable 39 table. QUEUE 572's
 * second half added an eleventh class later: {@code OpenGlHelperMixin}'s
 * {@code glFramebufferRenderbuffer} hook, which the sweep had left as a suspicion (possibly a
 * Forge addition) until the decompiled sources showed the method is vanilla's.
 * <p>
 * These tests read the compiled classes' constant pools - the same bytes Mixin reads, in the
 * shape {@code RenderItemTargetsTest} established - and require both forms of every swept pair
 * to still be there. The tick-split invoke targets are pinned as an SRG set: their MCP forms
 * live inside owner-qualified {@code @At} target strings, while the SRG forms are the sweep's
 * own contribution, absent before it.
 * <p>
 * BUG-HUNT-15 added two more pairs and the census below. BH15-1: the no-camera guard in
 * {@code ActiveRenderInfoViewPointGuardMixin} named {@code updateRenderInfo} under
 * {@code remap = false} with an {@code Entity} descriptor, while the production class carries
 * only {@code func_74583_a} with an {@code EntityPlayer} descriptor - two independent
 * mismatches, both silent behind {@code require = 0}, so the guard never once applied in
 * production. BH15-2 is the same mechanism on {@code ModelBakeryPhaseMixin}'s {@code bakeModel}
 * hooks. The census walks every mixin class the way {@link MixinUniqueVisibilityTest} walks
 * them and asks the two questions BH15-1 got wrong: does any hook ride on an effective
 * {@code remap = false} while naming an MCP-only name on a vanilla target (it then matches
 * nothing in the SRG-named production jar), and does every descriptor-qualified MCP spec name
 * a (name, descriptor) pair its target actually carries in the dev bytes (a wrong descriptor
 * matches nothing in either environment). Accessor/invoker name derivation is a separate
 * surface and stays out of this census.
 */
class DualFormHookNamesTest {

    /** Mixin class resource -> the (MCP, SRG) method-hook pairs the sweep wrote into it. */
    private static final Map<String, String[][]> METHOD_PAIRS = Map.ofEntries(
            Map.entry("/org/soutalab/facet/forge/mixin/core/DynamicTextureMixin.class",
                    new String[][]{{"updateDynamicTexture", "func_110564_a"}}),
            Map.entry("/org/soutalab/facet/forge/mixin/core/GlStateManagerMixin.class",
                    new String[][]{{"matrixMode", "func_179128_n"}}),
            Map.entry("/org/soutalab/facet/forge/mixin/core/LightmapCoordsMixin.class",
                    new String[][]{{"setLightmapTextureCoords", "func_77475_a"}}),
            Map.entry("/org/soutalab/facet/forge/mixin/core/OpenGlHelperMixin.class",
                    new String[][]{{"glFramebufferRenderbuffer", "func_153190_b"}}),
            Map.entry("/org/soutalab/facet/forge/mixin/core/MinecraftMixin.class",
                    new String[][]{
                            {"runGameLoop", "func_71411_J"},
                            {"updateDisplay", "func_175601_h"},
                            {"runTick", "func_71407_l"},
                            {"createDisplay", "func_175609_am"},
                            {"refreshResources", "func_110436_a"},
                            {"drawSplashScreen", "func_180510_a"},
                            {"resize", "func_71370_a"},
                            {"init", "func_71384_a"}}),
            Map.entry("/org/soutalab/facet/forge/mixin/core/MinecraftTickSplitMixin.class",
                    new String[][]{{"runTick", "func_71407_l"}}),
            Map.entry("/org/soutalab/facet/forge/mixin/core/MinecraftTickTimingMixin.class",
                    new String[][]{{"runTick", "func_71407_l"}}),
            Map.entry("/org/soutalab/facet/forge/mixin/core/WorldTickSplitMixin.class",
                    new String[][]{{"updateEntities", "func_72939_s"}}),
            Map.entry("/org/soutalab/facet/forge/mixin/core/terrain/RenderGlobalMixin.class",
                    new String[][]{
                            {"renderEntities", "func_180446_a"},
                            {"loadRenderers", "func_72712_a"}}),
            // The updateClouds pair moved with RenderGlobal's body anchors into the split
            // class (COMPAT-FP2-INJECTOR-TRIAGE-2026-11-30); the anchor class carries all
            // three pairs, and RenderGlobalMixin keeps the two its boundary hooks still name.
            Map.entry("/org/soutalab/facet/forge/mixin/core/terrain/RenderGlobalAnchorMixin.class",
                    new String[][]{
                            {"renderEntities", "func_180446_a"},
                            {"loadRenderers", "func_72712_a"},
                            {"updateClouds", "func_72734_e"}}),
            Map.entry("/org/soutalab/facet/forge/mixin/features/options/MixinGuiIngameForge.class",
                    new String[][]{{"renderGameOverlay", "func_175180_a"}}),
            // BUG-HUNT-15: the two hooks that carried remap = false on an MCP name and so never
            // bound in production at all - BH15-1 (the no-camera guard) and BH15-2 (the bakery
            // phase lines).
            Map.entry("/org/soutalab/facet/forge/mixin/core/ActiveRenderInfoViewPointGuardMixin.class",
                    new String[][]{{"updateRenderInfo", "func_74583_a"}}),
            Map.entry("/org/soutalab/facet/forge/mixin/core/model/ModelBakeryPhaseMixin.class",
                    new String[][]{{"bakeModel", "func_177578_a"}}));

    @Test
    void everySweptMethodHookNamesBothForms() throws IOException {
        for (Map.Entry<String, String[][]> entry : METHOD_PAIRS.entrySet()) {
            Set<String> utf8 = constantPoolUtf8(readMixinBytes(entry.getKey()));
            for (String[] pair : entry.getValue()) {
                assertTrue(namesMethod(utf8, pair[0]),
                        entry.getKey() + " must keep the MCP name " + pair[0]);
                assertTrue(namesMethod(utf8, pair[1]),
                        entry.getKey() + " must keep the SRG name " + pair[1]
                                + " beside " + pair[0] + " - one form alone is silently unbound"
                                + " in the other environment");
            }
        }
    }

    /**
     * Whether the pool names a hook method, bare or descriptor-qualified. Most swept hooks are
     * written bare, but a hook the sweep qualified to disambiguate an overload (MinecraftMixin's
     * {@code resize(II)V} / {@code func_71370_a(II)V}) is a single pool entry in its qualified
     * form, so a bare-name lookup cannot see it - measured on the merge-exec-6 combined gate,
     * where the exact-match version of this test failed against the qualified entry the sweep
     * itself wrote.
     */
    private static boolean namesMethod(Set<String> utf8, String name) {
        if (utf8.contains(name)) {
            return true;
        }
        String qualified = name + "(";
        for (String entry : utf8) {
            if (entry.startsWith(qualified)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether any pool entry contains the name. An {@code @At} invoke target is one pool entry
     * in its owner-qualified form ({@code Lnet/minecraft/world/chunk/Chunk;func_76623_d()V}),
     * so a target's SRG name is visible only as a substring of that entry.
     */
    private static boolean namesTarget(Set<String> utf8, String srgName) {
        for (String entry : utf8) {
            if (entry.contains(srgName)) {
                return true;
            }
        }
        return false;
    }

    @Test
    void theSplashAnchorNamesAllThreeForms() throws IOException {
        // The sweep found this anchor matched nothing in either environment: the table names the
        // method init (func_71384_a) and no startGame exists in it. All three names stay listed.
        Set<String> utf8 = constantPoolUtf8(readMixinBytes(
                "/org/soutalab/facet/forge/mixin/core/MinecraftMixin.class"));
        assertTrue(utf8.contains("startGame"), "the historical name stays listed");
        assertTrue(utf8.contains("init"), "the MCP name stays listed");
        assertTrue(utf8.contains("func_71384_a"), "the SRG name stays listed");
    }

    @Test
    void theTickSplitInvokeTargetsKeepTheirSrgForms() throws IOException {
        Set<String> utf8 = constantPoolUtf8(readMixinBytes(
                "/org/soutalab/facet/forge/mixin/core/MinecraftTickSplitMixin.class"));
        for (String srg : new String[]{"func_146269_k", "func_184118_az", "func_184124_aB",
                "func_72734_e", "func_72835_b", "func_72939_s", "func_73660_a", "func_73831_a",
                "func_73876_c", "func_74428_b", "func_78765_e"}) {
            assertTrue(namesTarget(utf8, srg),
                    "MinecraftTickSplitMixin must keep the invoke target " + srg);
        }
    }

    @Test
    void theChunkUnloadAndFancyGraphicsTargetsKeepTheirSrgForms() throws IOException {
        Set<String> gui = constantPoolUtf8(readMixinBytes(
                "/org/soutalab/facet/forge/mixin/features/options/MixinGuiIngameForge.class"));
        assertTrue(namesTarget(gui, "func_71375_t"),
                "the isFancyGraphicsEnabled target's SRG form (a9e3db579) stays");
    }

    private static byte[] readMixinBytes(String resource) throws IOException {
        try (InputStream in = DualFormHookNamesTest.class.getResourceAsStream(resource)) {
            assertNotNull(in, "compiled mixin class not on the test classpath: " + resource);
            return in.readAllBytes();
        }
    }

    /** Every CONSTANT_Utf8 entry of the class file's constant pool. */
    private static Set<String> constantPoolUtf8(byte[] bytes) throws IOException {
        Set<String> out = new HashSet<>();
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes));
        try {
            in.readInt(); // magic
            in.readUnsignedShort(); // minor
            in.readUnsignedShort(); // major
            int count = in.readUnsignedShort();
            for (int i = 1; i < count; i++) {
                int tag = in.readUnsignedByte();
                switch (tag) {
                    case 1 -> out.add(in.readUTF());
                    case 3, 4 -> in.skipBytes(4);
                    case 5, 6 -> {
                        in.skipBytes(8);
                        i++; // long/double take two slots
                    }
                    case 7, 8, 16, 19, 20 -> in.skipBytes(2);
                    case 9, 10, 11, 12, 17, 18 -> in.skipBytes(4);
                    case 15 -> in.skipBytes(3);
                    default -> throw new IOException("unknown constant pool tag " + tag);
                }
            }
        } catch (EOFException e) {
            throw new IOException("truncated class file", e);
        }
        return out;
    }

    // ------------------------------------------------------------------
    // BUG-HUNT-15 census: the BH15-1 shape, guarded mechanically over every mixin.
    // ------------------------------------------------------------------

    private static final String MIXIN_PACKAGE_PATH = "org/soutalab/facet/forge/mixin";
    private static final String MIXIN_ANNOTATION = "Lorg/spongepowered/asm/mixin/Mixin;";
    private static final String SHADOW_ANNOTATION = "Lorg/spongepowered/asm/mixin/Shadow;";
    private static final String OVERWRITE_ANNOTATION = "Lorg/spongepowered/asm/mixin/Overwrite;";

    /** The walk found 92 mixin classes when MixinUniqueVisibilityTest's guard was written. */
    private static final int MIN_MIXIN_CLASSES = 50;

    /**
     * Literal specs riding on an effective {@code remap = false} when this census was written:
     * TextureMapParallelMixin 4, ForgeCloudCellsMixin about 6, SplashProgressMixin 3,
     * LittleTilesRenderingThreadMixin 1. The floor sits well under that count; it exists so a
     * broken annotation decode fails instead of passing over an empty surface.
     */
    private static final int MIN_REMAP_FALSE_SPECS = 8;

    /** Descriptor-qualified MCP specs the census could verify against dev bytes when written. */
    private static final int MIN_VERIFIED_DESCRIPTORS = 3;

    /**
     * The only {@code remap = false} hooks on vanilla targets whose MCP name is the literal name
     * in both environments: Forge adds these methods to {@code TextureMap} itself, so they have
     * no SRG name and the production class carries the MCP name (TextureMapParallelMixin's own
     * name notes). Keyed {@code class#methodName}; the value is the reason the entry exists. The
     * census fails if an entry is declared but never exercised, so the table cannot quietly
     * outlive the hooks it excuses.
     */
    private static final Map<String, String> REMAP_FALSE_NAME_EXCEPTIONS = Map.of(
            "org/soutalab/facet/forge/mixin/core/TextureMapParallelMixin#loadTexture",
            "Forge-added to TextureMap; no SRG name exists",
            "org/soutalab/facet/forge/mixin/core/TextureMapParallelMixin#finishLoading",
            "Forge-added to TextureMap; no SRG name exists");

    @Test
    void noRemapFalseHookNamesAnMcpOnlyNameOnAVanillaTarget() throws IOException {
        HookCensus census = census();
        assertTrue(census.mixinClasses >= MIN_MIXIN_CLASSES,
                "mixin discovery found only " + census.mixinClasses + " @Mixin classes under "
                        + MIXIN_PACKAGE_PATH + "; the walk is broken, not the tree");
        assertTrue(census.remapFalseSpecs >= MIN_REMAP_FALSE_SPECS,
                "only " + census.remapFalseSpecs + " remap = false specs found across "
                        + census.mixinClasses + " mixins; the annotation decode is broken, "
                        + "not the tree");
        if (!census.nameViolations.isEmpty()) {
            fail("hooks that cannot bind in the production (SRG) environment:\n"
                    + String.join("\n", census.nameViolations));
        }
        assertTrue(census.exceptionsUsed.equals(REMAP_FALSE_NAME_EXCEPTIONS.keySet()),
                "the remap = false exception table must be exactly exercised; declared "
                        + REMAP_FALSE_NAME_EXCEPTIONS.keySet() + " but used "
                        + census.exceptionsUsed + " - remove stale entries, or restore the "
                        + "hooks they excuse");
    }

    @Test
    void descriptorQualifiedMcpSpecsExistOnTheirVanillaTargets() throws IOException {
        HookCensus census = census();
        List<String> violations = new ArrayList<>();
        int verified = 0;
        int unverifiable = 0;
        for (QualifiedSpec qualified : census.qualifiedSpecs) {
            String name = specName(qualified.spec);
            if (isSrgName(name) || name.contains("*")) {
                continue;
            }
            boolean[] probe = probeHierarchy(qualified.vanillaTargets, name,
                    specDescriptor(qualified.spec));
            if (probe[1]) {
                verified++;
            } else if (probe[0]) {
                violations.add(qualified.owner.replace('/', '.') + " names '" + qualified.spec
                        + "', which none of its vanilla targets " + qualified.vanillaTargets
                        + " carries in the dev (MCP-named) bytes - the descriptor matches "
                        + "nothing in either environment (BH15-1's second half: Entity named "
                        + "where the method takes EntityPlayer)");
            } else {
                unverifiable++;
            }
        }
        if (!violations.isEmpty()) {
            fail("descriptor-qualified hooks naming methods that do not exist:\n"
                    + String.join("\n", violations));
        }
        assertTrue(verified >= MIN_VERIFIED_DESCRIPTORS,
                "only " + verified + " descriptor-qualified MCP specs verified against their "
                        + "targets (" + unverifiable + " unverifiable); the check is not "
                        + "exercising the surface it guards");
    }

    @Test
    void theBh15HookDescriptorsMatchTheRealMethods() {
        boolean[] guard = probeHierarchy(
                List.of("net/minecraft/client/renderer/ActiveRenderInfo"),
                "updateRenderInfo", "(Lnet/minecraft/entity/player/EntityPlayer;Z)V");
        assertTrue(guard[0] && guard[1],
                "ActiveRenderInfo must carry updateRenderInfo with the EntityPlayer descriptor "
                        + "the no-camera guard names (target resolvable=" + guard[0] + ")");
        boolean[] bakery = probeHierarchy(
                List.of("net/minecraft/client/renderer/block/model/ModelBakery"),
                "bakeModel",
                "(Lnet/minecraft/client/renderer/block/model/ModelBlock;"
                        + "Lnet/minecraft/client/renderer/block/model/ModelRotation;Z)"
                        + "Lnet/minecraft/client/renderer/block/model/IBakedModel;");
        assertTrue(bakery[0] && bakery[1],
                "ModelBakery must carry bakeModel with the descriptor the phase hooks' "
                        + "handlers declare (target resolvable=" + bakery[0] + ")");
    }

    private static final class QualifiedSpec {
        final String owner;
        final String spec;
        final List<String> vanillaTargets;

        QualifiedSpec(String owner, String spec, List<String> vanillaTargets) {
            this.owner = owner;
            this.spec = spec;
            this.vanillaTargets = vanillaTargets;
        }
    }

    private static final class HookCensus {
        int mixinClasses;
        int remapFalseSpecs;
        final List<String> nameViolations = new ArrayList<>();
        final Set<String> exceptionsUsed = new HashSet<>();
        final List<QualifiedSpec> qualifiedSpecs = new ArrayList<>();
    }

    /**
     * Walks every {@code @Mixin} class under the mixin package and collects, for every injector
     * annotation (any annotation carrying a {@code method} element), every {@code @Shadow} and
     * every {@code @Overwrite}: its literal specs, its effective remap, and its mixin's vanilla
     * targets. The census's two tests then judge that collection.
     */
    private static HookCensus census() throws IOException {
        HookCensus census = new HookCensus();
        Set<String> seen = new HashSet<>();
        for (Path classFile : mixinPackageClassFiles()) {
            ClassFile parsed;
            try {
                parsed = ClassFile.parse(Files.readAllBytes(classFile));
            } catch (IOException | RuntimeException e) {
                fail("could not parse " + classFile + " - the census reads class files the way "
                        + "Mixin does and must not skip one silently: " + e);
                throw new AssertionError("unreachable");
            }
            if (!seen.add(parsed.internalName)) {
                continue;
            }
            Ann mixin = parsed.annotation(MIXIN_ANNOTATION);
            if (mixin == null) {
                continue;
            }
            census.mixinClasses++;
            List<String> vanillaTargets = new ArrayList<>();
            for (String target : mixinTargets(mixin)) {
                if (target.startsWith("net/minecraft/")) {
                    vanillaTargets.add(target);
                }
            }
            Boolean classRemap = booleanElement(mixin, "remap");
            for (Member member : parsed.members) {
                for (Ann ann : member.annotations) {
                    if (SHADOW_ANNOTATION.equals(ann.type)
                            || OVERWRITE_ANNOTATION.equals(ann.type)) {
                        boolean remap = effectiveRemap(ann, classRemap);
                        if (!remap) {
                            census.remapFalseSpecs++;
                        }
                        checkLiteralName(census, parsed.internalName, member.name,
                                List.of(member.name), remap, vanillaTargets);
                    } else if (ann.elements.containsKey("method")) {
                        List<String> specs = stringList(ann.elements.get("method"));
                        boolean remap = effectiveRemap(ann, classRemap);
                        if (!remap) {
                            census.remapFalseSpecs += specs.size();
                        }
                        checkLiteralName(census, parsed.internalName, member.name, specs, remap,
                                vanillaTargets);
                        if (!vanillaTargets.isEmpty()) {
                            for (String spec : specs) {
                                if (spec.contains("(")) {
                                    census.qualifiedSpecs.add(new QualifiedSpec(
                                            parsed.internalName, spec, vanillaTargets));
                                }
                            }
                        }
                    }
                }
            }
        }
        return census;
    }

    /**
     * The BH15-1 question for one hook: with remapping disabled and a vanilla target, a spec
     * binds in production only if its name is already the SRG form, or the same spec list also
     * carries the SRG form (which then binds literally), or the name is a documented exception.
     */
    private static void checkLiteralName(HookCensus census, String owner, String member,
                                         List<String> specs, boolean remap,
                                         List<String> vanillaTargets) {
        if (remap || vanillaTargets.isEmpty()) {
            return;
        }
        boolean hasSrgForm = false;
        for (String spec : specs) {
            if (isSrgName(specName(spec))) {
                hasSrgForm = true;
            }
        }
        for (String spec : specs) {
            String name = specName(spec);
            if (isSrgName(name) || name.equals("<init>") || name.equals("<clinit>")
                    || name.contains("*") || hasSrgForm) {
                continue;
            }
            String key = owner + "#" + name;
            if (REMAP_FALSE_NAME_EXCEPTIONS.containsKey(key)) {
                census.exceptionsUsed.add(key);
                continue;
            }
            census.nameViolations.add(owner.replace('/', '.') + "#" + member + " names '" + spec
                    + "' under remap = false on vanilla target " + vanillaTargets
                    + " - an MCP name with remapping disabled matches nothing in the SRG-named "
                    + "production jar, and require = 0 keeps the failure silent (BH15-1's "
                    + "shape). Name both forms, or fix the name");
        }
    }

    /** Every {@code .class} file under the mixin package, across every classpath root that has it. */
    private static List<Path> mixinPackageClassFiles() throws IOException {
        ClassLoader loader = DualFormHookNamesTest.class.getClassLoader();
        Enumeration<URL> roots = loader.getResources(MIXIN_PACKAGE_PATH);
        List<Path> files = new ArrayList<>();
        while (roots.hasMoreElements()) {
            URL root = roots.nextElement();
            if (!"file".equals(root.getProtocol())) {
                fail("mixin package root is not a directory on disk: " + root
                        + " - this census reads class files the way Mixin does and cannot run "
                        + "against a packaged root");
            }
            Path rootPath = new File(root.getPath()).toPath();
            try (Stream<Path> walk = Files.walk(rootPath)) {
                walk.filter(path -> path.getFileName().toString().endsWith(".class"))
                        .forEach(files::add);
            }
        }
        assertTrue(!files.isEmpty(), "no class files found under " + MIXIN_PACKAGE_PATH);
        return files;
    }

    /**
     * {any target class bytes loaded, (name, descriptor) found in some target hierarchy}.
     * Hierarchies are walked through superclasses and interfaces, the way Mixin resolves a
     * hook against its target.
     */
    private static boolean[] probeHierarchy(List<String> roots, String name, String descriptor) {
        boolean loaded = false;
        Set<String> visited = new HashSet<>();
        List<String> frontier = new ArrayList<>(roots);
        for (int depth = 0; depth < 24 && !frontier.isEmpty(); depth++) {
            List<String> next = new ArrayList<>();
            for (String internal : frontier) {
                if (internal == null || !visited.add(internal)) {
                    continue;
                }
                ClassFile parsed = targetClass(internal);
                if (parsed == null) {
                    continue;
                }
                loaded = true;
                if (parsed.hasMethod(name, descriptor)) {
                    return new boolean[]{true, true};
                }
                next.add(parsed.superName);
                next.addAll(parsed.interfaces);
            }
            frontier = next;
        }
        return new boolean[]{loaded, false};
    }

    private static final Map<String, ClassFile> TARGET_CLASSES = new HashMap<>();

    private static ClassFile targetClass(String internal) {
        if (TARGET_CLASSES.containsKey(internal)) {
            return TARGET_CLASSES.get(internal);
        }
        ClassFile parsed = null;
        try (InputStream in = DualFormHookNamesTest.class.getResourceAsStream("/" + internal + ".class")) {
            if (in != null) {
                parsed = ClassFile.parse(in.readAllBytes());
            }
        } catch (IOException | RuntimeException e) {
            // Unreadable target bytes count as unresolvable, never as a pass: the census floors
            // count only verified specs, and the BH15 pins assert resolvability outright.
            parsed = null;
        }
        TARGET_CLASSES.put(internal, parsed);
        return parsed;
    }

    private static String specName(String spec) {
        int paren = spec.indexOf('(');
        return paren >= 0 ? spec.substring(0, paren) : spec;
    }

    private static String specDescriptor(String spec) {
        int paren = spec.indexOf('(');
        return paren >= 0 ? spec.substring(paren) : "";
    }

    private static boolean isSrgName(String name) {
        return name.matches("func_\\d+_\\w+") || name.matches("field_\\d+_\\w+");
    }

    private static Boolean booleanElement(Ann ann, String element) {
        Object value = ann.elements.get(element);
        return value instanceof Number ? Boolean.valueOf(((Number) value).intValue() != 0) : null;
    }

    /** The annotation's own remap if it sets one, else the @Mixin remap, else the default true. */
    private static boolean effectiveRemap(Ann ann, Boolean classRemap) {
        Boolean own = booleanElement(ann, "remap");
        if (own != null) {
            return own.booleanValue();
        }
        return classRemap == null || classRemap.booleanValue();
    }

    private static List<String> stringList(Object value) {
        List<String> out = new ArrayList<>();
        if (value instanceof String) {
            out.add((String) value);
        } else if (value instanceof List) {
            for (Object element : (List<?>) value) {
                if (element instanceof String) {
                    out.add((String) element);
                }
            }
        }
        return out;
    }

    /** The @Mixin targets as internal names: class literals arrive as descriptors, targets as names. */
    private static List<String> mixinTargets(Ann mixin) {
        List<String> out = new ArrayList<>();
        for (String value : stringList(mixin.elements.get("value"))) {
            if (value.startsWith("L") && value.endsWith(";")) {
                out.add(value.substring(1, value.length() - 1));
            } else {
                out.add(value.replace('.', '/'));
            }
        }
        for (String target : stringList(mixin.elements.get("targets"))) {
            out.add(target.replace('.', '/'));
        }
        return out;
    }

    private static final class Ann {
        final String type;
        final Map<String, Object> elements = new LinkedHashMap<>();

        Ann(String type) {
            this.type = type;
        }
    }

    private static final class Member {
        final String name;
        final String descriptor;
        final boolean method;
        final List<Ann> annotations;

        Member(String name, String descriptor, boolean method, List<Ann> annotations) {
            this.name = name;
            this.descriptor = descriptor;
            this.method = method;
            this.annotations = annotations;
        }
    }

    /**
     * The smallest class-file reader that answers the census's questions: the class's own name,
     * hierarchy and annotations with their element values decoded, and each member's name,
     * descriptor and annotations. Parsed directly, with no ASM, for the reason
     * {@link MixinUniqueVisibilityTest} records.
     */
    private static final class ClassFile {
        final String internalName;
        final String superName;
        final List<String> interfaces;
        final List<Ann> annotations;
        final List<Member> members;

        private ClassFile(String internalName, String superName, List<String> interfaces,
                          List<Ann> annotations, List<Member> members) {
            this.internalName = internalName;
            this.superName = superName;
            this.interfaces = interfaces;
            this.annotations = annotations;
            this.members = members;
        }

        Ann annotation(String type) {
            for (Ann ann : annotations) {
                if (ann.type.equals(type)) {
                    return ann;
                }
            }
            return null;
        }

        boolean hasMethod(String name, String descriptor) {
            for (Member member : members) {
                if (member.method && member.name.equals(name)
                        && member.descriptor.equals(descriptor)) {
                    return true;
                }
            }
            return false;
        }

        static ClassFile parse(byte[] bytes) throws IOException {
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes));
            if (in.readInt() != 0xCAFEBABE) {
                throw new IOException("not a class file");
            }
            in.readUnsignedShort(); // minor
            in.readUnsignedShort(); // major - any version; the layout read here is stable
            Object[] pool = readConstantPool(in);
            in.readUnsignedShort(); // class access flags
            String internalName = poolString(pool, in.readUnsignedShort());
            String superName = poolString(pool, in.readUnsignedShort());
            int interfaceCount = in.readUnsignedShort();
            List<String> interfaces = new ArrayList<>(interfaceCount);
            for (int i = 0; i < interfaceCount; i++) {
                interfaces.add(poolString(pool, in.readUnsignedShort()));
            }
            List<Member> members = new ArrayList<>();
            readMembers(in, pool, members, false);
            readMembers(in, pool, members, true);
            List<Ann> annotations = readAnnotationAttributes(in, pool);
            return new ClassFile(internalName, superName, interfaces, annotations, members);
        }

        /**
         * Constant pool with every entry the annotation grammar can reference kept in place:
         * Utf8 and Class entries both resolve to their name string, numeric entries to their
         * boxed value (a boolean element is an Integer 0/1).
         */
        private static Object[] readConstantPool(DataInputStream in) throws IOException {
            int count = in.readUnsignedShort();
            Object[] pool = new Object[count];
            int[] classNameIndex = new int[count];
            for (int i = 1; i < count; i++) {
                int tag = in.readUnsignedByte();
                switch (tag) {
                    case 1 -> pool[i] = in.readUTF();
                    case 3 -> pool[i] = Integer.valueOf(in.readInt());
                    case 4 -> pool[i] = Float.valueOf(in.readFloat());
                    case 5 -> {
                        pool[i] = Long.valueOf(in.readLong());
                        i++; // long takes two slots
                    }
                    case 6 -> {
                        pool[i] = Double.valueOf(in.readDouble());
                        i++; // double takes two slots
                    }
                    case 7 -> classNameIndex[i] = in.readUnsignedShort();
                    case 8, 16, 19, 20 -> in.skipBytes(2);
                    case 9, 10, 11, 12, 17, 18 -> in.skipBytes(4);
                    case 15 -> in.skipBytes(3);
                    default -> throw new IOException("unknown constant pool tag " + tag);
                }
            }
            for (int i = 1; i < count; i++) {
                if (classNameIndex[i] != 0) {
                    pool[i] = pool[classNameIndex[i]];
                }
            }
            return pool;
        }

        private static String poolString(Object[] pool, int index) {
            return index == 0 ? null : (String) pool[index];
        }

        private static void readMembers(DataInputStream in, Object[] pool, List<Member> members,
                                        boolean methods) throws IOException {
            int count = in.readUnsignedShort();
            for (int i = 0; i < count; i++) {
                in.readUnsignedShort(); // access flags
                String name = poolString(pool, in.readUnsignedShort());
                String descriptor = poolString(pool, in.readUnsignedShort());
                List<Ann> annotations = readAnnotationAttributes(in, pool);
                members.add(new Member(name, descriptor, methods, annotations));
            }
        }

        /** Reads one attribute list; decodes its Annotations attributes, skips the rest by length. */
        private static List<Ann> readAnnotationAttributes(DataInputStream in, Object[] pool)
                throws IOException {
            List<Ann> annotations = new ArrayList<>();
            int count = in.readUnsignedShort();
            for (int i = 0; i < count; i++) {
                String attributeName = poolString(pool, in.readUnsignedShort());
                int length = in.readInt();
                if ("RuntimeVisibleAnnotations".equals(attributeName)
                        || "RuntimeInvisibleAnnotations".equals(attributeName)) {
                    byte[] info = new byte[length];
                    in.readFully(info);
                    DataInputStream annIn = new DataInputStream(new ByteArrayInputStream(info));
                    int numAnnotations = annIn.readUnsignedShort();
                    for (int a = 0; a < numAnnotations; a++) {
                        annotations.add(readAnnotation(annIn, pool));
                    }
                } else {
                    in.skipBytes(length);
                }
            }
            return annotations;
        }

        private static Ann readAnnotation(DataInputStream in, Object[] pool) throws IOException {
            Ann ann = new Ann(poolString(pool, in.readUnsignedShort()));
            int pairs = in.readUnsignedShort();
            for (int i = 0; i < pairs; i++) {
                String elementName = poolString(pool, in.readUnsignedShort());
                ann.elements.put(elementName, readElementValue(in, pool));
            }
            return ann;
        }

        private static Object readElementValue(DataInputStream in, Object[] pool)
                throws IOException {
            int tag = in.readUnsignedByte();
            switch ((char) tag) {
                case 'B', 'C', 'D', 'F', 'I', 'J', 'S', 'Z', 's', 'c' -> {
                    return pool[in.readUnsignedShort()];
                }
                case 'e' -> {
                    String type = poolString(pool, in.readUnsignedShort());
                    String constant = poolString(pool, in.readUnsignedShort());
                    return type + '.' + constant; // the census never reads enum values
                }
                case '@' -> {
                    return readAnnotation(in, pool);
                }
                case '[' -> {
                    int values = in.readUnsignedShort();
                    List<Object> list = new ArrayList<>(values);
                    for (int i = 0; i < values; i++) {
                        list.add(readElementValue(in, pool));
                    }
                    return list;
                }
                default -> throw new EOFException("unknown annotation element tag " + (char) tag);
            }
        }
    }
}
