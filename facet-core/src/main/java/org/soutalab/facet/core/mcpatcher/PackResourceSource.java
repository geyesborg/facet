package org.soutalab.facet.core.mcpatcher;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Read access to one resource pack's file tree, abstracted so the
 * MCPatcher pack scanner (MP-11) does not care whether the pack lives in a
 * directory, a zip, or a test fixture map.
 *
 * <p>Paths are pack-relative, {@code /}-separated, with no leading slash
 * (for example {@code assets/minecraft/mcpatcher/ctm/glass.properties}).
 * This is Facet's own seat shape — the grammar only fixes the directory
 * layout under {@code assets/<namespace>/}; how a pack is enumerated is
 * the loader's business.</p>
 */
public interface PackResourceSource {

    /** Every file path in the pack, in any order (the scanner sorts). */
    List<String> paths();

    /** File bytes, or {@code null} when the path is absent. */
    byte[] read(String path) throws IOException;

    /** A pack unpacked on disk. */
    static PackResourceSource ofDirectory(Path root) {
        return new PackResourceSource() {
            @Override
            public List<String> paths() {
                List<String> out = new ArrayList<>();
                try (Stream<Path> walk = Files.walk(root)) {
                    walk.filter(Files::isRegularFile).forEach(p ->
                            out.add(root.relativize(p).toString().replace('\\', '/')));
                } catch (IOException e) {
                    throw new UncheckedIOException("cannot enumerate pack directory " + root, e);
                }
                return out;
            }

            @Override
            public byte[] read(String path) throws IOException {
                Path p = root.resolve(path);
                return Files.isRegularFile(p) ? Files.readAllBytes(p) : null;
            }
        };
    }

    /** A zipped pack ({@code .zip} resource pack). Entries are listed eagerly. */
    static PackResourceSource ofZip(Path zipPath) {
        List<String> names = new ArrayList<>();
        try (ZipFile zip = new ZipFile(zipPath.toFile())) {
            Enumeration<? extends ZipEntry> en = zip.entries();
            while (en.hasMoreElements()) {
                ZipEntry e = en.nextElement();
                if (!e.isDirectory()) {
                    names.add(e.getName());
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException("cannot enumerate pack zip " + zipPath, e);
        }
        List<String> listed = List.copyOf(names);
        return new PackResourceSource() {
            @Override
            public List<String> paths() {
                return listed;
            }

            @Override
            public byte[] read(String path) throws IOException {
                try (ZipFile zip = new ZipFile(zipPath.toFile())) {
                    ZipEntry e = zip.getEntry(path);
                    if (e == null || e.isDirectory()) {
                        return null;
                    }
                    try (InputStream in = zip.getInputStream(e)) {
                        return in.readAllBytes();
                    }
                }
            }
        };
    }

    /** An in-memory pack; the shape tests and embedded fixtures use. */
    static PackResourceSource ofMap(Map<String, byte[]> files) {
        Map<String, byte[]> copy = new TreeMap<>(files);
        return new PackResourceSource() {
            @Override
            public List<String> paths() {
                return List.copyOf(copy.keySet());
            }

            @Override
            public byte[] read(String path) {
                byte[] b = copy.get(path);
                return b == null ? null : b.clone();
            }
        };
    }
}
