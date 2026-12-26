package org.soutalab.facet.core.mcpatcher;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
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
        Objects.requireNonNull(root, "root");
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
        Objects.requireNonNull(zipPath, "zipPath");
        // Some Windows zip tools write entry names with backslash
        // separators. The directory source already reports those paths
        // with '/' (see ofDirectory), and every scanner seat splits on
        // '/', so a backslash entry listed verbatim matched no rule
        // folder and the whole pack silently scanned empty - the same
        // pack unpacked worked. Normalise the listed path to the '/'
        // form and remember the actual entry name for read(). When
        // both spellings of one path ship, the canonical '/' entry
        // wins, the same twin rule the scanners apply to case
        // spellings; a backslash directory entry (which
        // ZipEntry.isDirectory does not recognise) is skipped like a
        // '/' one.
        Map<String, String> actualByListed = new LinkedHashMap<>();
        try (ZipFile zip = new ZipFile(zipPath.toFile())) {
            Enumeration<? extends ZipEntry> en = zip.entries();
            while (en.hasMoreElements()) {
                ZipEntry e = en.nextElement();
                String listed = e.getName().replace('\\', '/');
                if (e.isDirectory() || listed.endsWith("/")) {
                    continue;
                }
                String kept = actualByListed.get(listed);
                if (kept == null || (!kept.equals(listed) && e.getName().equals(listed))) {
                    actualByListed.put(listed, e.getName());
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException("cannot enumerate pack zip " + zipPath, e);
        }
        List<String> listedPaths = List.copyOf(actualByListed.keySet());
        Map<String, String> actual = Map.copyOf(actualByListed);
        return new PackResourceSource() {
            @Override
            public List<String> paths() {
                return listedPaths;
            }

            @Override
            public byte[] read(String path) throws IOException {
                try (ZipFile zip = new ZipFile(zipPath.toFile())) {
                    ZipEntry e = zip.getEntry(actual.getOrDefault(path, path));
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
        Objects.requireNonNull(files, "files");
        // Clone each array in, matching the clone read() hands out:
        // copying only the map left the source sharing the caller's
        // arrays, so a caller reusing or mutating a buffer after
        // construction silently rewrote the pack's bytes.
        Map<String, byte[]> copy = new TreeMap<>();
        files.forEach((path, bytes) -> copy.put(
                Objects.requireNonNull(path, "files key"),
                bytes == null ? null : bytes.clone()));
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
