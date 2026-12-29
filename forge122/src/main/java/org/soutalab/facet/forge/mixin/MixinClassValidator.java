package org.soutalab.facet.forge.mixin;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.stream.Stream;

public class MixinClassValidator {
    private static final String MIXIN_DESC = "Lorg/spongepowered/asm/mixin/Mixin;";
    private static final byte[] MIXIN_DESC_BYTES = MIXIN_DESC.getBytes(StandardCharsets.US_ASCII);
    // 'w' occurs once in MIXIN_DESC, at this offset; the guard scan anchors on it.
    private static final int MIXIN_DESC_ANCHOR_OFFSET = MIXIN_DESC.indexOf('w');

    /**
     * Walks {@code packageRoot} recursively and returns the relative dot-separated class names
     * (without {@code .class} suffix) for every class that carries a {@code @Mixin} annotation.
     */
    public static List<String> scanMixinFolder(Path packageRoot) {
        List<String> mixins = new ArrayList<>();
        try (Stream<Path> stream = Files.find(packageRoot, Integer.MAX_VALUE,
                (path, attrs) -> attrs.isRegularFile() && path.getFileName().toString().endsWith(".class"))) {
            Iterator<Path> paths = stream.iterator();
            while (paths.hasNext()) {
                Path path = paths.next().toAbsolutePath();
                if (isMixinClass(path)) {
                    mixins.add(classifyMixin(packageRoot, path));
                }
            }
        } catch (IOException e) {
            e.printStackTrace();
        }
        return mixins;
    }

    private static String classifyMixin(Path baseFolder, Path path) {
        try {
            String className = baseFolder.relativize(path).toString().replace('/', '.').replace('\\', '.');
            return className.substring(0, className.length() - 6);
        } catch (RuntimeException e) {
            throw new IllegalStateException("Error relativizing " + path + " to " + baseFolder, e);
        }
    }

    public static boolean isMixinClass(Path classPath) {
        byte[] bytecode;

        try {
            bytecode = Files.readAllBytes(classPath);
        } catch (IOException e) {
            e.printStackTrace();
            return false;
        }

        // A @Mixin annotation's descriptor is a constant-pool Utf8 entry, so its
        // bytes are present verbatim in any class that carries one. When they are
        // absent the ASM parse cannot find the annotation and is skipped; when
        // they are present (annotation, or the same text elsewhere) the parse
        // below decides exactly as before.
        if (!containsMixinDescriptor(bytecode)) {
            return false;
        }

        try {
            return isMixinClass(fromBytecode(bytecode));
        } catch (RuntimeException e) {
            // ASM throws on a truncated or malformed class and on a class-file version it does
            // not know. One such file must not hide the other mixins in the package.
            System.err.println("[Facet] Skipping unreadable class file " + classPath + ": " + e);
            return false;
        }
    }

    static boolean containsMixinDescriptor(byte[] bytecode) {
        int lastStart = bytecode.length - MIXIN_DESC_BYTES.length;
        for (int i = MIXIN_DESC_ANCHOR_OFFSET; i <= lastStart + MIXIN_DESC_ANCHOR_OFFSET; i++) {
            if (bytecode[i] == 'w' && Arrays.equals(bytecode, i - MIXIN_DESC_ANCHOR_OFFSET,
                    i - MIXIN_DESC_ANCHOR_OFFSET + MIXIN_DESC_BYTES.length,
                    MIXIN_DESC_BYTES, 0, MIXIN_DESC_BYTES.length)) {
                return true;
            }
        }
        return false;
    }

    public static ClassNode fromBytecode(byte[] bytecode) {
        ClassNode node = new ClassNode();
        ClassReader reader = new ClassReader(bytecode);
        reader.accept(node, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);

        return node;
    }

    public static boolean isMixinClass(ClassNode node) {
        if(node.invisibleAnnotations == null) {
            return false;
        }

        for (AnnotationNode annotation : node.invisibleAnnotations) {
            if (annotation.desc.equals(MIXIN_DESC)) {
                return true;
            }
        }
        return false;
    }
}
