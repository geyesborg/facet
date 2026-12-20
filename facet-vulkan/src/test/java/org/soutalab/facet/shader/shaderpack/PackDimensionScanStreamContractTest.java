package org.soutalab.facet.shader.shaderpack;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.nio.channels.AsynchronousFileChannel;
import java.nio.channels.FileChannel;
import java.nio.channels.SeekableByteChannel;
import java.nio.file.AccessMode;
import java.nio.file.CopyOption;
import java.nio.file.DirectoryStream;
import java.nio.file.FileStore;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.OpenOption;
import java.nio.file.Path;
import java.nio.file.WatchEvent;
import java.nio.file.WatchKey;
import java.nio.file.WatchService;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileAttribute;
import java.nio.file.attribute.FileAttributeView;
import java.nio.file.attribute.UserPrincipalLookupService;
import java.nio.file.spi.FileSystemProvider;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The legacy dimension-folder scan (a pack with no dimension.properties gets
 * its {@code world<ID>} folders discovered by listing the shaders directory)
 * must close the directory stream it opens. {@code Files.list} keeps the
 * underlying directory handle open until the returned stream is closed;
 * leaving it to the cleaner leaks one handle per pack load and, on Windows,
 * pins the pack directory against rename/delete while it leaks.
 *
 * The pack loads through a {@link FileSystemProvider} wrapper that counts
 * every directory stream it opens and every one that is closed: the real
 * {@code ShaderPack} load path runs end to end on the default filesystem,
 * and the test then judges by the counted state.
 */
class PackDimensionScanStreamContractTest {

    private static final String SIMPLE_VSH = """
            #version 120
            void main() {
                gl_Position = ftransform();
            }
            """;

    private static final String SIMPLE_FSH = """
            #version 120
            void main() {
                gl_FragData[0] = vec4(1.0);
            }
            """;

    @Test
    void legacyDimensionScanClosesEveryDirectoryStreamItOpens(@TempDir Path shaders) throws IOException {
        writeProgram(shaders, null);
        writeProgram(shaders, "world0");
        writeProgram(shaders, "world-1");

        CountingFileSystemProvider provider = new CountingFileSystemProvider();
        Path tracked = provider.wrap(shaders);

        ShaderPack pack = new ShaderPack(tracked, Map.of(), List.of());

        // The legacy scan ran and found the folders (it is the only place the
        // pack root listing feeds world<ID> discovery).
        assertEquals("world0", pack.folderForDimension("overworld"),
                "the legacy scan must still resolve the overworld folder");
        assertEquals("world-1", pack.folderForDimension("minecraft:the_nether"),
                "the legacy scan must still resolve the nether folder");
        assertTrue(provider.openedOn(shaders) >= 1,
                "the load must actually have listed the pack root directory");
        assertEquals(provider.openCount(), provider.closedCount(),
                "every directory stream opened while loading the pack must be closed");
    }

    private static void writeProgram(Path shaders, String folder) throws IOException {
        Path dir = folder == null ? shaders : shaders.resolve(folder);
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("final.vsh"), SIMPLE_VSH);
        Files.writeString(dir.resolve("final.fsh"), SIMPLE_FSH);
    }

    private record OpenedStream(Path directory, AtomicBoolean closed) {}

    /** Counts directory streams so the test can tell an unclosed scan listing apart from a closed one. */
    private static final class CountingFileSystemProvider extends FileSystemProvider {
        private final FileSystemProvider delegate = FileSystems.getDefault().provider();
        private final FileSystem delegateFs = FileSystems.getDefault();
        private final ForwardingFileSystem fs = new ForwardingFileSystem(this, delegateFs);
        private final ConcurrentLinkedQueue<OpenedStream> opens = new ConcurrentLinkedQueue<>();

        Path wrap(Path path) {
            return path == null ? null : new ForwardingPath(fs, path);
        }

        private Path unwrap(Path path) {
            return path instanceof ForwardingPath forwarding ? forwarding.delegate : path;
        }

        int openCount() {
            return opens.size();
        }

        long closedCount() {
            return opens.stream().filter(open -> open.closed().get()).count();
        }

        long openedOn(Path realDirectory) {
            return opens.stream().filter(open -> open.directory().equals(realDirectory)).count();
        }

        @Override
        public String getScheme() {
            return delegate.getScheme();
        }

        @Override
        public FileSystem newFileSystem(URI uri, Map<String, ?> env) throws IOException {
            return new ForwardingFileSystem(this, delegate.newFileSystem(uri, env));
        }

        @Override
        public FileSystem newFileSystem(Path path, Map<String, ?> env) throws IOException {
            return new ForwardingFileSystem(this, delegate.newFileSystem(unwrap(path), env));
        }

        @Override
        public FileSystem getFileSystem(URI uri) {
            return fs;
        }

        @Override
        public Path getPath(URI uri) {
            return wrap(delegate.getPath(uri));
        }

        @Override
        public SeekableByteChannel newByteChannel(Path path, Set<? extends OpenOption> options,
                FileAttribute<?>... attrs) throws IOException {
            return delegate.newByteChannel(unwrap(path), options, attrs);
        }

        @Override
        public DirectoryStream<Path> newDirectoryStream(Path dir, DirectoryStream.Filter<? super Path> filter)
                throws IOException {
            Path realDir = unwrap(dir);
            DirectoryStream<Path> inner = delegate.newDirectoryStream(realDir, entry -> filter.accept(wrap(entry)));
            OpenedStream opened = new OpenedStream(realDir, new AtomicBoolean(false));
            opens.add(opened);
            return new DirectoryStream<>() {
                @Override
                public Iterator<Path> iterator() {
                    Iterator<Path> iterator = inner.iterator();
                    return new Iterator<>() {
                        @Override
                        public boolean hasNext() {
                            return iterator.hasNext();
                        }

                        @Override
                        public Path next() {
                            return wrap(iterator.next());
                        }
                    };
                }

                @Override
                public void close() throws IOException {
                    opened.closed().set(true);
                    inner.close();
                }
            };
        }

        @Override
        public InputStream newInputStream(Path path, OpenOption... options) throws IOException {
            return delegate.newInputStream(unwrap(path), options);
        }

        @Override
        public OutputStream newOutputStream(Path path, OpenOption... options) throws IOException {
            return delegate.newOutputStream(unwrap(path), options);
        }

        @Override
        public FileChannel newFileChannel(Path path, Set<? extends OpenOption> options,
                FileAttribute<?>... attrs) throws IOException {
            return delegate.newFileChannel(unwrap(path), options, attrs);
        }

        @Override
        public AsynchronousFileChannel newAsynchronousFileChannel(Path path, Set<? extends OpenOption> options,
                ExecutorService executor, FileAttribute<?>... attrs) throws IOException {
            return delegate.newAsynchronousFileChannel(unwrap(path), options, executor, attrs);
        }

        @Override
        public void createDirectory(Path dir, FileAttribute<?>... attrs) throws IOException {
            delegate.createDirectory(unwrap(dir), attrs);
        }

        @Override
        public void createLink(Path link, Path existing) throws IOException {
            delegate.createLink(unwrap(link), unwrap(existing));
        }

        @Override
        public void createSymbolicLink(Path link, Path target, FileAttribute<?>... attrs) throws IOException {
            delegate.createSymbolicLink(unwrap(link), unwrap(target), attrs);
        }

        @Override
        public Path readSymbolicLink(Path link) throws IOException {
            return wrap(delegate.readSymbolicLink(unwrap(link)));
        }

        @Override
        public void delete(Path path) throws IOException {
            delegate.delete(unwrap(path));
        }

        @Override
        public boolean deleteIfExists(Path path) throws IOException {
            return delegate.deleteIfExists(unwrap(path));
        }

        @Override
        public void copy(Path source, Path target, CopyOption... options) throws IOException {
            delegate.copy(unwrap(source), unwrap(target), options);
        }

        @Override
        public void move(Path source, Path target, CopyOption... options) throws IOException {
            delegate.move(unwrap(source), unwrap(target), options);
        }

        @Override
        public boolean isSameFile(Path path, Path path2) throws IOException {
            return delegate.isSameFile(unwrap(path), unwrap(path2));
        }

        @Override
        public boolean isHidden(Path path) throws IOException {
            return delegate.isHidden(unwrap(path));
        }

        @Override
        public FileStore getFileStore(Path path) throws IOException {
            return delegate.getFileStore(unwrap(path));
        }

        @Override
        public void checkAccess(Path path, AccessMode... modes) throws IOException {
            delegate.checkAccess(unwrap(path), modes);
        }

        @Override
        public <V extends FileAttributeView> V getFileAttributeView(Path path, Class<V> type,
                LinkOption... options) {
            return delegate.getFileAttributeView(unwrap(path), type, options);
        }

        @Override
        public <A extends BasicFileAttributes> A readAttributes(Path path, Class<A> type,
                LinkOption... options) throws IOException {
            return delegate.readAttributes(unwrap(path), type, options);
        }

        @Override
        public Map<String, Object> readAttributes(Path path, String attributes, LinkOption... options)
                throws IOException {
            return delegate.readAttributes(unwrap(path), attributes, options);
        }

        @Override
        public void setAttribute(Path path, String attribute, Object value, LinkOption... options)
                throws IOException {
            delegate.setAttribute(unwrap(path), attribute, value, options);
        }
    }

    private static final class ForwardingFileSystem extends FileSystem {
        private final CountingFileSystemProvider owner;
        private final FileSystem delegate;

        ForwardingFileSystem(CountingFileSystemProvider owner, FileSystem delegate) {
            this.owner = owner;
            this.delegate = delegate;
        }

        @Override
        public FileSystemProvider provider() {
            return owner;
        }

        @Override
        public String getSeparator() {
            return delegate.getSeparator();
        }

        @Override
        public Iterable<Path> getRootDirectories() {
            List<Path> roots = new ArrayList<>();
            delegate.getRootDirectories().forEach(root -> roots.add(owner.wrap(root)));
            return roots;
        }

        @Override
        public Iterable<FileStore> getFileStores() {
            return delegate.getFileStores();
        }

        @Override
        public Set<String> supportedFileAttributeViews() {
            return delegate.supportedFileAttributeViews();
        }

        @Override
        public Path getPath(String first, String... more) {
            return owner.wrap(delegate.getPath(first, more));
        }

        @Override
        public java.nio.file.PathMatcher getPathMatcher(String syntaxAndPattern) {
            return delegate.getPathMatcher(syntaxAndPattern);
        }

        @Override
        public UserPrincipalLookupService getUserPrincipalLookupService() {
            return delegate.getUserPrincipalLookupService();
        }

        @Override
        public WatchService newWatchService() throws IOException {
            return delegate.newWatchService();
        }

        @Override
        public boolean isOpen() {
            return delegate.isOpen();
        }

        @Override
        public boolean isReadOnly() {
            return delegate.isReadOnly();
        }

        @Override
        public void close() {
            // A counting view over the default filesystem: nothing to close.
        }
    }

    private static final class ForwardingPath implements Path {
        private final ForwardingFileSystem fs;
        final Path delegate;

        ForwardingPath(ForwardingFileSystem fs, Path delegate) {
            this.fs = fs;
            this.delegate = delegate;
        }

        private Path wrap(Path path) {
            return fs.provider() instanceof CountingFileSystemProvider counting
                    ? counting.wrap(path)
                    : path;
        }

        private Path unwrap(Path path) {
            return path instanceof ForwardingPath forwarding ? forwarding.delegate : path;
        }

        @Override
        public FileSystem getFileSystem() {
            return fs;
        }

        @Override
        public boolean isAbsolute() {
            return delegate.isAbsolute();
        }

        @Override
        public Path getRoot() {
            return wrap(delegate.getRoot());
        }

        @Override
        public Path getFileName() {
            return wrap(delegate.getFileName());
        }

        @Override
        public Path getParent() {
            return wrap(delegate.getParent());
        }

        @Override
        public int getNameCount() {
            return delegate.getNameCount();
        }

        @Override
        public Path getName(int index) {
            return wrap(delegate.getName(index));
        }

        @Override
        public Path subpath(int beginIndex, int endIndex) {
            return wrap(delegate.subpath(beginIndex, endIndex));
        }

        @Override
        public boolean startsWith(Path other) {
            return delegate.startsWith(unwrap(other));
        }

        @Override
        public boolean endsWith(Path other) {
            return delegate.endsWith(unwrap(other));
        }

        @Override
        public Path normalize() {
            return wrap(delegate.normalize());
        }

        @Override
        public Path resolve(Path other) {
            return wrap(delegate.resolve(unwrap(other)));
        }

        @Override
        public Path relativize(Path other) {
            return wrap(delegate.relativize(unwrap(other)));
        }

        @Override
        public URI toUri() {
            return delegate.toUri();
        }

        @Override
        public Path toAbsolutePath() {
            return wrap(delegate.toAbsolutePath());
        }

        @Override
        public Path toRealPath(LinkOption... options) throws IOException {
            return wrap(delegate.toRealPath(options));
        }

        @Override
        public java.io.File toFile() {
            return delegate.toFile();
        }

        @Override
        public WatchKey register(WatchService watcher, WatchEvent.Kind<?>[] events,
                WatchEvent.Modifier... modifiers) throws IOException {
            return delegate.register(watcher, events, modifiers);
        }

        @Override
        public Iterator<Path> iterator() {
            Iterator<Path> iterator = delegate.iterator();
            return new Iterator<>() {
                @Override
                public boolean hasNext() {
                    return iterator.hasNext();
                }

                @Override
                public Path next() {
                    return wrap(iterator.next());
                }
            };
        }

        @Override
        public int compareTo(Path other) {
            return delegate.compareTo(unwrap(other));
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof ForwardingPath forwarding && delegate.equals(forwarding.delegate);
        }

        @Override
        public int hashCode() {
            return delegate.hashCode();
        }

        @Override
        public String toString() {
            return delegate.toString();
        }
    }
}
