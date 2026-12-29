package org.soutalab.facet.forge.splash.cls;

import java.awt.AlphaComposite;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.metadata.IIOMetadata;
import javax.imageio.stream.MemoryCacheImageInputStream;
import org.w3c.dom.Node;
import com.google.gson.JsonArray;

final class ClsAssets {
    private static final int MAX_TEXT_BYTES = 256 * 1024;
    private static final int MAX_IMAGE_BYTES = 16 * 1024 * 1024;
    private static final long MAX_PIXELS = 16L * 1024 * 1024;
    private static final int MAX_FRAMES = 1000;
    static final String NAMESPACE = "customloadingscreen";
    static final String DEFAULT_FONT = "minecraft:textures/font/ascii.png";
    private static final Pattern NAMESPACE_NAME = Pattern.compile("[a-z0-9_.-]+");

    interface Defaults {
        InputStream open(String namespace, String path) throws IOException;
    }

    private final Path game;
    private final Defaults defaults;
    private final List<Path> packs = new ArrayList<>();
    private final Map<String, Animation> images = new HashMap<>();
    private long pixels;

    ClsAssets(Path game, Defaults defaults) throws IOException {
        this.game = game;
        this.defaults = defaults;
        byte[] options = read(game.resolve("options.txt"), MAX_TEXT_BYTES);
        if (options == null) return;
        String resourcePacks = resourcePacksJson(new String(options, StandardCharsets.UTF_8));
        if (resourcePacks == null) return;
        try {
            JsonArray names = ClsScreen.readJson(resourcePacks).getAsJsonArray();
            for (var name : names) {
                String fileName = name.getAsString();
                // Options carried from 1.13+ store file/<name>; vanilla 1.12.2 stores the bare name.
                if (fileName.startsWith("file/")) fileName = fileName.substring("file/".length());
                if (safe(fileName) && fileName.indexOf('/') < 0) packs.add(game.resolve("resourcepacks").resolve(fileName));
                if (packs.size() == 128) break;
            }
            Collections.reverse(packs); // Minecraft lists enabled packs from lowest to highest priority.
        } catch (IOException | RuntimeException ignored) {
            packs.clear();
        }
    }

    /**
     * The text after {@code resourcePacks:} on the first options line that
     * starts with it, or {@code null} when no line does. Lines are scanned
     * by bounds in the options text instead of splitting the whole file
     * into a line array with a copy per line, when only that one line is
     * ever read; only its remainder is copied out. Line breaks rule as
     * the {@code \R} split did: CR, LF, CRLF as one break, VT, FF, NEL,
     * LS and PS each end a line, and a leading space or a longer key
     * keeps a line from matching, exactly as the starts-with check did.
     */
    static String resourcePacksJson(String options) {
        String prefix = "resourcePacks:";
        int start = 0;
        while (true) {
            int end = start;
            while (end < options.length() && !isLineBreak(options.charAt(end))) end++;
            if (end - start >= prefix.length() && options.startsWith(prefix, start)) {
                return options.substring(start + prefix.length(), end);
            }
            if (end >= options.length()) return null;
            // CRLF is one break, not a break and an empty line.
            start = options.charAt(end) == '\r' && end + 1 < options.length()
                    && options.charAt(end + 1) == '\n' ? end + 2 : end + 1;
        }
    }

    private static boolean isLineBreak(char c) {
        return c == '\n' || c == '\r' || c == '\u000b' || c == '\f'
                || c == '\u0085' || c == '\u2028' || c == '\u2029';
    }

    String config(String path) throws IOException {
        return text(read(game.resolve("config").resolve(path), MAX_TEXT_BYTES));
    }

    String text(String namespace, String path) throws IOException {
        return text(find(namespace, path, MAX_TEXT_BYTES));
    }

    /**
     * Text beside the source it was actually read from. Two lookup
     * spellings can reach one file (the {@code config/}-strip fallback
     * below), and one spelling can reach different files as packs
     * change, so callers that must tell "same file again" from "a
     * different file" key on {@code source}, never on the spelling.
     */
    record LocatedText(String source, String text) {}

    LocatedText textLocated(String namespace, String path) throws IOException {
        Located found = findLocated(namespace, path, MAX_TEXT_BYTES);
        return found == null ? null : new LocatedText(found.source(), text(found.data()));
    }

    private record Located(String source, byte[] data) {}

    private static String text(byte[] data) {
        return data == null ? null : new String(data, StandardCharsets.UTF_8);
    }

    /**
     * The namespace of an image id: the text before its first
     * {@code :}, or {@code minecraft} when it has none. Read from
     * bounds instead of running a pattern split that allocated the
     * segment array on every uncached image lookup, only to keep the
     * two pieces either side of that first colon. An id starting
     * with the colon keeps its empty namespace, exactly as the
     * limit-2 split ruled.
     */
    static String imageNamespace(String id) {
        int colon = id.indexOf(':');
        return colon < 0 ? "minecraft" : id.substring(0, colon);
    }

    /**
     * The path of an image id: the text after its first {@code :}
     * (later colons stay in the path, as the limit-2 split kept
     * them), or the whole id when it has none.
     */
    static String imagePath(String id) {
        int colon = id.indexOf(':');
        return colon < 0 ? id : id.substring(colon + 1);
    }

    BufferedImage image(String id) throws IOException {
        List<BufferedImage> frames = frames(id);
        return frames == null ? null : frames.get(0);
    }

    /**
     * One decoded image: its frames in draw order and, in parallel,
     * how long each frame stays up. A still image is one frame; a
     * GIF frame is the whole logical screen after that frame's tile
     * is composited (below), never the raw tile.
     */
    record Animation(List<BufferedImage> frames, List<Long> delayMillis) {}

    /**
     * Every frame of an animated image (a GIF), or a one-frame list
     * for a still image; null when the id does not resolve.
     */
    List<BufferedImage> frames(String id) throws IOException {
        Animation animation = animation(id);
        return animation == null ? null : animation.frames();
    }

    /**
     * The decoded image with its per-frame delays. Each stored
     * frame counts against the same decoded-pixel budget a still
     * image always did, and the frame count is capped like the
     * slideshow's slide count, so a tiny-frame animation cannot
     * decode unbounded frames inside the pixel budget. A refusal
     * names the budget and caches nothing, so no partial frame set
     * is ever drawn.
     * <p>
     * A GIF frame as stored is usually only the changed rectangle
     * (a tile at an offset, with transparent pixels where the
     * previous frame shows through), so storing
     * {@code reader.read(index)} raw drew delta tiles stretched
     * over the element box. GIF tiles are therefore composited
     * onto a logical-screen canvas in order: the tile draws at its
     * ImageDescriptor offset with transparent pixels letting the
     * canvas show through, the stored frame is a copy of the whole
     * canvas, and the frame's disposal method then prepares the
     * canvas for the next tile - {@code none}/{@code doNotDispose}
     * keep it, {@code restoreToBackgroundColor} clears the tile
     * rectangle back to transparent (the canvas starts transparent,
     * so a partial first frame shows the splash background around
     * it, as a browser composites it; the GIF background colour
     * index is not painted), and {@code restoreToPrevious} puts
     * back the canvas as it was before the tile drew. Each stored
     * frame is logical-screen sized, so the budget counts the
     * logical screen area per frame, not the tile area: many tiny
     * tiles on a huge logical screen refuse instead of allocating
     * a canvas per frame past the budget. A tile larger than the
     * remaining budget also refuses before it is decoded, so a
     * tile extending past the logical screen cannot allocate past
     * the budget either; the canvas and the restore-to-previous
     * snapshot are the only transient copies, at most two logical
     * screens beyond the counted frames. A full-frame GIF
     * composites to exactly its decoded pixels.
     * <p>
     * Delays come from each frame's GraphicControlExtension
     * {@code delayTime} (hundredths of a second). A missing or
     * zero delay keeps the old fixed one-second step, so a
     * delay-less GIF plays exactly as it did before delays were
     * read; a one-hundredth delay is clamped to 100 ms, the
     * legacy browser floor, instead of flashing at 100 fps. Any
     * other format (and a GIF whose metadata cannot be read)
     * keeps its raw frames at the one-second step.
     */
    Animation animation(String id) throws IOException {
        if (images.containsKey(id)) return images.get(id);
        String namespace = imageNamespace(id);
        String path = imagePath(id);
        byte[] bytes = find(namespace, path, MAX_IMAGE_BYTES);
        Animation animation = null;
        if (bytes != null) {
            try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
                var readers = ImageIO.getImageReaders(input);
                if (!readers.hasNext()) throw new IOException("unknown image format");
                ImageReader reader = readers.next();
                try {
                    // Not seek-forward-only: counting an animated
                    // image's frames searches the stream, which a
                    // forward-only input refuses.
                    reader.setInput(input, false, true);
                    int count = reader.getNumImages(true);
                    if (count < 1) count = 1;
                    if (count > MAX_FRAMES) throw new IOException("image frame budget");
                    boolean gif = "gif".equalsIgnoreCase(reader.getFormatName());
                    List<GifFrame> tiles = gif ? gifFrames(reader, count) : null;
                    int logicalWidth = 0;
                    int logicalHeight = 0;
                    if (tiles != null) {
                        int[] logical = gifLogicalScreen(reader);
                        logicalWidth = logical[0];
                        logicalHeight = logical[1];
                        if (logicalWidth <= 0 || logicalHeight <= 0) {
                            // No usable LogicalScreenDescriptor: the
                            // canvas is the union of the tile extents.
                            for (GifFrame tile : tiles) {
                                logicalWidth = Math.max(logicalWidth, tile.left() + tile.width());
                                logicalHeight = Math.max(logicalHeight, tile.top() + tile.height());
                            }
                        }
                    }
                    long logicalArea = (long) logicalWidth * logicalHeight;
                    List<BufferedImage> decoded = new ArrayList<>(count);
                    List<Long> delays = new ArrayList<>(count);
                    long decodedPixels = 0;
                    BufferedImage canvas = null;
                    for (int index = 0; index < count; index++) {
                        long remaining = MAX_PIXELS - pixels - decodedPixels;
                        long tileArea = (long) reader.getWidth(index) * reader.getHeight(index);
                        long area = tiles != null ? logicalArea : tileArea;
                        if (area <= 0 || area > remaining || tileArea <= 0 || tileArea > remaining) {
                            throw new IOException("decoded image budget");
                        }
                        BufferedImage frame = reader.read(index);
                        if (frame == null) throw new IOException("undecodable image frame " + index);
                        if (tiles == null) {
                            decoded.add(frame);
                            delays.add(1000L);
                        } else {
                            GifFrame tile = tiles.get(index);
                            if (canvas == null) {
                                canvas = new BufferedImage(logicalWidth, logicalHeight,
                                        BufferedImage.TYPE_INT_ARGB);
                            }
                            BufferedImage previous = "restoreToPrevious".equals(tile.disposal())
                                    ? copyOf(canvas) : null;
                            Graphics2D g = canvas.createGraphics();
                            try {
                                g.drawImage(frame, tile.left(), tile.top(), null);
                            } finally {
                                g.dispose();
                            }
                            decoded.add(copyOf(canvas));
                            delays.add(delayMillis(tile.delayHundredths()));
                            switch (tile.disposal()) {
                                case "restoreToBackgroundColor" -> clear(canvas, tile);
                                case "restoreToPrevious" -> canvas = previous;
                                default -> {
                                    // none / doNotDispose / unknown: the
                                    // canvas stands for the next tile.
                                }
                            }
                        }
                        decodedPixels += area;
                    }
                    pixels += decodedPixels;
                    animation = new Animation(List.copyOf(decoded), List.copyOf(delays));
                } finally {
                    reader.dispose();
                }
            }
        }
        images.put(id, animation);
        return animation;
    }

    /** One GIF tile's placement, disposal and delay, from its image metadata. */
    private record GifFrame(int left, int top, int width, int height, String disposal,
            int delayHundredths) {}

    /**
     * The logical screen size from the stream metadata, or
     * {@code {0, 0}} when the metadata or the descriptor is absent
     * or unparsable; the caller then unions the tile extents.
     */
    private static int[] gifLogicalScreen(ImageReader reader) {
        try {
            Node descriptor = child(metadataTree(reader.getStreamMetadata(),
                    "javax_imageio_gif_stream_1.0"), "LogicalScreenDescriptor");
            return new int[] {attribute(descriptor, "logicalScreenWidth"),
                    attribute(descriptor, "logicalScreenHeight")};
        } catch (IOException | RuntimeException unreadable) {
            return new int[] {0, 0};
        }
    }

    /**
     * Every tile's placement, disposal and delay. A frame whose
     * metadata cannot be read places at the origin with no
     * disposal and no delay, which is the raw-frame behaviour for
     * that frame instead of a refused image.
     */
    private static List<GifFrame> gifFrames(ImageReader reader, int count) throws IOException {
        List<GifFrame> tiles = new ArrayList<>(count);
        for (int index = 0; index < count; index++) {
            Node root = null;
            try {
                root = metadataTree(reader.getImageMetadata(index), "javax_imageio_gif_image_1.0");
            } catch (IOException | RuntimeException ignored) {
                // Placed at the origin below.
            }
            Node descriptor = child(root, "ImageDescriptor");
            Node control = child(root, "GraphicControlExtension");
            tiles.add(new GifFrame(
                    Math.max(0, attribute(descriptor, "imageLeftPosition")),
                    Math.max(0, attribute(descriptor, "imageTopPosition")),
                    // The reader's tile size, not the descriptor's
                    // copy of it: it is what read(index) allocates
                    // and what disposal clears.
                    reader.getWidth(index),
                    reader.getHeight(index),
                    attribute(control, "disposalMethod", "none"),
                    attribute(control, "delayTime")));
        }
        return tiles;
    }

    private static Node metadataTree(IIOMetadata metadata, String format) {
        if (metadata == null) return null;
        try {
            return metadata.getAsTree(format);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    private static Node child(Node parent, String name) {
        if (parent == null) return null;
        for (Node node = parent.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (name.equals(node.getNodeName())) return node;
        }
        return null;
    }

    private static int attribute(Node node, String name) {
        String value = attribute(node, name, null);
        if (value == null) return 0;
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }

    private static String attribute(Node node, String name, String fallback) {
        if (node == null || node.getAttributes() == null) return fallback;
        Node attribute = node.getAttributes().getNamedItem(name);
        return attribute == null ? fallback : attribute.getNodeValue();
    }

    /** A frame's delay: see {@link #animation} for the zero and clamp rulings. */
    private static long delayMillis(int delayHundredths) {
        if (delayHundredths <= 0) return 1000L;
        if (delayHundredths == 1) return 100L;
        return delayHundredths * 10L;
    }

    private static BufferedImage copyOf(BufferedImage image) {
        BufferedImage copy = new BufferedImage(image.getWidth(), image.getHeight(),
                BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = copy.createGraphics();
        try {
            g.setComposite(AlphaComposite.Src);
            g.drawImage(image, 0, 0, null);
        } finally {
            g.dispose();
        }
        return copy;
    }

    /** Clears a tile's rectangle on the canvas back to transparent. */
    private static void clear(BufferedImage canvas, GifFrame tile) {
        Graphics2D g = canvas.createGraphics();
        try {
            g.setComposite(AlphaComposite.Clear);
            g.fillRect(tile.left(), tile.top(), tile.width(), tile.height());
        } finally {
            g.dispose();
        }
    }

    private byte[] find(String namespace, String path, int limit) throws IOException {
        Located found = findLocated(namespace, path, limit);
        return found == null ? null : found.data();
    }

    private Located findLocated(String namespace, String path, int limit) throws IOException {
        // 1.12.2 ResourceLocation lowercases the namespace, so a pack writing
        // CustomLoadingScreen:pixel.png names the customloadingscreen assets.
        // The path stays case-sensitive: zip entries and files are.
        // ASCII-only: String.toLowerCase also folds the Kelvin sign to k,
        // so a minecraf\u212a namespace passed the check below as minecraft
        // and read that namespace's assets instead of being rejected like
        // any other non-ASCII namespace spelling.
        namespace = asciiLower(namespace);
        if (!NAMESPACE_NAME.matcher(namespace).matches() || !safe(namespace) || !safe(path)) {
            throw new IOException("invalid resource path");
        }
        byte[] data = read(game.resolve("config").resolve(namespace).resolve(path), limit);
        if (data != null) return new Located("config/" + namespace + "/" + path, data);
        if (namespace.equals(NAMESPACE) && (path.startsWith("config/") || path.startsWith("image/"))) {
            String stripped = path.substring(path.indexOf('/') + 1);
            data = read(game.resolve("config").resolve(namespace).resolve(stripped), limit);
            if (data != null) return new Located("config/" + namespace + "/" + stripped, data);
        }
        data = read(game.resolve("resources").resolve(namespace).resolve(path), limit);
        if (data != null) return new Located("resources/" + namespace + "/" + path, data);
        String entry = "assets/" + namespace + "/" + path;
        for (int i = 0; i < packs.size(); i++) {
            Path pack = packs.get(i);
            if (Files.isDirectory(pack)) {
                data = read(pack.resolve(entry), limit);
            } else if (Files.isRegularFile(pack)) {
                try (ZipFile zip = new ZipFile(pack.toFile())) {
                    ZipEntry file = zip.getEntry(entry);
                    if (file != null) data = bytes(zip.getInputStream(file), limit);
                } catch (java.util.zip.ZipException ignored) {
                    continue;
                }
            }
            if (data != null) return new Located("pack" + i + ":" + entry, data);
        }
        try (InputStream input = defaults.open(namespace, path)) {
            return input == null ? null
                    : new Located("defaults:" + namespace + "/" + path, readBytes(input, limit));
        }
    }

    private static String asciiLower(String text) {
        // Scan first: an already-lowercase namespace (the common
        // minecraft/customloadingscreen spelling) is returned as-is
        // instead of copied through a builder on every asset lookup.
        // Only a name carrying an ASCII capital is copied, into one
        // char array; non-ASCII characters keep their exact ruling
        // (the Kelvin sign stays itself and is rejected downstream).
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c >= 'A' && c <= 'Z') {
                char[] out = new char[text.length()];
                text.getChars(0, i, out, 0);
                out[i] = (char) (c + ('a' - 'A'));
                for (int j = i + 1; j < text.length(); j++) {
                    char d = text.charAt(j);
                    out[j] = d >= 'A' && d <= 'Z' ? (char) (d + ('a' - 'A')) : d;
                }
                return new String(out);
            }
        }
        return text;
    }

    static boolean safe(String path) {
        if (path.length() > 512 || path.indexOf('\\') >= 0 || path.indexOf(':') >= 0) return false;
        // Scan the '/'-separated segments in place instead of splitting
        // the path into an array of substrings and opening a char stream
        // per segment. Segment rulings are unchanged: an empty or
        // ASCII-blank segment, "." and "..", and any ISO control
        // character reject the path; Unicode whitespace stays literal.
        int start = 0;
        while (true) {
            int slash = path.indexOf('/', start);
            int end = slash < 0 ? path.length() : slash;
            boolean asciiBlank = true;
            for (int i = start; i < end; i++) {
                char c = path.charAt(i);
                if (Character.isISOControl(c)) return false;
                if (c != ' ' && c != '\t' && c != '\n' && c != '\u000b' && c != '\f' && c != '\r') {
                    asciiBlank = false;
                }
            }
            if (asciiBlank) return false;
            if (end - start == 1 && path.charAt(start) == '.') return false;
            if (end - start == 2 && path.charAt(start) == '.' && path.charAt(start + 1) == '.') return false;
            if (slash < 0) return true;
            start = slash + 1;
        }
    }

    private static byte[] read(Path file, int limit) throws IOException {
        return Files.isRegularFile(file) ? bytes(Files.newInputStream(file), limit) : null;
    }

    private static byte[] bytes(InputStream input, int limit) throws IOException {
        try (input) {
            return readBytes(input, limit);
        }
    }

    private static byte[] readBytes(InputStream input, int limit) throws IOException {
        byte[] data = input.readNBytes(limit + 1);
        if (data.length > limit) throw new IOException("resource byte budget");
        return data;
    }
}
