package org.soutalab.facet.shader.shaderpack.discovery;

import org.soutalab.facet.shader.ShaderLogger;

import java.io.IOException;
import java.net.URI;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import java.util.zip.ZipError;

public class ShaderpackDirectoryManager {
	/**
	 * How many directories the shallow-root search may list from a pack entry
	 * before giving up. The search is breadth-first, so a top-level or
	 * single-wrapper {@code shaders/} resolves after listing one or two
	 * directories; the cap only stops a pack with no root (or one buried in a
	 * huge unrelated tree) from walking the whole tree on every activation and
	 * retry fingerprint. The directory manager, activation and the forge retry
	 * fingerprint share this search, so a pack is never listed valid and then
	 * unactivatable because one seat stopped earlier than another.
	 */
	private static final int MAX_SHADERS_ROOT_DIRECTORIES = 4096;

	private final Path root;

	public ShaderpackDirectoryManager(Path root) {
		this.root = root;
	}

	/**
	 * The on-disk entry for a configured pack name under {@code shaderpacksRoot},
	 * or null when the name is not a single segment under that root. The
	 * directory manager, activation and the forge retry fingerprint all resolve
	 * through this guard: the config documents a pack name from that directory
	 * and the GUI only writes names {@code enumerate()} found there, so a
	 * separator, {@code .}/{@code ..}, an absolute or drive-relative form, or a
	 * NUL can only come from a hand-edited or tool-written config. Resolving it
	 * anyway would reach a pack outside the managed folder, and a NUL-bearing
	 * name throws {@code InvalidPathException} instead of landing in the
	 * compile-failed state. An entry that exists must also resolve inside the
	 * root's real path, so a symlinked pack folder or zip cannot escape the
	 * managed folder either.
	 */
	public static Path resolvePackEntry(Path shaderpacksRoot, String packName) {
		if (shaderpacksRoot == null || packName == null || packName.isEmpty()
				|| packName.equals(".") || packName.equals("..")
				|| packName.indexOf('/') >= 0 || packName.indexOf('\\') >= 0
				|| packName.indexOf('\0') >= 0) {
			return null;
		}
		Path candidate;
		try {
			candidate = shaderpacksRoot.resolve(packName);
		} catch (java.nio.file.InvalidPathException e) {
			return null;
		}
		// Single-segment names resolve to a direct child; anything else (an
		// absolute or drive-relative form the separator check cannot see on
		// every platform) has a different parent and is refused the same way.
		if (!shaderpacksRoot.equals(candidate.getParent())) {
			return null;
		}
		if (Files.exists(candidate, LinkOption.NOFOLLOW_LINKS)
				&& !isContainedEntry(shaderpacksRoot, candidate)) {
			return null;
		}
		return candidate;
	}

	/**
	 * Whether an existing entry resolves inside {@code shaderpacksRoot}'s real
	 * path without being the root itself. Both folder and zip pack entries use
	 * this same containment rule; a symlink whose target leaves the managed
	 * folder is refused.
	 */
	private static boolean isContainedEntry(Path shaderpacksRoot, Path packEntry) {
		try {
			Path realRoot = shaderpacksRoot.toRealPath();
			Path realEntry = packEntry.toRealPath();
			return !realEntry.equals(realRoot) && realEntry.startsWith(realRoot);
		} catch (IOException | RuntimeException e) {
			return false;
		}
	}

	/**
	 * Whether {@code pack} is a regular archive file whose name ends in
	 * {@code .zip} in any ASCII case: the archive form both this manager and
	 * activation accept.
	 */
	public static boolean isZipPack(Path pack) {
		return Files.isRegularFile(pack) && hasZipExtension(pack.toString());
	}

	/**
	 * The shallowest {@code shaders} directory inside an opened pack archive, or
	 * null when the archive holds none - the same predicate this manager's
	 * validity check walks for.
	 */
	public static Path findShadersRoot(FileSystem fileSystem) throws IOException {
		Path best = null;
		for (Path root : fileSystem.getRootDirectories()) {
			Path candidate = findShadersRoot(root);
			if (candidate != null
					&& (best == null || candidate.getNameCount() < best.getNameCount())) {
				best = candidate;
			}
		}
		return best;
	}

	/**
	 * The shallowest {@code shaders} directory under a folder pack (or a zip
	 * archive root, which reaches this same search), or null when it holds none.
	 * A double-nested unzip ({@code MyPack/MyPack/shaders}) or a root nested
	 * deeper inside wrapper folders resolves as long as the directory budget
	 * holds; a top-level {@code shaders/} wins by depth. The pack folder itself
	 * never counts, mirroring the validity check.
	 *
	 * <p>The search is bounded by the answer's depth and
	 * {@link #MAX_SHADERS_ROOT_DIRECTORIES}: a top-level {@code shaders/} is
	 * unbeatable, so it returns without touching any sibling folder, and
	 * otherwise directories are scanned breadth-first, stopping at the
	 * shallowest root found - same-depth ties settled in directory-listing
	 * order. An exact lowercase {@code shaders} wins over a case variant at the
	 * same depth, and any shallower root beats a deeper one. A pack without a
	 * root therefore stops at the directory budget instead of exhausting a deep
	 * unrelated tree, an unreadable sibling subtree is skipped instead of
	 * failing a pack whose {@code shaders/} is fine, and only the pack entry
	 * itself failing to list still propagates, as before. Symlinked directories
	 * are not descended into; a symlink named {@code shaders} pointing at a
	 * directory still counts.
	 *
	 * <p>Shared by the directory manager, activation and the forge retry
	 * fingerprint so every seat agrees on which packs resolve a root.
	 */
	public static Path findShadersRoot(Path packEntry) throws IOException {
		Path direct = packEntry.resolve("shaders");
		if (Files.isDirectory(direct)) {
			return direct;
		}
		if (Files.exists(packEntry) && !Files.isDirectory(packEntry)) {
			// A non-directory entry itself never counts as a shaders root.
			return null;
		}
		ArrayDeque<Path> level = new ArrayDeque<>();
		level.add(packEntry);
		boolean entryLevel = true;
		int directoriesListed = 0;
		while (!level.isEmpty()) {
			ArrayDeque<Path> nextLevel = new ArrayDeque<>();
			// A non-canonical spelling (SHADERS) at this depth is only a
			// fallback: an exact shaders at the same depth still wins, so
			// the rest of the level is scanned before settling for it. A
			// shallower fallback still beats a deeper exact root.
			Path caseFallback = null;
			for (Path dir : level) {
				if (++directoriesListed > MAX_SHADERS_ROOT_DIRECTORIES) {
					return caseFallback;
				}
				try (Stream<Path> children = Files.list(dir)) {
					Iterator<Path> it = children.iterator();
					while (it.hasNext()) {
						Path child = it.next();
						Path fileName = child.getFileName();
						if (fileName != null && isShadersDirectory(child)
								&& Files.isDirectory(child)) {
							if (fileName.toString().equals("shaders")) {
								return child;
							}
							if (caseFallback == null) {
								caseFallback = child;
							}
						}
						if (Files.isDirectory(child, LinkOption.NOFOLLOW_LINKS)) {
							nextLevel.add(child);
						}
					}
				} catch (IOException | DirectoryIteratorException e) {
					if (entryLevel) {
						throw e;
					}
					// An unreadable sibling subtree holds no root this search
					// could use; skip it rather than fail the whole pack.
				}
			}
			if (caseFallback != null) {
				return caseFallback;
			}
			entryLevel = false;
			level = nextLevel;
		}
		return null;
	}

	public void copyPackIntoDirectory(String name, Path source) throws IOException {
		Path target = root.resolve(name);

		// Copy the pack file into the shaderpacks folder.
		Files.copy(source, target);
		// Zip or other archive files will be copied without issue,
		// however normal folders will require additional handling below.

		// Manually copy the contents of the pack if it is a folder
		if (Files.isDirectory(source)) {
			// Use for loops instead of forEach due to createDirectory throwing an IOException
			// which requires additional handling when used in a lambda

			// Copy all sub folders, collected as a list in order to prevent issues with non-ordered sets.
			// A plain iterator loop fills the list in the same walk order the
			// stream collect produced, without the stream machinery.
			List<Path> folders = new ArrayList<>();
			try (Stream<Path> stream = Files.walk(source)) {
				for (Iterator<Path> it = stream.iterator(); it.hasNext(); ) {
					Path p = it.next();
					if (Files.isDirectory(p)) {
						folders.add(p);
					}
				}
			}
			for (Path p : folders) {
				Path folder = source.relativize(p);

				if (Files.exists(folder)) {
					continue;
				}

				Files.createDirectory(target.resolve(folder));
			}

			// Copy all non-folder files, collected into the same HashSet the
			// stream collect produced, filled by a plain iterator loop.
			Set<Path> files = new HashSet<>();
			try (Stream<Path> stream = Files.walk(source)) {
				for (Iterator<Path> it = stream.iterator(); it.hasNext(); ) {
					Path p = it.next();
					if (!Files.isDirectory(p)) {
						files.add(p);
					}
				}
			}
			for (Path p : files) {
				Path file = source.relativize(p);

				Files.copy(p, target.resolve(file));
			}
		}
	}

	public Collection<String> enumerate() throws IOException {
		// Make sure the list is sorted since not all OSes sort the list of files in the directory.
		// Case-insensitive sorting is the most intuitive for the user, but we then sort naturally
		// afterwards so that we don't alternate cases weirdly in the sorted list.
		//
		// We also ignore chat formatting characters when sorting - some shader packs include chat
		// formatting in the file name so that they have fancy text when displayed in the shaders list.
		Comparator<String> baseComparator = String.CASE_INSENSITIVE_ORDER.thenComparing(Comparator.naturalOrder());
		// A plain iterator loop collects the valid pack names in the same
		// listing order the stream collect produced.
		List<String> names = new ArrayList<>();
		try (Stream<Path> list = Files.list(root)) {
			for (Iterator<Path> it = list.iterator(); it.hasNext(); ) {
				Path path = it.next();
				String name = path.getFileName().toString();
				Path entry = resolvePackEntry(root, name);
				if (entry != null && hasShadersRoot(entry)) {
					names.add(name);
				}
			}
		}

		// Strip the formatting once per name instead of inside the
		// comparator, where every comparison re-stripped both names
		// (two char arrays and a string each, O(n log n) times for a
		// list refresh). The sort keys and their comparison are the
		// same, and the sort is stable, so ties keep list order
		// exactly as the comparator version left them.
		List<String[]> keyed = new ArrayList<>(names.size());
		for (String name : names) {
			keyed.add(new String[] {removeFormatting(name), name});
		}
		keyed.sort((a, b) -> baseComparator.compare(a[0], b[0]));

		List<String> sorted = new ArrayList<>(names.size());
		for (String[] entry : keyed) {
			sorted.add(entry[1]);
		}
		return sorted;
	}

	/**
	 * Whether {@code pack} looks like a shader pack: a folder containing a
	 * {@code shaders} directory (any case), or a zip containing one. Ported
	 * from the Iris facade predicate, with the shaderpacks-directory self-check
	 * resolved against this manager's own root.
	 *
	 * <p>A path under this manager's root must also resolve inside the root's
	 * real path, so a symlinked folder or zip escaping the managed folder is
	 * not valid; a path outside the root (the dropped-file import check) is
	 * inspected only for pack content. Validity uses the same shallow-root
	 * search activation compiles, so every listed pack resolves a root.
	 */
	public boolean isValidShaderpack(Path pack) {
		if (pack == null || pack.equals(root)) {
			return false;
		}
		if (isUnderRoot(pack) && !isContainedEntry(root, pack)) {
			return false;
		}
		return hasShadersRoot(pack);
	}

	private boolean isUnderRoot(Path pack) {
		try {
			return pack.toAbsolutePath().normalize().startsWith(root.toAbsolutePath().normalize());
		} catch (RuntimeException e) {
			return true;
		}
	}

	private boolean hasShadersRoot(Path pack) {
		if (Files.isDirectory(pack)) {
			try {
				return findShadersRoot(pack) != null;
			} catch (IOException | DirectoryIteratorException e) {
				// Not a valid pack, but never fail silently: this is what makes a
				// configured pack vanish from the selection list.
				ShaderLogger.LOGGER.warn("Failed to inspect potential shaderpack folder \"{}\", it will be skipped", pack, e);
			}
			return false;
		}
		if (isZipPack(pack)) {
			try (FileSystem zipSystem = FileSystems.newFileSystem(pack, ShaderpackDirectoryManager.class.getClassLoader())) {
				return findShadersRoot(zipSystem) != null;
			} catch (ZipError zipError) {
				// Java 8 seems to throw a ZipError instead of a subclass of IOException
				ShaderLogger.LOGGER.warn("The ZIP at " + pack + " is corrupt");
			} catch (IOException e) {
				// Same here: a transient read failure (file lock, sync client) hides
				// the pack from the list, which then silently drops apply requests.
				ShaderLogger.LOGGER.warn("Failed to inspect potential shaderpack zip \"{}\", it will be skipped", pack, e);
			}
		}
		return false;
	}

	/**
	 * Whether {@code path} is a {@code shaders} directory in any ASCII
	 * case: a Windows-authored pack shipping {@code SHADERS/} in a zip or
	 * on a case-sensitive filesystem was hidden from the pack list
	 * entirely, while the {@code .ZIP} extension beside it is already
	 * any-case. ASCII only: {@code equalsIgnoreCase} also folds Unicode
	 * case, so a long-s spelling of the folder counted as a valid pack
	 * instead of staying invalid like any other mistyped folder name.
	 */
	private static boolean isShadersDirectory(Path path) {
		Path fileName = path.getFileName();
		return fileName != null && asciiEqualsIgnoreCase("shaders", fileName.toString());
	}

	private static boolean asciiEqualsIgnoreCase(String expected, String actual) {
		if (expected.length() != actual.length()) {
			return false;
		}
		for (int i = 0; i < expected.length(); i++) {
			if (asciiLower(expected.charAt(i)) != asciiLower(actual.charAt(i))) {
				return false;
			}
		}
		return true;
	}

	/**
	 * File systems and users write the zip extension in any case
	 * ({@code MyPack.ZIP}); only the last four characters decide it, so fold
	 * those instead of lowercasing a copy of the whole path for every file in
	 * the pack list. ASCII only: the only characters that lowercase to
	 * {@code '.'}, {@code 'z'}, {@code 'i'} or {@code 'p'} are those letters
	 * in either ASCII case.
	 */
	private static boolean hasZipExtension(String path) {
		int n = path.length();
		return n >= 4
				&& path.charAt(n - 4) == '.'
				&& asciiLower(path.charAt(n - 3)) == 'z'
				&& asciiLower(path.charAt(n - 2)) == 'i'
				&& asciiLower(path.charAt(n - 1)) == 'p';
	}

	private static char asciiLower(char c) {
		return c >= 'A' && c <= 'Z' ? (char) (c + ('a' - 'A')) : c;
	}

	/**
	 * Straightforward method to use section-sign based chat formatting from a String
	 */
	private static String removeFormatting(String formatted) {
		if (formatted.indexOf('\u00a7') < 0) {
			// Most pack names carry no formatting: hand the name back
			// instead of copying it through two char arrays.
			return formatted;
		}
		// Scan the name in place into the one cleaned array instead of
		// copying it with toCharArray first just to walk it once. A
		// section sign still skips the character after it, including a
		// trailing section sign skipping past the end.
		char[] cleaned = new char[formatted.length()];
		int c = 0;

		for (int i = 0; i < formatted.length(); i++) {
			char ch = formatted.charAt(i);
			// check if it's a section sign
			if (ch == '\u00a7') {
				i++;
			} else {
				cleaned[c++] = ch;
			}
		}

		return new String(cleaned, 0, c);
	}

	public URI getDirectoryUri() {
		return root.toUri();
	}
}
