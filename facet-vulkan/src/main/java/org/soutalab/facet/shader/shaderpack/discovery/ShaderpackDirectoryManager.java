package org.soutalab.facet.shader.shaderpack.discovery;

import org.soutalab.facet.shader.ShaderLogger;

import java.io.IOException;
import java.net.URI;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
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
	private final Path root;

	public ShaderpackDirectoryManager(Path root) {
		this.root = root;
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
				if (isValidShaderpack(path)) {
					names.add(path.getFileName().toString());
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
	 * Whether {@code pack} looks like a shader pack: a folder containing a {@code shaders}
	 * directory (any case), or a zip containing one. Ported from the Iris facade predicate, with the
	 * shaderpacks-directory self-check resolved against this manager's own root.
	 */
	public boolean isValidShaderpack(Path pack) {
		if (Files.isDirectory(pack)) {
			// Sometimes the shaderpack directory itself can be
			// identified as a shader pack due to it containing
			// folders which contain "shaders" folders, this is
			// necessary to check against that
			if (pack.equals(root)) {
				return false;
			}
			try (Stream<Path> stream = Files.walk(pack)) {
				for (Iterator<Path> it = stream.iterator(); it.hasNext(); ) {
					Path path = it.next();
					// Prevent a pack simply named "shaders" from being
					// identified as a valid pack
					if (Files.isDirectory(path) && !path.equals(pack)
							&& isShadersDirectory(path)) {
						return true;
					}
				}
				return false;
			} catch (IOException e) {
				// Not a valid pack, but never fail silently: this is what makes a
				// configured pack vanish from the selection list.
				ShaderLogger.LOGGER.warn("Failed to inspect potential shaderpack folder \"{}\", it will be skipped", pack, e);
			}
		}

		// File systems and users write the extension in any case (MyPack.ZIP); a case-sensitive
		// suffix test hid such a pack from the list. Only the last four
		// characters decide it, so fold those instead of lowercasing a
		// copy of the whole path for every file in the pack list. ASCII
		// only, matching the old ROOT-lowercase test exactly: the only
		// characters that lowercase to '.', 'z', 'i' or 'p' are those
		// letters in either ASCII case (a dotted capital I expands to
		// two characters and never matched).
		if (hasZipExtension(pack.toString())) {
			try (FileSystem zipSystem = FileSystems.newFileSystem(pack, ShaderpackDirectoryManager.class.getClassLoader())) {
				final Path zipRoot = zipSystem.getRootDirectories().iterator().next();
				try (Stream<Path> stream = Files.walk(zipRoot)) {
					for (Iterator<Path> it = stream.iterator(); it.hasNext(); ) {
						Path path = it.next();
						if (Files.isDirectory(path) && isShadersDirectory(path)) {
							return true;
						}
					}
					return false;
				}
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
