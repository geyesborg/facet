package org.soutalab.facet.shader.shaderpack;

import com.google.common.collect.ImmutableMap;
import org.soutalab.facet.shader.ShaderLogger;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.stream.Stream;

public class LanguageMap {
	private final Map<String, Map<String, String>> translationMaps;

	public LanguageMap(Path root) throws IOException {
		this.translationMaps = new HashMap<>();

		Path parent = root.getParent() == null ? Path.of(".") : root.getParent();
		if (!Files.exists(root) && root.getFileName() != null
				&& "lang".equals(root.getFileName().toString())
				&& Files.isDirectory(parent)) {
			// Windows-authored packs ship shaders/LANG or shaders/Lang; inside
			// a zip or on a case-sensitive file system the exact lowercase
			// folder misses and every translation is silently dead. The
			// canonical lowercase folder wins when both ship, and only absence
			// falls through - a regular file named lang keeps the
			// warn-and-ignore below. Name order keeps the pick deterministic
			// when several case spellings ship (exact LANG sorts first).
			try (Stream<Path> siblings = Files.list(parent)) {
				root = siblings
						.filter(path -> Files.isDirectory(path)
								&& "lang".equalsIgnoreCase(path.getFileName().toString()))
						.sorted(java.util.Comparator
								.comparing((Path path) -> path.getFileName().toString()))
						.findFirst()
						.orElse(root);
			}
		}

		if (!Files.isDirectory(root)) {
			// A regular file where the lang folder should be: Files.list would throw
			// NotDirectoryException out of the pack load. The pack just has no translations.
			if (Files.exists(root)) {
				ShaderLogger.LOGGER.warn("Ignoring shader pack language folder '{}': it is a file, not a folder", root);
			}
			return;
		}

		// We are using a max depth of one to ensure we only get the surface level *files* without going deeper
		// we also want to avoid any directories while filtering
		// Basically, we want the immediate files nested in the path for the langFolder
		// There is also Files.list which can be used for similar behavior
		try (Stream<Path> stream = Files.list(root)) {
			// Sorted so that when both en-us.lang and en_us.lang ship, the canonical
			// underscore spelling wins deterministically ('-' sorts before '_').
			// The exact-name tie-break does the same for case spellings of one
			// file (en_us.lang vs en_US.LANG tie on the lowercased key, and
			// uppercase sorts before lowercase), so the canonical lowercase
			// filename loads last and wins instead of Files.list order deciding.
			stream.filter(path -> !Files.isDirectory(path))
					.sorted(java.util.Comparator
							.comparing((Path path) -> path.getFileName().toString().toLowerCase(Locale.ROOT))
							.thenComparing(path -> path.getFileName().toString()))
					.forEach(path -> {
				// Also note that OptiFine uses a property scheme for loading language entries to keep parity with other
				// OptiFine features
				final String currentFileName = path.getFileName().toString().toLowerCase(Locale.ROOT);

				if (!currentFileName.endsWith(".lang")) {
					// This file lacks a .lang file extension and should be ignored.
					return;
				}

				// Normalise the file side too: en-us.lang must be reachable as en_us,
				// the spelling translate() normalises every request to.
				final String currentLangCode = normaliseLanguage(currentFileName.substring(0, currentFileName.lastIndexOf(".")));
				final Properties properties = new Properties();

				// Use InputStreamReader to avoid the default charset of ISO-8859-1.
				// This is needed since shader language files are specified to be in UTF-8.
				try (InputStreamReader isr = new InputStreamReader(Files.newInputStream(path), StandardCharsets.UTF_8)) {
					properties.load(isr);
				} catch (IOException e) {
					ShaderLogger.LOGGER.error("Failed to parse shader pack language file " + path, e);
				} catch (IllegalArgumentException e) {
					// Properties.load throws IllegalArgumentException, not IOException, for a
					// malformed \\uXXXX escape (a literal \\u in a label, a Windows-style path).
					// Every other properties file in the pack guards it and keeps the entries
					// read before the bad line; unguarded here it escaped the constructor and
					// aborted the whole pack load over one bad translation line.
					ShaderLogger.LOGGER.error("Malformed escape in shader pack language file " + path
							+ ", using the entries before it", e);
				}

				final ImmutableMap.Builder<String, String> builder = ImmutableMap.builder();

				properties.forEach((key, value) -> builder.put(key.toString(), value.toString()));

				translationMaps.put(currentLangCode, builder.build());
			});
		}
	}

	public Set<String> getLanguages() {
		// Ensure that the caller can't mess with the language map.
		return Collections.unmodifiableSet(translationMaps.keySet());
	}

	/** The language every lookup falls back to when the requested one lacks the key. */
	static final String FALLBACK_LANGUAGE = "en_us";

	/**
	 * The pack's text for {@code key}: the requested language first (compared case-insensitively,
	 * {@code -} read as {@code _}, so {@code en_US}, {@code EN_us} and {@code en-us} are one
	 * language), then {@code en_us}, otherwise empty so the caller keeps its own label. The pack
	 * files were loaded but nothing read them, so the options screen showed raw option names.
	 */
	public java.util.Optional<String> translate(String language, String key) {
		if (key == null) {
			return java.util.Optional.empty();
		}
		if (language != null) {
			String value = lookup(normaliseLanguage(language), key);
			if (value != null) {
				return java.util.Optional.of(value);
			}
		}
		return java.util.Optional.ofNullable(lookup(FALLBACK_LANGUAGE, key));
	}

	private String lookup(String language, String key) {
		Map<String, String> map = translationMaps.get(language);
		String value = map == null ? null : map.get(key);
		return labelOrNull(value);
	}

	/**
	 * A blank entry is an untranslated stub, not a label: returning it
	 * blanked the option instead of falling back to en_us (or, in
	 * en_us itself, to the caller's raw label). Blank means ASCII
	 * whitespace only: {@code String.isBlank} also reads a
	 * Unicode-whitespace-only entry (em space, ideographic space,
	 * U+001C-U+001F) as blank, so the literal label the pack wrote
	 * fell back instead of being kept, unlike the ASCII-only
	 * language-code trim below.
	 */
	static String labelOrNull(String value) {
		return value == null || asciiBlank(value) ? null : value;
	}

	private static boolean asciiBlank(String value) {
		for (int i = 0; i < value.length(); i++) {
			if (!isAsciiWhitespace(value.charAt(i))) {
				return false;
			}
		}
		return true;
	}

	private static String normaliseLanguage(String language) {
		return asciiTrim(language).toLowerCase(Locale.ROOT).replace('-', '_');
	}

	/**
	 * Trim ASCII whitespace only: {@code String.trim} also removes every
	 * control at or below space, so a control-padded {@code .lang} filename
	 * or language request landed as the canonical code instead of missing
	 * like an em-space pad.
	 */
	private static String asciiTrim(String value) {
		int start = 0;
		int end = value.length();

		while (start < end && isAsciiWhitespace(value.charAt(start))) {
			start++;
		}

		while (end > start && isAsciiWhitespace(value.charAt(end - 1))) {
			end--;
		}

		return value.substring(start, end);
	}

	private static boolean isAsciiWhitespace(char c) {
		return c == ' ' || c == '\t' || c == '\r' || c == '\n' || c == 0x0B || c == '\f';
	}

	public Map<String, String> getTranslations(String language) {
		// We're returning an immutable map, so the caller can't modify it.
		return language == null ? null : translationMaps.get(normaliseLanguage(language));
	}
}
