package org.soutalab.facet.shader.shaderpack;

import org.soutalab.facet.shader.ShaderLogger;
import org.soutalab.facet.shader.ShaderLogger;
import org.joml.Vector2f;
import org.joml.Vector3i;
import org.joml.Vector4f;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

public class DispatchingDirectiveHolder implements DirectiveHolder {
	private final Map<String, BooleanConsumer> booleanConstVariables;
	private final Map<String, Consumer<String>> stringConstVariables;
	private final Map<String, IntConsumer> intConstVariables;
	private final Map<String, FloatConsumer> floatConstVariables;
	private final Map<String, Consumer<Vector2f>> vec2ConstVariables;
	private final Map<String, Consumer<Vector3i>> ivec3ConstVariables;
	private final Map<String, Consumer<Vector4f>> vec4ConstVariables;
	private final Map<String, Consumer<String>> stringCommentVariables;
	private final Map<String, IntConsumer> intCommentVariables;
	private final Map<String, FloatConsumer> floatCommentVariables;

	public DispatchingDirectiveHolder() {
		booleanConstVariables = new HashMap<>();
		stringConstVariables = new HashMap<>();
		intConstVariables = new HashMap<>();
		floatConstVariables = new HashMap<>();
		vec2ConstVariables = new HashMap<>();
		ivec3ConstVariables = new HashMap<>();
		vec4ConstVariables = new HashMap<>();
		stringCommentVariables = new HashMap<>();
		intCommentVariables = new HashMap<>();
		floatCommentVariables = new HashMap<>();
	}

	/**
	 * Feeds one shader source's comment directives ({@code /* KEY:value *}{@code /})
	 * to the consumers registered for their keys. A key a source carries more
	 * than once resolves to its last occurrence, the parser's own rule; a key
	 * carried by several sources resolves to the last source fed, matching how
	 * the const directives beside this call are processed. A value that does
	 * not parse as its consumer's number type is logged and dropped, never
	 * thrown into pack loading.
	 */
	public void processCommentDirectives(String source) {
		for (Map.Entry<String, Consumer<String>> entry : stringCommentVariables.entrySet()) {
			CommentDirectiveParser.findCommentValue(source, entry.getKey())
					.ifPresent(entry.getValue());
		}

		for (Map.Entry<String, IntConsumer> entry : intCommentVariables.entrySet()) {
			CommentDirectiveParser.findCommentValue(source, entry.getKey()).ifPresent(value -> {
				try {
					entry.getValue().accept(Integer.parseInt(value));
				} catch (NumberFormatException e) {
					ShaderLogger.LOGGER.error("Failed to process comment directive "
							+ entry.getKey() + ": " + value + " is not a valid int value", e);
				}
			});
		}

		for (Map.Entry<String, FloatConsumer> entry : floatCommentVariables.entrySet()) {
			CommentDirectiveParser.findCommentValue(source, entry.getKey()).ifPresent(value -> {
				try {
					entry.getValue().accept(Float.parseFloat(value));
				} catch (NumberFormatException e) {
					ShaderLogger.LOGGER.error("Failed to process comment directive "
							+ entry.getKey() + ": " + value + " is not a valid float value", e);
				}
			});
		}
	}

	public void processDirective(ConstDirectiveParser.ConstDirective directive) {
		final ConstDirectiveParser.Type type = directive.getType();
		final String key = directive.getKey();
		final String value = directive.getValue();

		if (type == ConstDirectiveParser.Type.BOOL) {
			BooleanConsumer consumer = booleanConstVariables.get(key);

			if (consumer != null) {
				if ("true".equals(value)) {
					consumer.accept(true);
				} else if ("false".equals(value)) {
					consumer.accept(false);
				} else {
					ShaderLogger.LOGGER.error("Failed to process " + directive + ": " + value + " is not a valid boolean value");
				}

				return;
			}

			if (ShaderLogger.ENABLE_DEBUG) {
				// Only logspam in dev
				ShaderLogger.LOGGER.info("Found potential unhandled directive: " + directive);
			}

			typeCheckHelper("int", intConstVariables, directive);
			typeCheckHelper("int", stringConstVariables, directive);
			typeCheckHelper("float", floatConstVariables, directive);
			typeCheckHelper("vec4", vec4ConstVariables, directive);
		} else if (type == ConstDirectiveParser.Type.INT) {
			// GLSL does not actually have a string type, so string constant directives use "const int" instead.
			Consumer<String> stringConsumer = stringConstVariables.get(key);

			if (stringConsumer != null) {
				stringConsumer.accept(value);

				return;
			}

			IntConsumer intConsumer = intConstVariables.get(key);

			if (intConsumer != null) {
				try {
					intConsumer.accept(ConstDirectiveParser.parseGlslInt(value));
				} catch (NumberFormatException e) {
					ShaderLogger.LOGGER.error("Failed to process " + directive, e);
				}

				return;
			}

			if (ShaderLogger.ENABLE_DEBUG) {
				// Only logspam in dev
				ShaderLogger.LOGGER.info("Found potential unhandled directive: " + directive);
			}

			typeCheckHelper("bool", booleanConstVariables, directive);
			typeCheckHelper("float", floatConstVariables, directive);
			typeCheckHelper("vec4", vec4ConstVariables, directive);
		} else if (type == ConstDirectiveParser.Type.FLOAT) {
			FloatConsumer consumer = floatConstVariables.get(key);

			if (consumer != null) {
				try {
					consumer.accept(Float.parseFloat(value));
				} catch (NumberFormatException e) {
					ShaderLogger.LOGGER.error("Failed to process " + directive, e);
				}

				return;
			}

			if (ShaderLogger.ENABLE_DEBUG) {
				// Only logspam in dev
				ShaderLogger.LOGGER.info("Found potential unhandled directive: " + directive);
			}

			typeCheckHelper("bool", booleanConstVariables, directive);
			typeCheckHelper("int", intConstVariables, directive);
			typeCheckHelper("int", stringConstVariables, directive);
			typeCheckHelper("vec4", vec4ConstVariables, directive);
		} else if (type == ConstDirectiveParser.Type.VEC2) {
			Consumer<Vector2f> consumer = vec2ConstVariables.get(key);

			if (consumer != null) {
				if (!value.startsWith("vec2")) {
					ShaderLogger.LOGGER.error("Failed to process " + directive + ": value was not a valid vec2 constructor");
					return;
				}

				String vec2Args = value.substring("vec2".length()).trim();

				if (!vec2Args.startsWith("(") || !vec2Args.endsWith(")")) {
					ShaderLogger.LOGGER.error("Failed to process " + directive + ": value was not a valid vec2 constructor");
					return;
				}

				vec2Args = vec2Args.substring(1, vec2Args.length() - 1);

				String[] parts = vec2Args.split(",");

				for (int i = 0; i < parts.length; i++) {
					parts[i] = parts[i].trim();
				}

				if (parts.length == 1) {
					// GLSL splat: vec2(0.5) repeats the one scalar in every component.
					String only = parts[0];
					parts = new String[2];
					java.util.Arrays.fill(parts, only);
				}

				if (parts.length != 2) {
					ShaderLogger.LOGGER.error("Failed to process " + directive +
						": expected 2 arguments to a vec2 constructor, got " + parts.length);
					return;
				}

				try {
					consumer.accept(new Vector2f(
						Float.parseFloat(parts[0]),
						Float.parseFloat(parts[1])
					));
				} catch (NumberFormatException e) {
					ShaderLogger.LOGGER.error("Failed to process " + directive, e);
				}

				return;
			}

			typeCheckHelper("bool", booleanConstVariables, directive);
			typeCheckHelper("int", intConstVariables, directive);
			typeCheckHelper("int", stringConstVariables, directive);
			typeCheckHelper("float", floatConstVariables, directive);
		} else if (type == ConstDirectiveParser.Type.IVEC3) {
			Consumer<Vector3i> consumer = ivec3ConstVariables.get(key);

			if (consumer != null) {
				if (!value.startsWith("ivec3")) {
					ShaderLogger.LOGGER.error("Failed to process " + directive + ": value was not a valid ivec3 constructor");
					return;
				}

				String ivec3Args = value.substring("ivec3".length()).trim();

				if (!ivec3Args.startsWith("(") || !ivec3Args.endsWith(")")) {
					ShaderLogger.LOGGER.error("Failed to process " + directive + ": value was not a valid ivec3 constructor");
					return;
				}

				ivec3Args = ivec3Args.substring(1, ivec3Args.length() - 1);

				String[] parts = ivec3Args.split(",");

				for (int i = 0; i < parts.length; i++) {
					parts[i] = parts[i].trim();
				}

				if (parts.length == 1) {
					// GLSL splat: ivec3(0.5) repeats the one scalar in every component.
					String only = parts[0];
					parts = new String[3];
					java.util.Arrays.fill(parts, only);
				}

				if (parts.length != 3) {
					ShaderLogger.LOGGER.error("Failed to process " + directive +
						": expected 3 arguments to a ivec3 constructor, got " + parts.length);
					return;
				}

				try {
					consumer.accept(new Vector3i(
						ConstDirectiveParser.parseGlslInt(parts[0]),
						ConstDirectiveParser.parseGlslInt(parts[1]),
						ConstDirectiveParser.parseGlslInt(parts[2])
					));
				} catch (NumberFormatException e) {
					ShaderLogger.LOGGER.error("Failed to process " + directive, e);
				}

				return;
			}

			typeCheckHelper("bool", booleanConstVariables, directive);
			typeCheckHelper("int", intConstVariables, directive);
			typeCheckHelper("int", stringConstVariables, directive);
			typeCheckHelper("float", floatConstVariables, directive);
		} else if (type == ConstDirectiveParser.Type.VEC4) {
			Consumer<Vector4f> consumer = vec4ConstVariables.get(key);

			if (consumer != null) {
				if (!value.startsWith("vec4")) {
					ShaderLogger.LOGGER.error("Failed to process " + directive + ": value was not a valid vec4 constructor");
					return;
				}

				String vec4Args = value.substring("vec4".length()).trim();

				if (!vec4Args.startsWith("(") || !vec4Args.endsWith(")")) {
					ShaderLogger.LOGGER.error("Failed to process " + directive + ": value was not a valid vec4 constructor");
					return;
				}

				vec4Args = vec4Args.substring(1, vec4Args.length() - 1);

				String[] parts = vec4Args.split(",");

				for (int i = 0; i < parts.length; i++) {
					parts[i] = parts[i].trim();
				}

				if (parts.length == 1) {
					// GLSL splat: vec4(0.5) repeats the one scalar in every component.
					String only = parts[0];
					parts = new String[4];
					java.util.Arrays.fill(parts, only);
				}

				if (parts.length != 4) {
					ShaderLogger.LOGGER.error("Failed to process " + directive +
						": expected 4 arguments to a vec4 constructor, got " + parts.length);
					return;
				}

				try {
					consumer.accept(new Vector4f(
						Float.parseFloat(parts[0]),
						Float.parseFloat(parts[1]),
						Float.parseFloat(parts[2]),
						Float.parseFloat(parts[3])
					));
				} catch (NumberFormatException e) {
					ShaderLogger.LOGGER.error("Failed to process " + directive, e);
				}

				return;
			}

			typeCheckHelper("bool", booleanConstVariables, directive);
			typeCheckHelper("int", intConstVariables, directive);
			typeCheckHelper("int", stringConstVariables, directive);
			typeCheckHelper("float", floatConstVariables, directive);
		}
	}

	private void typeCheckHelper(String expected, Map<String, ? extends Object> candidates, ConstDirectiveParser.ConstDirective directive) {
		if (candidates.containsKey(directive.getKey())) {
			ShaderLogger.LOGGER.warn("Ignoring " + directive + " because it is of the wrong type, a type of " + expected + " is expected.");
		}
	}

	@Override
	public void acceptUniformDirective(String name, Runnable onDetected) {
		// TODO
		if (ShaderLogger.ENABLE_DEBUG) {
			ShaderLogger.LOGGER.warn("Not looking for a uniform directive with the name " + name + " since this type of directive is not currently supported.");
		}
	}

	@Override
	public void acceptCommentStringDirective(String name, Consumer<String> consumer) {
		stringCommentVariables.put(name, consumer);
	}

	@Override
	public void acceptCommentIntDirective(String name, IntConsumer consumer) {
		intCommentVariables.put(name, consumer);
	}

	@Override
	public void acceptCommentFloatDirective(String name, FloatConsumer consumer) {
		floatCommentVariables.put(name, consumer);
	}

	@Override
	public void acceptConstBooleanDirective(String name, BooleanConsumer consumer) {
		booleanConstVariables.put(name, consumer);
	}

	@Override
	public void acceptConstStringDirective(String name, Consumer<String> consumer) {
		stringConstVariables.put(name, consumer);
	}

	@Override
	public void acceptConstIntDirective(String name, IntConsumer consumer) {
		intConstVariables.put(name, consumer);
	}

	@Override
	public void acceptConstFloatDirective(String name, FloatConsumer consumer) {
		floatConstVariables.put(name, consumer);
	}

	@Override
	public void acceptConstVec2Directive(String name, Consumer<Vector2f> consumer) {
		vec2ConstVariables.put(name, consumer);
	}

	@Override
	public void acceptConstIVec3Directive(String name, Consumer<Vector3i> consumer) {
		ivec3ConstVariables.put(name, consumer);
	}

	@Override
	public void acceptConstVec4Directive(String name, Consumer<Vector4f> consumer) {
		vec4ConstVariables.put(name, consumer);
	}
}
