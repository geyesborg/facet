package org.soutalab.facet.forge.mixin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Random;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;

/**
 * Boot-time mixin discovery probes every {@code .class} file under the scan
 * roots with a full ASM parse, even though only a class whose constant pool
 * holds the {@code @Mixin} descriptor bytes can carry the annotation. The
 * descriptor guard skips the parse when those bytes are absent; the filename
 * never decides, and a class that merely mentions the descriptor text is
 * still parsed and still refused.
 */
class MixinClassValidatorDescriptorGuardContractTest {

    private static final String MIXIN_DESC = "Lorg/spongepowered/asm/mixin/Mixin;";

    private static byte[] classBytes(String internalName, boolean mixin, boolean visible,
            boolean descInString) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC, internalName, null, "java/lang/Object", null);
        if (mixin) {
            writer.visitAnnotation(MIXIN_DESC, visible).visitEnd();
        }
        if (descInString) {
            writer.visitField(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC | Opcodes.ACC_FINAL,
                    "S", "Ljava/lang/String;", null, MIXIN_DESC).visitEnd();
        }
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static void write(Path root, String relative, byte[] bytes) throws IOException {
        Path file = root.resolve(relative);
        Files.createDirectories(file.getParent());
        Files.write(file, bytes);
    }

    @Test
    void guardFindsTheDescriptorBytesWhereverTheySit() {
        byte[] desc = MIXIN_DESC.getBytes(StandardCharsets.US_ASCII);
        assertTrue(MixinClassValidator.containsMixinDescriptor(desc));
        assertFalse(MixinClassValidator.containsMixinDescriptor(new byte[0]));
        assertFalse(MixinClassValidator.containsMixinDescriptor(
                "Lorg/spongepowered/asm/mixin/MixiX;".getBytes(StandardCharsets.US_ASCII)));

        Random random = new Random(0x1822L);
        for (int trial = 0; trial < 2000; trial++) {
            byte[] bytes = new byte[random.nextInt(300)];
            random.nextBytes(bytes);
            boolean planted = random.nextBoolean() && bytes.length >= desc.length;
            if (planted) {
                int at = random.nextInt(bytes.length - desc.length + 1);
                System.arraycopy(desc, 0, bytes, at, desc.length);
            }
            boolean expected = new String(bytes, StandardCharsets.ISO_8859_1).contains(MIXIN_DESC);
            assertEquals(expected, MixinClassValidator.containsMixinDescriptor(bytes),
                    "trial " + trial);
        }
    }

    @Test
    void scanStillDecidesByAnnotationNotFilename(@TempDir Path root) throws IOException {
        // A mixin whose file name does not end in Mixin.class is still found.
        write(root, "Helper.class", classBytes("Helper", true, false, false));
        write(root, "sub/ThingMixin.class", classBytes("sub/ThingMixin", true, false, false));
        // Descriptor text in a string constant is not an annotation.
        write(root, "Ref.class", classBytes("Ref", false, false, true));
        // A visible @Mixin is not the invisible annotation discovery reads.
        write(root, "Visible.class", classBytes("Visible", true, true, false));
        write(root, "Plain.class", classBytes("Plain", false, false, false));
        write(root, "Broken.class", new byte[] {1, 2, 3});

        List<String> found = MixinClassValidator.scanMixinFolder(root);

        assertEquals(Set.of("Helper", "sub.ThingMixin"), new java.util.HashSet<>(found),
                found.toString());
        assertEquals(2, found.size(), found.toString());
    }
}
