package org.soutalab.facet.shader.shaderpack;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import org.soutalab.facet.shader.ShaderLogger;
import org.soutalab.facet.shader.model.AlphaTestOverride;
import org.soutalab.facet.shader.model.BlendModeOverride;
import org.soutalab.facet.shader.model.BufferBlendInformation;
import org.soutalab.facet.shader.model.ViewportData;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

public class ProgramDirectives {
	private static final ImmutableList<String> LEGACY_RENDER_TARGETS = PackRenderTargetDirectives.LEGACY_RENDER_TARGETS;

	private final int[] drawBuffers;
	private boolean unknownDrawBuffers;
	private final ViewportData viewportScale;
	@Nullable
	private final AlphaTestOverride alphaTestOverride;

	private final Optional<BlendModeOverride> blendModeOverride;
	private final List<BufferBlendInformation> bufferBlendInformations;
	private final ImmutableSet<Integer> mipmappedBuffers;
	private final ImmutableMap<String, Boolean> explicitFlips;

	private ProgramDirectives(int[] drawBuffers, ViewportData viewportScale, @Nullable AlphaTestOverride alphaTestOverride,
							  Optional<BlendModeOverride> blendModeOverride, List<BufferBlendInformation> bufferBlendInformations, ImmutableSet<Integer> mipmappedBuffers,
							  ImmutableMap<String, Boolean> explicitFlips) {
		// Copy both tables: the override array is the caller's, and the blend
		// list is shared with the directives this one was derived from, so
		// retaining either lets outside mutation rewrite this program's
		// draw targets or blend slots after construction.
		this.drawBuffers = drawBuffers == null ? null : drawBuffers.clone();
		this.viewportScale = viewportScale;
		this.alphaTestOverride = alphaTestOverride;
		this.blendModeOverride = blendModeOverride;
		this.bufferBlendInformations = bufferBlendInformations == null ? Collections.emptyList()
				: ImmutableList.copyOf(bufferBlendInformations);
		this.mipmappedBuffers = mipmappedBuffers;
		this.explicitFlips = explicitFlips;
		this.unknownDrawBuffers = false;
	}

	ProgramDirectives(ProgramSource source, ShaderProperties properties, Set<Integer> supportedRenderTargets, @Nullable BlendModeOverride defaultBlendOverride) {
		// DRAWBUFFERS is only detected in the fragment shader source code (.fsh).
		// If there's no explicit declaration, then by default /* DRAWBUFFERS:0 */ is inferred.
		// For SEUS v08 and SEUS v10 to work, this will need to be set to 01234567. However, doing this causes
		// TAA to break on Sildur's Vibrant Shaders, since gbuffers_skybasic lacks a DRAWBUFFERS directive, causing
		// undefined data to be written to colortex7.
		//
		// TODO: Figure out how to infer the DRAWBUFFERS directive when it is missing.
		final Optional<CommentDirective> optionalDrawbuffersDirective = findDrawbuffersDirective(source.getFragmentSource());
		final Optional<CommentDirective> optionalRendertargetsDirective = findRendertargetsDirective(source.getFragmentSource());

		Optional<CommentDirective> optionalCommentDirective = getAppliedDirective(optionalDrawbuffersDirective, optionalRendertargetsDirective);
		final int[] parsedDrawBuffers = optionalCommentDirective.map(commentDirective -> {
			if (commentDirective.getType() == CommentDirective.Type.DRAWBUFFERS) {
				return parseDigits(commentDirective.getDirective());
			} else if (commentDirective.getType() == CommentDirective.Type.RENDERTARGETS) {
				return parseDigitList(commentDirective.getDirective());
			} else {
				throw new IllegalStateException("Unhandled comment directive type!");
			}
		}).orElse(null);
		if (parsedDrawBuffers == null || parsedDrawBuffers.length == 0) {
			// No directive, an empty one (/* DRAWBUFFERS: */), or one with a token that cannot be
			// read (null): all have no usable list, so the program draws to colortex0 and the
			// outputs are flagged unknown, the same as a missing directive. A list with a token
			// dropped would move every later output onto the wrong attachment.
			if (parsedDrawBuffers != null || optionalCommentDirective.isPresent()) {
				ShaderLogger.LOGGER.warn("Ignoring unusable draw buffer directive in program '{}'; drawing to colortex0",
						source.getName());
			}
			unknownDrawBuffers = true;
			drawBuffers = new int[]{0};
		} else {
			drawBuffers = parsedDrawBuffers;
		}

		if (properties != null) {
			// Per-program directives in shaders.properties may be keyed by the
			// bare program name (composite) or by the dimension-qualified name
			// (world0/composite). The qualified spelling is the more specific
			// one, so it wins; the bare spelling is the fallback. Looking up
			// only the bare name silently drops every qualified directive.
			final String programName = source.getName();
			final String qualifiedName = qualifiedProgramName(source);

			final ViewportData scaleOverride = lookupOverride(properties.getViewportScaleOverrides(), qualifiedName, programName);
			viewportScale = scaleOverride != null ? scaleOverride : ViewportData.defaultValue();
			alphaTestOverride = lookupOverride(properties.getAlphaTestOverrides(), qualifiedName, programName);

			final BlendModeOverride blendModeOverride = lookupOverride(properties.getBlendModeOverrides(), qualifiedName, programName);
			final List<BufferBlendInformation> bufferBlendInformations = mergeBufferBlendOverrides(
					properties.getBufferBlendOverrides().get(programName),
					qualifiedName.equals(programName) ? null
							: properties.getBufferBlendOverrides().get(qualifiedName));
			this.blendModeOverride = Optional.ofNullable(blendModeOverride != null ? blendModeOverride : defaultBlendOverride);
			// Freeze a copy: the merge hands back ShaderProperties' own list
			// whole when only one spelling declares entries, so retaining it
			// would let producer or consumer mutation move this program's
			// blend slots (and every other program sharing that list).
			this.bufferBlendInformations = bufferBlendInformations != null
					? ImmutableList.copyOf(bufferBlendInformations) : Collections.emptyList();

			final PackDirectives packDirectives = source.getParent().getPackDirectives();
			final ImmutableMap<String, Boolean> bareFlips = packDirectives.getExplicitFlips(programName);

			if (qualifiedName.equals(programName)) {
				explicitFlips = bareFlips;
			} else {
				final ImmutableMap<String, Boolean> qualifiedFlips = packDirectives.getExplicitFlips(qualifiedName);
				if (qualifiedFlips.isEmpty()) {
					explicitFlips = bareFlips;
				} else {
					// Merge through a plain map so a buffer named by both the bare
					// and the qualified spelling resolves to the qualified value
					// (the more specific key wins, as in lookupOverride above)
					// instead of throwing on the duplicate key an ImmutableMap
					// builder rejects.
					final Map<String, Boolean> mergedFlips = new LinkedHashMap<>(bareFlips);
					mergedFlips.putAll(qualifiedFlips);
					explicitFlips = ImmutableMap.copyOf(mergedFlips);
				}
			}
		} else {
			viewportScale = ViewportData.defaultValue();
			alphaTestOverride = null;
			blendModeOverride = Optional.ofNullable(defaultBlendOverride);
			bufferBlendInformations = Collections.emptyList();
			explicitFlips = ImmutableMap.of();
		}

		final HashSet<Integer> mipmappedBuffers = new HashSet<>();
		final DispatchingDirectiveHolder directiveHolder = new DispatchingDirectiveHolder();

		supportedRenderTargets.forEach(index -> {
			final BooleanConsumer mipmapHandler = shouldMipmap -> {
				if (shouldMipmap) {
					mipmappedBuffers.add(index);
				} else {
					mipmappedBuffers.remove(index);
				}
			};

			directiveHolder.acceptConstBooleanDirective("colortex" + index + "MipmapEnabled", mipmapHandler);

			if (index < LEGACY_RENDER_TARGETS.size()) {
				directiveHolder.acceptConstBooleanDirective(LEGACY_RENDER_TARGETS.get(index) + "MipmapEnabled", mipmapHandler);
			}
		});

		source.getFragmentSource().map(ConstDirectiveParser::findDirectives).ifPresent(directives -> {
			for (ConstDirectiveParser.ConstDirective directive : directives) {
				directiveHolder.processDirective(directive);
			}
		});

		this.mipmappedBuffers = ImmutableSet.copyOf(mipmappedBuffers);
	}

	public ProgramDirectives withOverriddenDrawBuffers(int[] drawBuffersOverride) {
		return new ProgramDirectives(drawBuffersOverride, viewportScale, alphaTestOverride, blendModeOverride, bufferBlendInformations,
			mipmappedBuffers, explicitFlips);
	}

	private static Optional<CommentDirective> findDrawbuffersDirective(Optional<String> stageSource) {
		return stageSource.flatMap(fragment -> CommentDirectiveParser.findDirective(fragment, CommentDirective.Type.DRAWBUFFERS));
	}

	private static Optional<CommentDirective> findRendertargetsDirective(Optional<String> stageSource) {
		return stageSource.flatMap(fragment -> CommentDirectiveParser.findDirective(fragment, CommentDirective.Type.RENDERTARGETS));
	}

	/**
	 * The dimension-qualified name of a program ({@code world0/composite}),
	 * or its bare name when the owning set is the base folder. Directive keys
	 * in shaders.properties keep the spelling the pack wrote, so lookups try
	 * the qualified form first.
	 */
	private static String qualifiedProgramName(ProgramSource source) {
		ProgramSet parent = source.getParent();
		String folderName = parent != null ? parent.getFolderName() : null;

		if (folderName == null || folderName.isEmpty()) {
			return source.getName();
		}

		return folderName + "/" + source.getName();
	}

	/**
	 * The per-buffer blend overrides for one program: the bare-name entries
	 * merged with the dimension-qualified ones, the qualified entry winning
	 * for a buffer both name. Per-buffer entries are independent slots, so
	 * taking the qualified list whole (as a whole-program override is taken)
	 * silently dropped every bare entry for a buffer the qualified spelling
	 * did not mention - the merge the explicit flips beside this already do.
	 * Within one spelling the later entry for a buffer wins, as the blend
	 * consumer's slot assignment already resolves duplicates.
	 */
	private static List<BufferBlendInformation> mergeBufferBlendOverrides(
			List<BufferBlendInformation> bare, List<BufferBlendInformation> qualified) {
		if (bare == null || bare.isEmpty()) {
			return qualified;
		}
		if (qualified == null || qualified.isEmpty()) {
			return bare;
		}
		final Map<Integer, BufferBlendInformation> merged = new LinkedHashMap<>();
		for (BufferBlendInformation info : bare) {
			merged.put(info.getIndex(), info);
		}
		for (BufferBlendInformation info : qualified) {
			merged.put(info.getIndex(), info);
		}
		return new ArrayList<>(merged.values());
	}

	/** The override keyed by the qualified name if present, else the bare-name one. */
	private static <T> T lookupOverride(Map<String, T> overrides, String qualifiedName, String programName) {
		T override = overrides.get(qualifiedName);
		return override != null ? override : overrides.get(programName);
	}

	/**
	 * The {@code DRAWBUFFERS} digits, in order, each target once (a repeated digit is a duplicate
	 * output, kept at its first position). Whitespace is skipped; any other character cannot name
	 * a target, and dropping it would move every later output onto the wrong attachment, so it
	 * makes the whole directive unusable: null.
	 */
	static int[] parseDigits(String directive) {
		// Scan the directive string in place into a plain array, as
		// parseDigitList already does for RENDERTARGETS: a pack load
		// parses one DRAWBUFFERS list per program, and the success path
		// now allocates only the result array - no toCharArray copy of
		// the directive at the call site. At most ten distinct ASCII
		// digits exist, so the seen
		// scan below stays bounded.
		int[] buffers = new int[10];
		int count = 0;

		for (int pos = 0; pos < directive.length(); pos++) {
			char buffer = directive.charAt(pos);
			// ASCII whitespace only: Character.isWhitespace also skips
			// Unicode spaces (em, ideographic, line separator) and the
			// FS-GS-RS-US controls, which would land as plain spacing
			// instead of refusing like any other unusable character.
			if (buffer == ' ' || buffer == '\t' || buffer == '\r' || buffer == '\n'
					|| buffer == 0x0B || buffer == '\f') {
				continue;
			}

			// ASCII digits only: Character.digit also reads Unicode decimal
			// digits (Arabic-Indic, fullwidth), which would land as the plain
			// target instead of refusing like any other unusable character.
			int digit = buffer >= '0' && buffer <= '9' ? buffer - '0' : -1;

			if (digit < 0) {
				ShaderLogger.LOGGER.warn("Unusable character '{}' in DRAWBUFFERS directive", buffer);
				return null;
			}

			// Each target once, first occurrence wins (the LinkedHashSet
			// order this replaces).
			boolean seen = false;
			for (int i = 0; i < count; i++) {
				if (buffers[i] == digit) {
					seen = true;
					break;
				}
			}
			if (!seen) {
				buffers[count++] = digit;
			}
		}

		return Arrays.copyOf(buffers, count);
	}

	/**
	 * The {@code RENDERTARGETS} list, in order, each target once. A token that is empty (before,
	 * between, or after commas), not a number, negative, or above the last color buffer
	 * ({@code IrisLimits.MAX_COLOR_BUFFERS - 1}; colortex16 and up do not exist) makes the whole
	 * directive unusable: null, for the same reason as {@link #parseDigits}. A blank directive is
	 * the empty list.
	 */
	static int[] parseDigitList(String digitListString) {
		// ASCII whitespace only: isBlank also reads Unicode spaces as a
		// blank directive, landing a Unicode-padded list as the empty
		// one instead of refusing like any other unusable token.
		boolean blank = true;
		for (int i = 0; i < digitListString.length(); i++) {
			if (!isAsciiWhitespace(digitListString.charAt(i))) {
				blank = false;
				break;
			}
		}
		if (blank) {
			return new int[0];
		}

		// Scan the comma segments in place instead of split(",", -1) plus a
		// trimmed substring, a chars() stream, parseInt and a boxed set per
		// token: a pack load parses one RENDERTARGETS list per program, and
		// the success path now allocates only the result array. The segment
		// walk keeps the trailing empty token, so "0,1," still refuses like
		// ",0" and "0,,1" instead of landing as the shorter list.
		int[] buffers = new int[IrisLimits.MAX_COLOR_BUFFERS];
		int count = 0;
		int segmentStart = 0;
		while (true) {
			int segmentEnd = segmentStart;
			while (segmentEnd < digitListString.length() && digitListString.charAt(segmentEnd) != ',') {
				segmentEnd++;
			}

			// ASCII whitespace only: String.trim also strips the
			// FS-GS-RS-US controls (and every control at or below
			// space), so a control-padded token landed as the plain
			// target instead of refusing like any other unusable
			// character, as DRAWBUFFERS already refuses them.
			int start = segmentStart;
			int end = segmentEnd;
			while (start < end && isAsciiWhitespace(digitListString.charAt(start))) {
				start++;
			}
			while (end > start && isAsciiWhitespace(digitListString.charAt(end - 1))) {
				end--;
			}

			// Plain ASCII digits only: Integer.parseInt also accepts a sign
			// (+1, and -0 which slips past the negative check below) and
			// Unicode decimal digits, landing them as the plain target. An
			// empty token and a value past Integer.MAX_VALUE refuse with the
			// same warning parseInt's NumberFormatException produced; the
			// trimmed text is only materialised on those cold paths.
			long value = 0;
			boolean unusable = start == end;
			for (int i = start; i < end && !unusable; i++) {
				char c = digitListString.charAt(i);
				if (c < '0' || c > '9') {
					unusable = true;
				} else if (value <= Integer.MAX_VALUE) {
					value = value * 10 + (c - '0');
				}
			}
			if (unusable || value > Integer.MAX_VALUE) {
				ShaderLogger.LOGGER.warn("Unusable render target '{}' in RENDERTARGETS directive",
						digitListString.substring(start, end));
				return null;
			}

			int index = (int) value;
			if (index >= IrisLimits.MAX_COLOR_BUFFERS) {
				ShaderLogger.LOGGER.warn("Render target '{}' in RENDERTARGETS directive is above colortex{}",
						digitListString.substring(start, end), IrisLimits.MAX_COLOR_BUFFERS - 1);
				return null;
			}

			// Each target once, first occurrence wins (the LinkedHashSet
			// order this replaces); at most MAX_COLOR_BUFFERS distinct
			// values can pass the check above, so the scan stays bounded.
			boolean seen = false;
			for (int i = 0; i < count; i++) {
				if (buffers[i] == index) {
					seen = true;
					break;
				}
			}
			if (!seen) {
				buffers[count++] = index;
			}

			if (segmentEnd == digitListString.length()) {
				break;
			}
			segmentStart = segmentEnd + 1;
		}

		return Arrays.copyOf(buffers, count);
	}

	private static boolean isAsciiWhitespace(char c) {
		return c == ' ' || c == '\t' || c == '\r' || c == '\n' || c == 0x0B || c == '\f';
	}

	private static Optional<CommentDirective> getAppliedDirective(Optional<CommentDirective> optionalDrawbuffersDirective, Optional<CommentDirective> optionalRendertargetsDirective) {
		if (optionalDrawbuffersDirective.isPresent() && optionalRendertargetsDirective.isPresent()) {
			if (optionalDrawbuffersDirective.get().getLocation() > optionalRendertargetsDirective.get().getLocation()) {
				return optionalDrawbuffersDirective;
			} else {
				return optionalRendertargetsDirective;
			}
		} else if (optionalDrawbuffersDirective.isPresent()) {
			return optionalDrawbuffersDirective;
		} else if (optionalRendertargetsDirective.isPresent()) {
			return optionalRendertargetsDirective;
		} else {
			return Optional.empty();
		}
	}

	public int[] getDrawBuffers() {
		// A copy, not the table itself: consumers hand this array on (the
		// compiler's effective-draw-buffers route returns it as-is), so one
		// caller's write would otherwise rewrite the program's draw targets
		// for every later consumer.
		return drawBuffers == null ? null : drawBuffers.clone();
	}

	public boolean hasUnknownDrawBuffers() {
		return unknownDrawBuffers;
	}

	public ViewportData getViewportScale() {
		return viewportScale;
	}

	public Optional<AlphaTestOverride> getAlphaTestOverride() {
		return Optional.ofNullable(alphaTestOverride);
	}

	public Optional<BlendModeOverride> getBlendModeOverride() {
		return blendModeOverride;
	}

	public List<BufferBlendInformation> getBufferBlendOverrides() {
		return bufferBlendInformations;
	}

	public ImmutableSet<Integer> getMipmappedBuffers() {
		return mipmappedBuffers;
	}

	public ImmutableMap<String, Boolean> getExplicitFlips() {
		return explicitFlips;
	}
}
