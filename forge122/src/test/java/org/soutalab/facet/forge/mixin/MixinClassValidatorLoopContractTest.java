package org.soutalab.facet.forge.mixin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;

/**
 * The boot-time mixin folder scan walked its {@code Files.find} result and
 * probed each class's invisible annotations with stream pipelines. Plain
 * loops now do both: same walk order, same first-match short-circuit, and
 * the same shapes (null annotation list, null descriptor, null element)
 * behave exactly as the stream versions did.
 */
class MixinClassValidatorLoopContractTest {

    private static final String MIXIN_DESC = "Lorg/spongepowered/asm/mixin/Mixin;";

    private static byte[] classBytes(String internalName, boolean mixin) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC, internalName, null, "java/lang/Object", null);
        if (mixin) {
            writer.visitAnnotation(MIXIN_DESC, false).visitEnd();
        }
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static void write(Path root, String relative, byte[] bytes) throws IOException {
        Path file = root.resolve(relative);
        Files.createDirectories(file.getParent());
        Files.write(file, bytes);
    }

    private static ClassNode nodeWith(String... descs) {
        ClassNode node = new ClassNode();
        node.invisibleAnnotations = new ArrayList<>();
        for (String desc : descs) {
            node.invisibleAnnotations.add(new AnnotationNode(desc));
        }
        return node;
    }

    @Test
    void scanFindsNestedMixinsAndSkipsTheRest(@TempDir Path root) throws IOException {
        write(root, "AMixin.class", classBytes("AMixin", true));
        write(root, "sub/deep/BMixin.class", classBytes("sub/deep/BMixin", true));
        write(root, "Plain.class", classBytes("Plain", false));
        write(root, "notes.txt", classBytes("Notes", true));
        write(root, "Broken.class", new byte[] {1, 2, 3});

        List<String> found = MixinClassValidator.scanMixinFolder(root);

        assertEquals(java.util.Set.of("AMixin", "sub.deep.BMixin"), new java.util.HashSet<>(found),
                found.toString());
        assertEquals(2, found.size(), found.toString());
    }

    @Test
    void scanOfMissingFolderReturnsEmpty(@TempDir Path root) {
        assertEquals(List.of(), MixinClassValidator.scanMixinFolder(root.resolve("nope")));
    }

    @Test
    void annotationProbeMatchesTheOriginalStreamExpression() {
        Random random = new Random(0x1822L);
        String[] pool = {MIXIN_DESC, "Lorg/other/Thing;", "", MIXIN_DESC.toLowerCase()};
        for (int trial = 0; trial < 500; trial++) {
            int count = random.nextInt(6);
            String[] descs = new String[count];
            for (int i = 0; i < count; i++) {
                descs[i] = pool[random.nextInt(pool.length)];
            }
            ClassNode node = nodeWith(descs);
            boolean expected = node.invisibleAnnotations.stream()
                    .anyMatch(annotation -> annotation.desc.equals(MIXIN_DESC));
            assertEquals(expected, MixinClassValidator.isMixinClass(node),
                    java.util.Arrays.toString(descs));
        }
    }

    @Test
    void annotationProbeKeepsNullShapesAndShortCircuit() {
        ClassNode noAnnotations = new ClassNode();
        noAnnotations.invisibleAnnotations = null;
        assertFalse(MixinClassValidator.isMixinClass(noAnnotations));
        assertFalse(MixinClassValidator.isMixinClass(nodeWith()));
        assertTrue(MixinClassValidator.isMixinClass(nodeWith("Lorg/other/Thing;", MIXIN_DESC)));

        ClassNode mixinThenNull = nodeWith(MIXIN_DESC);
        mixinThenNull.invisibleAnnotations.add(null);
        assertTrue(MixinClassValidator.isMixinClass(mixinThenNull));

        assertThrows(NullPointerException.class,
                () -> MixinClassValidator.isMixinClass(nodeWith(new String[] {null})));

        ClassNode nullThenMixin = nodeWith();
        nullThenMixin.invisibleAnnotations.add(null);
        nullThenMixin.invisibleAnnotations.add(new AnnotationNode(MIXIN_DESC));
        assertThrows(NullPointerException.class,
                () -> MixinClassValidator.isMixinClass(nullThenMixin));
    }
}
