/*
 * Derived from Iris / Angelica shader pack interpreter (LGPL-3.0).
 * Adapted natively for Facet Vulkan 1.3: evaluates stareval custom uniforms in topological order
 * and exposes them for single-block std140 packing into FFM MemorySegment.
 */
package org.soutalab.facet.shader.uniforms.custom;

import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import org.soutalab.facet.shader.ShaderLogger;
import org.soutalab.facet.shader.model.UniformHolder;
import org.soutalab.facet.shader.parsing.IrisFunctions;
import org.soutalab.facet.shader.parsing.IrisOptions;
import org.soutalab.facet.shader.parsing.MatrixType;
import org.soutalab.facet.shader.parsing.VectorType;
import org.soutalab.facet.shader.stareval.element.ExpressionElement;
import org.soutalab.facet.shader.stareval.element.tree.AccessExpressionElement;
import org.soutalab.facet.shader.stareval.element.tree.BinaryExpressionElement;
import org.soutalab.facet.shader.stareval.element.tree.FunctionCall;
import org.soutalab.facet.shader.stareval.element.tree.UnaryExpressionElement;
import org.soutalab.facet.shader.stareval.expression.Expression;
import org.soutalab.facet.shader.stareval.expression.VariableExpression;
import org.soutalab.facet.shader.stareval.function.FunctionContext;
import org.soutalab.facet.shader.stareval.function.FunctionReturn;
import org.soutalab.facet.shader.stareval.function.Type;
import org.soutalab.facet.shader.stareval.parser.Parser;
import org.soutalab.facet.shader.stareval.resolver.ExpressionResolver;
import org.soutalab.facet.shader.uniforms.custom.cached.CachedUniform;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

public class CustomUniforms implements FunctionContext {
    private final Map<String, CachedUniform> variables = new Object2ObjectLinkedOpenHashMap<>();
    private final Map<String, Expression> variablesExpressions = new Object2ObjectLinkedOpenHashMap<>();
    private final Set<String> exportedUniformNames = new ObjectOpenHashSet<>();
    private final CustomUniformFixedInputUniformsHolder inputHolder;
    private final List<CachedUniform> uniformOrder;
    private final List<String> droppedVariableNames;

    private CustomUniforms(CustomUniformFixedInputUniformsHolder inputHolder, Map<String, Builder.Variable> variableSpecs) {
        this.inputHolder = inputHolder;
        ExpressionResolver resolver = new ExpressionResolver(
                IrisFunctions.functions,
                name -> {
                    Type type = this.inputHolder.getType(name);
                    if (type != null) {
                        return type;
                    }
                    Builder.Variable variable = variableSpecs.get(name);
                    return variable != null ? variable.type : null;
                },
                true);

        // A declared variable named like a built-in input collides with it: the fixed-input
        // holder wins every lookup, so the declaration was never read, yet it was still exported
        // under the same name as the built-in (two entries, one name). Drop it, and name it.
        Set<String> collidingNames = new java.util.LinkedHashSet<>();
        for (Builder.Variable variable : variableSpecs.values()) {
            if (this.inputHolder.get(variable.name) != null) {
                collidingNames.add(variable.name);
                continue;
            }
            try {
                Expression expression = resolver.resolveExpression(variable.type, variable.expression);
                CachedUniform cachedUniform = CachedUniform.forExpression(variable.name, variable.type, expression, this);
                this.variables.put(cachedUniform.getName(), cachedUniform);
                this.variablesExpressions.put(cachedUniform.getName(), expression);
                if (variable.uniform) {
                    this.exportedUniformNames.add(variable.name);
                }
            } catch (Exception e) {
                ShaderLogger.LOGGER.warn("Failed to resolve custom uniform {}: {}", variable.name, e.getMessage());
            }
        }

        // Topological sort of custom variables based on dependency expressions
        Map<CachedUniform, List<CachedUniform>> requiredBy = new Object2ObjectOpenHashMap<>();
        Object2IntMap<CachedUniform> dependsOnCount = new Object2IntOpenHashMap<>();

        for (CachedUniform input : this.inputHolder.getAll()) {
            requiredBy.put(input, new ObjectArrayList<>());
        }
        for (CachedUniform variable : this.variables.values()) {
            requiredBy.put(variable, new ObjectArrayList<>());
        }

        FunctionReturn functionReturn = new FunctionReturn();
        Set<VariableExpression> requires = new ObjectOpenHashSet<>();
        Set<CachedUniform> brokenUniforms = new ObjectOpenHashSet<>();

        for (Map.Entry<String, Expression> entry : this.variablesExpressions.entrySet()) {
            requires.clear();
            entry.getValue().listVariables(requires);
            if (requires.isEmpty()) {
                continue;
            }
            CachedUniform uniform = this.variables.get(entry.getKey());
            List<CachedUniform> dependencies = new ArrayList<>();
            for (VariableExpression v : requires) {
                Expression evaluated = v.partialEval(this, functionReturn);
                if (evaluated instanceof CachedUniform cu) {
                    dependencies.add(cu);
                } else {
                    brokenUniforms.add(uniform);
                }
            }
            if (!dependencies.isEmpty()) {
                dependsOnCount.put(uniform, dependencies.size());
                for (CachedUniform dep : dependencies) {
                    requiredBy.computeIfAbsent(dep, k -> new ObjectArrayList<>()).add(uniform);
                }
            }
        }

        List<CachedUniform> ordered = new ArrayList<>();
        for (CachedUniform input : this.inputHolder.getAll()) {
            ordered.add(input);
        }
        for (CachedUniform variable : this.variables.values()) {
            if (dependsOnCount.getInt(variable) == 0 && !brokenUniforms.contains(variable)) {
                ordered.add(variable);
            }
        }

        for (int i = 0; i < ordered.size(); i++) {
            CachedUniform current = ordered.get(i);
            List<CachedUniform> dependents = requiredBy.get(current);
            if (dependents == null) {
                continue;
            }
            for (CachedUniform dep : dependents) {
                if (brokenUniforms.contains(dep)) {
                    continue;
                }
                int remaining = dependsOnCount.getInt(dep) - 1;
                dependsOnCount.put(dep, remaining);
                if (remaining == 0) {
                    ordered.add(dep);
                }
            }
        }

        this.uniformOrder = Collections.unmodifiableList(ordered);

        // Anything declared but never ordered is a cycle member, broken by an
        // unresolvable dependency, or a dependent of one of those. It exports
        // nothing, so name every dropped variable instead of vanishing silently.
        Set<CachedUniform> orderedSet = Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        orderedSet.addAll(ordered);
        List<String> allDropped = new ArrayList<>();
        List<String> dropped = new ArrayList<>();
        for (Builder.Variable spec : variableSpecs.values()) {
            CachedUniform variable = this.variables.get(spec.name);
            if (collidingNames.contains(spec.name)) {
                allDropped.add(spec.name);
            } else if (variable != null && !orderedSet.contains(variable)) {
                allDropped.add(spec.name);
                dropped.add(spec.name);
            }
        }
        this.droppedVariableNames = Collections.unmodifiableList(allDropped);
        if (!collidingNames.isEmpty()) {
            ShaderLogger.LOGGER.warn(
                    "Dropping custom uniform variable(s) named like a built-in input: {}", collidingNames);
        }
        if (!dropped.isEmpty()) {
            ShaderLogger.LOGGER.warn(
                    "Dropping custom uniform variable(s) with cyclic or broken dependencies: {}", dropped);
        }
    }

    /** Declared variables dropped by the topological sort, in declaration order. */
    public List<String> getDroppedVariableNames() {
        return droppedVariableNames;
    }

    public void updateAll() {
        // Indexed loop: the unmodifiable List iterator would allocate one object per frame.
        for (int i = 0; i < uniformOrder.size(); i++) {
            uniformOrder.get(i).update();
        }
    }

    public List<CachedUniform> getExportedUniforms() {
        List<CachedUniform> result = new ArrayList<>();
        for (CachedUniform uniform : uniformOrder) {
            if (exportedUniformNames.contains(uniform.getName())) {
                result.add(uniform);
            }
        }
        return result;
    }

    @Override
    public CachedUniform getVariable(String name) {
        // Lookup order from the original: fixed inputs first, then custom variables.
        // Dropping the input fallback (returning null for builtin inputs) silently marked
        // every custom variable that depends on a builtin input as broken in the
        // topological ordering, which emptied the exported uniform set entirely.
        CachedUniform inputUniform = this.inputHolder.get(name);
        if (inputUniform != null) {
            return inputUniform;
        }
        CachedUniform customUniform = this.variables.get(name);
        if (customUniform != null) {
            return customUniform;
        }
        throw new RuntimeException("Unknown variable: " + name);
    }

    @Override
    public boolean hasVariable(String name) {
        return variables.containsKey(name) || inputHolder.get(name) != null;
    }

    public VariableExpression getVariableExpression(String name) {
        CachedUniform v = variables.get(name);
        if (v != null) {
            return v;
        }
        return inputHolder.get(name);
    }

    public static class Builder {
        private final Map<String, Variable> variables = new Object2ObjectLinkedOpenHashMap<>();

        public void addVariable(String type, String name, String expression, boolean isUniform) {
            if (variables.containsKey(name)) {
                ShaderLogger.LOGGER.warn("Duplicate custom uniform/variable: {}", name);
                return;
            }
            Type parsedType = parseType(type);
            if (parsedType == null) {
                ShaderLogger.LOGGER.warn("Unknown custom uniform type '{}' for '{}'", type, name);
                return;
            }
            try {
                ExpressionElement element = Parser.parse(expression, IrisOptions.options);
                if (expressionDepth(element) > MAX_EXPRESSION_DEPTH) {
                    // Resolution, evaluation and listVariables all recurse over this
                    // tree, so an over-deep expression (e.g. tens of thousands of
                    // unary minuses, which the iterative parser accepts) would escape
                    // as StackOverflowError - an Error the per-variable catch cannot
                    // see - instead of dropping this one uniform like every other
                    // unresolvable declaration. Refuse it here, at parse time.
                    ShaderLogger.LOGGER.warn(
                            "Dropping custom uniform {}: expression nested deeper than {} levels",
                            name, MAX_EXPRESSION_DEPTH);
                    return;
                }
                variables.put(name, new Variable(parsedType, name, element, isUniform));
            } catch (Exception e) {
                ShaderLogger.LOGGER.warn("Failed to parse custom uniform {} = {}: {}", name, expression, e.getMessage());
            }
        }

        /** Deepest expression tree resolution/evaluation will recurse over. */
        private static final int MAX_EXPRESSION_DEPTH = 256;

        /** Iterative tree depth, so measuring a hostile tree cannot overflow either. */
        private static int expressionDepth(ExpressionElement root) {
            int max = 0;
            ArrayDeque<ExpressionElement> stack = new ArrayDeque<>();
            ArrayDeque<Integer> depths = new ArrayDeque<>();
            stack.push(root);
            depths.push(1);
            while (!stack.isEmpty()) {
                ExpressionElement element = stack.pop();
                int depth = depths.pop();
                if (depth > MAX_EXPRESSION_DEPTH) {
                    return depth;
                }
                max = Math.max(max, depth);
                if (element instanceof UnaryExpressionElement unary) {
                    stack.push(unary.inner());
                    depths.push(depth + 1);
                } else if (element instanceof BinaryExpressionElement binary) {
                    stack.push(binary.left());
                    depths.push(depth + 1);
                    stack.push(binary.right());
                    depths.push(depth + 1);
                } else if (element instanceof FunctionCall call) {
                    for (ExpressionElement arg : call.args()) {
                        stack.push(arg);
                        depths.push(depth + 1);
                    }
                } else if (element instanceof AccessExpressionElement access) {
                    stack.push(access.base());
                    depths.push(depth + 1);
                }
            }
            return max;
        }

        private static Type parseType(String type) {
            return switch (type) {
                case "bool" -> Type.Boolean;
                case "int" -> Type.Int;
                case "float" -> Type.Float;
                case "vec2" -> VectorType.VEC2;
                case "vec3" -> VectorType.VEC3;
                case "vec4" -> VectorType.VEC4;
                case "ivec2" -> VectorType.I_VEC2;
                case "ivec3" -> VectorType.I_VEC3;
                case "ivec4" -> VectorType.I_VEC4;
                case "bvec2" -> VectorType.B_VEC2;
                case "bvec3" -> VectorType.B_VEC3;
                case "bvec4" -> VectorType.B_VEC4;
                case "mat2" -> MatrixType.MAT2;
                case "mat3" -> MatrixType.MAT3;
                case "mat4" -> MatrixType.MAT4;
                default -> null;
            };
        }

        public int variableCount() {
            return variables.size();
        }

        /**
         * Whether any declared variable's defining expression mentions the
         * identifier {@code name} directly. Compile-time detection helpers
         * (e.g. the centerDepthSmooth usage scan) need this because a pack
         * can consume a built-in input only through a custom uniform
         * definition in shaders.properties, without any GLSL source or
         * descriptor binding ever naming it. Transitive use through another
         * custom variable is covered by that variable's own definition,
         * which is scanned here as well. The walk is iterative, like
         * {@link #expressionDepth}, so hostile trees cannot overflow it.
         */
        public boolean referencesIdentifier(String name) {
            ArrayDeque<ExpressionElement> stack = new ArrayDeque<>();
            for (Variable variable : variables.values()) {
                stack.push(variable.expression());
                while (!stack.isEmpty()) {
                    ExpressionElement element = stack.pop();
                    if (element instanceof org.soutalab.facet.shader.stareval.element.token.IdToken id) {
                        if (id.getId().equals(name)) {
                            return true;
                        }
                    } else if (element instanceof UnaryExpressionElement unary) {
                        stack.push(unary.inner());
                    } else if (element instanceof BinaryExpressionElement binary) {
                        stack.push(binary.left());
                        stack.push(binary.right());
                    } else if (element instanceof FunctionCall call) {
                        for (ExpressionElement arg : call.args()) {
                            stack.push(arg);
                        }
                    } else if (element instanceof AccessExpressionElement access) {
                        stack.push(access.base());
                    }
                }
            }
            return false;
        }

        @SafeVarargs
        public final CustomUniforms build(Consumer<UniformHolder>... inputSuppliers) {
            CustomUniformFixedInputUniformsHolder.Builder holderBuilder = new CustomUniformFixedInputUniformsHolder.Builder();
            for (Consumer<UniformHolder> supplier : inputSuppliers) {
                if (supplier != null) {
                    supplier.accept(holderBuilder);
                }
            }
            return new CustomUniforms(holderBuilder.build(), variables);
        }

        record Variable(Type type, String name, ExpressionElement expression, boolean uniform) {
        }
    }
}
