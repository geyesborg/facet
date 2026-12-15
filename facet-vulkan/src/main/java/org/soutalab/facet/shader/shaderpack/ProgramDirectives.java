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
		this.drawBuffers = drawBuffers;
		this.viewportScale = viewportScale;
		this.alphaTestOverride = alphaTestOverride;
		this.blendModeOverride = blendModeOverride;
		this.bufferBlendInformations = bufferBlendInformations;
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
		drawBuffers = optionalCommentDirective.map(commentDirective -> {
			if (commentDirective.getType() == CommentDirective.Type.DRAWBUFFERS) {
				return parseDigits(commentDirective.getDirective().toCharArray());
			} else if (commentDirective.getType() == CommentDirective.Type.RENDERTARGETS) {
				return parseDigitList(commentDirective.getDirective());
			} else {
				throw new IllegalStateException("Unhandled comment directive type!");
			}
		}).orElseGet(() -> {
			unknownDrawBuffers = true;
			return new int[]{0};
		});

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
			final List<BufferBlendInformation> bufferBlendInformations = lookupOverride(properties.getBufferBlendOverrides(), qualifiedName, programName);
			this.blendModeOverride = Optional.ofNullable(blendModeOverride != null ? blendModeOverride : defaultBlendOverride);
			this.bufferBlendInformations = bufferBlendInformations != null ? bufferBlendInformations : Collections.emptyList();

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

	/** The override keyed by the qualified name if present, else the bare-name one. */
	private static <T> T lookupOverride(Map<String, T> overrides, String qualifiedName, String programName) {
		T override = overrides.get(qualifiedName);
		return override != null ? override : overrides.get(programName);
	}

	static int[] parseDigits(char[] directiveChars) {
		int[] buffers = new int[directiveChars.length];
		int index = 0;

		for (char buffer : directiveChars) {
			int digit = Character.digit(buffer, 10);

			if (digit < 0) {
				// Not a buffer index. Character.digit's -1 must never reach
				// the draw buffer list: consumers name targets by index
				// ("colortex" + index), so a leaked -1 becomes "colortex-1".
				ShaderLogger.LOGGER.warn("Ignoring non-digit character '{}' in DRAWBUFFERS directive", buffer);
				continue;
			}

			buffers[index++] = digit;
		}

		return Arrays.copyOf(buffers, index);
	}

	static int[] parseDigitList(String digitListString) {
		List<Integer> buffers = new ArrayList<>();

		for (String token : digitListString.split(",")) {
			String trimmed = token.trim();

			if (trimmed.isEmpty()) {
				continue;
			}

			try {
				int index = Integer.parseInt(trimmed);

				if (index < 0) {
					ShaderLogger.LOGGER.warn("Ignoring negative render target '{}' in RENDERTARGETS directive", trimmed);
					continue;
				}

				buffers.add(index);
			} catch (NumberFormatException e) {
				ShaderLogger.LOGGER.warn("Ignoring unparseable render target '{}' in RENDERTARGETS directive", trimmed);
			}
		}

		return buffers.stream().mapToInt(Integer::intValue).toArray();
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
		return drawBuffers;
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
