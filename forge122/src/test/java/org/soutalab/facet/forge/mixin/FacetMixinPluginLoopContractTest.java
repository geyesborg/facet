package org.soutalab.facet.forge.mixin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Random;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;

/**
 * Boot discovery in {@link FacetMixinPlugin#getMixins()} used to resolve
 * the package root through a single-element stream pipeline and collect
 * the companion mixins through map/filter/map/forEach stages over a
 * {@code Files.find} walk. Both are plain code now; the discovered set
 * must be exactly what the stream version collected - every readable
 * {@code @Mixin} class file under the root, classified by relative name,
 * and nothing else.
 */
class FacetMixinPluginLoopContractTest {

    private static byte[] classBytes(String internalName, boolean mixin) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC, internalName, null, "java/lang/Object", null);
        if (mixin) {
            writer.visitAnnotation("Lorg/spongepowered/asm/mixin/Mixin;", false).visitEnd();
        }
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static void write(Path root, String relative, byte[] bytes) throws IOException {
        Path file = root.resolve(relative);
        Files.createDirectories(file.getParent());
        Files.write(file, bytes);
    }

    /** The stream pipeline this replaced, kept as the oracle. */
    private static Set<String> streamOracle(Path rootPath) throws IOException {
        Set<String> possible = new HashSet<>();
        try (java.util.stream.Stream<Path> mixinStream = Files.find(rootPath, Integer.MAX_VALUE,
                (path, attrs) -> attrs.isRegularFile() && path.getFileName().toString().endsWith(".class"))) {
            mixinStream
                    .map(Path::toAbsolutePath)
                    .filter(MixinClassValidator::isMixinClass)
                    .map(path -> rootPath.relativize(path).toString()
                            .replace('/', '.').replace('\\', '.'))
                    .map(name -> name.substring(0, name.length() - 6))
                    .forEach(possible::add);
        }
        return possible;
    }

    @Test
    void collectsNestedMixinsAndSkipsTheRest(@TempDir Path root) throws IOException {
        write(root, "core/AMixin.class", classBytes("core/AMixin", true));
        write(root, "core/deep/BMixin.class", classBytes("core/deep/BMixin", true));
        write(root, "Plain.class", classBytes("Plain", false));
        write(root, "core/Notes.txt", new byte[] {1, 2, 3});
        byte[] good = classBytes("Broken", true);
        write(root, "Broken.class", java.util.Arrays.copyOf(good, good.length / 2));

        Set<String> possible = new HashSet<>();
        FacetMixinPlugin.collectPossibleMixinClasses(root, possible);

        assertEquals(Set.of("core.AMixin", "core.deep.BMixin"), possible);
        assertEquals(streamOracle(root), possible);
    }

    @Test
    void addsToTheCallersSetWithoutClearingIt(@TempDir Path root) throws IOException {
        write(root, "AMixin.class", classBytes("AMixin", true));
        Set<String> possible = new HashSet<>(Set.of("already.Found"));

        FacetMixinPlugin.collectPossibleMixinClasses(root, possible);
        FacetMixinPlugin.collectPossibleMixinClasses(root, possible);

        assertEquals(Set.of("already.Found", "AMixin"), possible,
                "a second root (or a repeat) only ever adds, as the set collect did");
    }

    @Test
    void matchesTheStreamOracleOnRandomizedTrees(@TempDir Path root) throws IOException {
        Random random = new Random(0xFACE1L);
        for (int tree = 0; tree < 60; tree++) {
            Path dir = root.resolve("tree" + tree);
            Files.createDirectories(dir);
            int files = random.nextInt(25);
            for (int i = 0; i < files; i++) {
                String sub = switch (random.nextInt(4)) {
                    case 0 -> "";
                    case 1 -> "a/";
                    case 2 -> "a/b/";
                    default -> "c/";
                };
                boolean mixin = random.nextBoolean();
                String name = "C" + i + (mixin ? "Mixin" : "Plain");
                write(dir, sub + name + ".class", classBytes(sub + name, mixin));
                if (random.nextInt(5) == 0) {
                    write(dir, sub + "junk" + i + ".class", new byte[] {(byte) i, 2, 3});
                }
            }
            Set<String> possible = new HashSet<>();
            FacetMixinPlugin.collectPossibleMixinClasses(dir, possible);
            assertEquals(streamOracle(dir), possible, "tree " + tree);
        }
    }

    @Test
    void aMissingRootStillThrowsForTheCallersFallback(@TempDir Path root) {
        // getMixins catches this IOException per root and carries on to
        // the empty-discovery check, exactly as the stream version's
        // Files.find failure behaved.
        assertThrows(IOException.class, () -> FacetMixinPlugin.collectPossibleMixinClasses(
                root.resolve("no-such-folder"), new HashSet<>()));
        assertTrue(new HashSet<>().isEmpty());
    }
}
