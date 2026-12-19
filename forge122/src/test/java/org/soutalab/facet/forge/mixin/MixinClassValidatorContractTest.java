package org.soutalab.facet.forge.mixin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;

/**
 * One class file in the mixin package that cannot be read (truncated, or a
 * class-file version the bundled ASM does not know) used to throw out of the
 * folder scan, so none of the companion mixins in the package were returned.
 * Such a file is now skipped and the rest are still found.
 */
class MixinClassValidatorContractTest {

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

    @Test
    void aCorruptClassFileDoesNotHideTheOtherMixins(@TempDir Path root) throws IOException {
        write(root, "AMixin.class", classBytes("AMixin", true));
        write(root, "sub/BMixin.class", classBytes("sub/BMixin", true));
        write(root, "Plain.class", classBytes("Plain", false));
        byte[] good = classBytes("Broken", true);
        write(root, "Broken.class", java.util.Arrays.copyOf(good, good.length / 2));
        write(root, "Junk.class", new byte[] {1, 2, 3, 4, 5, 6, 7, 8, 9, 10});
        write(root, "Empty.class", new byte[0]);

        List<String> found = MixinClassValidator.scanMixinFolder(root);

        assertEquals(java.util.Set.of("AMixin", "sub.BMixin"), new java.util.HashSet<>(found), found.toString());
    }

    @Test
    void aClassFileVersionTheReaderDoesNotKnowIsSkipped(@TempDir Path root) throws IOException {
        byte[] future = classBytes("Future", true);
        future[6] = 0x7f;
        future[7] = 0x7f;
        write(root, "Future.class", future);
        write(root, "AMixin.class", classBytes("AMixin", true));

        assertEquals(List.of("AMixin"), MixinClassValidator.scanMixinFolder(root));
        assertFalse(MixinClassValidator.isMixinClass(root.resolve("Future.class")));
    }

    @Test
    void readableClassesAreClassifiedAsBefore(@TempDir Path root) throws IOException {
        write(root, "AMixin.class", classBytes("AMixin", true));
        write(root, "Plain.class", classBytes("Plain", false));

        assertTrue(MixinClassValidator.isMixinClass(root.resolve("AMixin.class")));
        assertFalse(MixinClassValidator.isMixinClass(root.resolve("Plain.class")));
        assertFalse(MixinClassValidator.isMixinClass(root.resolve("Missing.class")));
    }
}
