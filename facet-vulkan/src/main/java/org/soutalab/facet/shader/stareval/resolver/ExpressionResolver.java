package org.soutalab.facet.shader.stareval.resolver;

import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import org.soutalab.facet.shader.stareval.element.ExpressionElement;
import org.soutalab.facet.shader.stareval.element.token.IdToken;
import org.soutalab.facet.shader.stareval.element.token.NumberToken;
import org.soutalab.facet.shader.stareval.element.tree.AccessExpressionElement;
import org.soutalab.facet.shader.stareval.element.tree.BinaryExpressionElement;
import org.soutalab.facet.shader.stareval.element.tree.FunctionCall;
import org.soutalab.facet.shader.stareval.element.tree.UnaryExpressionElement;
import org.soutalab.facet.shader.stareval.expression.CallExpression;
import org.soutalab.facet.shader.stareval.expression.ConstantExpression;
import org.soutalab.facet.shader.stareval.expression.Expression;
import org.soutalab.facet.shader.stareval.expression.VariableExpression;
import org.soutalab.facet.shader.stareval.function.FunctionContext;
import org.soutalab.facet.shader.stareval.function.FunctionResolver;
import org.soutalab.facet.shader.stareval.function.FunctionReturn;
import org.soutalab.facet.shader.stareval.function.Type;
import org.soutalab.facet.shader.stareval.function.TypedFunction;
import org.soutalab.facet.shader.stareval.function.TypedFunction.Parameter;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Supplier;

public class ExpressionResolver {
	private final FunctionResolver functionResolver;
	private final Function<String, Type> variableTypeMap;
	private final boolean enableDebugging;
	private final Map<String, ConstantExpression> numbers = new Object2ObjectOpenHashMap<>();
	private List<String> logs;

	public ExpressionResolver(FunctionResolver functionResolver, Function<String, Type> variableTypeMap) {
		this(functionResolver, variableTypeMap, false);
	}


	public ExpressionResolver(FunctionResolver functionResolver, Function<String, Type> variableTypeMap, boolean enableDebugging) {
		this.functionResolver = functionResolver;
		this.variableTypeMap = variableTypeMap;
		this.enableDebugging = enableDebugging;
	}

	public Expression resolveExpression(Type targetType, ExpressionElement expression) {
		this.clearLogs();
		Expression result = this.resolveExpressionInternal(targetType, expression, true, true);
		if (result != null) {
			return result;
		}
		throw new RuntimeException("Couldn't resolve: \n" + String.join("\n", this.extractLogs()));
	}

	Expression resolveCallExpressionInternal(
		Type targetType,
		String name,
		List<? extends ExpressionElement> inner,
		boolean implicit
	) {
		int innerLength = inner.size();
		Expression result = null;
		TypedFunction resultFunction = null;
		functions:
		for (TypedFunction f : this.functionResolver.resolve(name, targetType)) {
			Parameter[] paramTypes = f.getParameters();
			if (paramTypes.length != innerLength)
				continue;

			Expression[] params = new Expression[innerLength];
			for (int i = 0; i < innerLength; i++) {
				ExpressionElement paramExpression = inner.get(i);
				Parameter param = paramTypes[i];
				if (param.constant() && !(paramExpression instanceof NumberToken)) {
					// not a constant
					continue functions;
				}

				Expression expression = this.resolveExpressionInternal(param.type(), paramExpression,
					!implicit || innerLength > 1, implicit);
				if (expression == null)
					continue functions;
				params[i] = expression;
			}
			// FIXME
			if (result != null && f.priority() == resultFunction.priority()) {
				throw new RuntimeException("Ambiguity, \n\told: " + TypedFunction.format(resultFunction, "") + "\n\tnew: " + TypedFunction.format(f, ""));
			} else if (resultFunction == null || f.priority() >= resultFunction.priority()) {
				result = new CallExpression(f, params);
				resultFunction = f;
			}
		}
		return result;
	}

	private Expression resolveCallExpression(
		Type targetType,
		String name,
		List<? extends ExpressionElement> inner,
		boolean allowNonImplicit,
		boolean allowImplicit) {

		this.log("[DEBUG] resolving function %s with args %s to type %s",
			name, inner, targetType);

		Expression result = null;

		if (allowNonImplicit) {
			result = this.resolveCallExpressionInternal(targetType, name, inner, false);
		}

		if (result != null) {
			this.log("[DEBUG] resolved function %s with args %s to type %s directly",
				name, inner, targetType);
			return result;
		} else if (!allowImplicit) {
			this.log("[DEBUG] Failed to resolve function %s with args %s to type %s directly",
				name, inner, targetType);
			return null;
		}

		List<? extends TypedFunction> casts = this.functionResolver.resolve("<cast>", targetType);

		for (TypedFunction f : casts) {
			Expression u = this.resolveCallExpression(f.getParameters()[0].type(), name, inner, true, true);
			if (u == null)
				continue;
			if (result != null)
				throw new RuntimeException("Ambiguity");
			result = new CallExpression(f, new Expression[]{u});
		}
		if (result != null) {
			this.log("[DEBUG] resolved function %s with args %s to type %s using only final cast",
				name, inner, targetType);
			return result;
		}

		result = this.resolveCallExpressionInternal(targetType, name, inner, true);
		if (result != null) {
			this.log("[DEBUG] resolved function %s with args %s to type %s using implicit inner casts",
				name, inner, targetType);
		} else {
			this.log("[DEBUG] failed to resolve function %s with args %s to type %s",
				name, inner, targetType);
		}
		return result;
	}

	public List<String> extractLogs() {
		List<String> old = this.logs;
		this.clearLogs();
		return old;
	}

	public void clearLogs() {
		this.logs = new ArrayList<>();
	}

	private void log(String str) {
		if (this.enableDebugging)
			this.logs.add(str);
	}

	private void log(String str, Object... args) {
		if (this.enableDebugging)
			this.logs.add(String.format(str, args));
	}

	private void log(Supplier<String> str) {
		if (this.enableDebugging)
			this.log(str.get());
	}

	private Expression resolveExpressionInternal(
		Type targetType,
		ExpressionElement expression,
		boolean allowNonImplicit,
		boolean allowImplicit) {
		Expression castable;
		Type innerType;

		this.log("[DEBUG] resolving %s to type %s (%d%d)",
			expression, targetType, allowNonImplicit ? 1 : 0, allowImplicit ? 1 : 0);

        if (expression instanceof UnaryExpressionElement token) {
            return this.resolveCallExpression(targetType, token.op().name(), Collections.singletonList(token.inner()),
                allowNonImplicit, allowImplicit);
        } else if (expression instanceof BinaryExpressionElement token) {
            return this.resolveCallExpression(targetType, token.op().name(), List.of(token.left(), token.right()),
                allowNonImplicit, allowImplicit);
        } else if (expression instanceof FunctionCall token) {
            return this.resolveCallExpression(targetType, token.id(), token.args(),
                allowNonImplicit, allowImplicit);
        } else if (expression instanceof AccessExpressionElement token) {
            return this.resolveCallExpression(targetType, "<access$" + token.index() + ">",
                Collections.singletonList(token.base()),
                allowNonImplicit, allowImplicit);
        } else if (expression instanceof NumberToken token) {
            ConstantExpression exp = this.resolveNumber(token.getNumber());
            if (exp.getType().equals(targetType)) {
                this.log("[DEBUG] resolved constant %s to type %s", token.getNumber(), targetType);
                return exp;
            }
            // TODO: implicit casting is split up too much
            if (!allowImplicit) {
                this.log("[DEBUG] failed to resolve constant %s (of type %s) to type %s without implicit casts",
                    token.getNumber(), exp.getType(), targetType);
                return null;
            }
            this.log("[DEBUG] trying implicit casts to resolve constant %s (of type %s) to type %s",
                token.getNumber(), exp.getType(), targetType);
            castable = exp;
            innerType = exp.getType();
        } else if (expression instanceof IdToken token) {
            final String name = token.getId();
            Type type = this.variableTypeMap.apply(name);
            if (type == null) {
                ConstantExpression literal = this.resolveBooleanLiteral(name);
                if (literal == null)
                    throw new RuntimeException("Unknown variable: " + name);
                if (literal.getType().equals(targetType)) {
                    this.log("[DEBUG] resolved literal %s to type %s", name, targetType);
                    return literal;
                }
                if (!allowImplicit) {
                    this.log("[DEBUG] failed to resolve literal %s (of type %s) to type %s without implicit casts",
                        name, literal.getType(), targetType);
                    return null;
                }
                castable = literal;
                innerType = literal.getType();
            } else if (type.equals(targetType)) {
                log("[DEBUG] resolved variable %s to type %s", name, targetType);
                // TODO: We should add a variable provider (and have this as default)
                //       doing so would remove the need for a FunctionContext.
                return new VariableExpression() {
                    @Override
                    public void evaluateTo(FunctionContext c, FunctionReturn r) {
                        c.getVariable(name).evaluateTo(c, r);
                    }

                    @Override
                    public Expression partialEval(FunctionContext context, FunctionReturn functionReturn) {
                        return context.hasVariable(name) ? context.getVariable(name) : this;
                    }
                };
            } else {
                if (!allowImplicit) {
                    log("[DEBUG] failed to resolve variable %s (of type %s) to type %s without implicit casts",
                        name, type, targetType);
                    return null;
                }
                // TODO duplicate of above
                castable = new VariableExpression() {
                    @Override
                    public void evaluateTo(FunctionContext c, FunctionReturn r) {
                        c.getVariable(name).evaluateTo(c, r);
                    }

                    @Override
                    public Expression partialEval(FunctionContext context, FunctionReturn functionReturn) {
                        return context.hasVariable(name) ? context.getVariable(name) : this;
                    }
                };
                innerType = type;
            }
        } else {
            throw new RuntimeException("unexpected token: " + expression.toString());
        }

		List<? extends TypedFunction> casts = this.functionResolver.resolve("<cast>", targetType);

		for (TypedFunction f : casts) {
			if (f.getParameters()[0].type().equals(innerType)) {
				this.log("[DEBUG] resolved %s to type %s using implicit casts",
					expression, targetType);
				return new CallExpression(f, new Expression[]{castable});
			}
		}
		this.log("[DEBUG] failed to resolved %s to type %s, even using implicit casts", expression, targetType);
		return null;
	}

	private ConstantExpression resolveBooleanLiteral(String name) {
		final boolean value;
		if (name.equals("true")) {
			value = true;
		} else if (name.equals("false")) {
			value = false;
		} else {
			return null;
		}
		return new ConstantExpression(Type.Boolean) {
			@Override
			public void evaluateTo(FunctionContext context, FunctionReturn functionReturn) {
				functionReturn.booleanReturn = value;
			}
		};
	}

	private ConstantExpression resolveNumber(String s) {
		return this.numbers.computeIfAbsent(s, str -> {
			NumberFormatException p;
			boolean radixLiteral = false;
			// GLSL unsigned suffix (1u, 0xFFu): Facet has no uint
			// type, so the unsigned 32-bit value's bits are carried
			// in the signed int, as pack/unpack already do. A
			// suffixed literal must parse as an unsigned integer in
			// its radix or be refused; it never falls through to
			// the float form. Bare literals are unchanged.
			boolean unsignedLiteral = str.length() >= 2
					&& (str.charAt(str.length() - 1) == 'u' || str.charAt(str.length() - 1) == 'U');
			// The literal's digits are str[0, end): the unsigned suffix
			// and any radix prefix are bounds, not substring copies.
			// The bounds parse overloads read exactly the characters
			// the copies held, so values and refusals are unchanged;
			// only the NumberFormatException cause wording differs
			// (the JDK bounds overload names the error index).
			int end = unsignedLiteral ? str.length() - 1 : str.length();
			try {
				final int val;
				if (end >= 2 && str.charAt(0) == '0') {
					final char prefix = str.charAt(1);
					if (prefix == 'b' || prefix == 'B') {
						radixLiteral = true;
						val = unsignedLiteral
								? Integer.parseUnsignedInt(str, 2, end, 2)
								: Integer.parseInt(str, 2, end, 2);
					} else if (prefix == 'x' || prefix == 'X') {
						radixLiteral = true;
						val = unsignedLiteral
								? Integer.parseUnsignedInt(str, 2, end, 16)
								: Integer.parseInt(str, 2, end, 16);
					} else if (isAllDigits(str, 1, end)) {
						radixLiteral = true;
						val = unsignedLiteral
								? Integer.parseUnsignedInt(str, 1, end, 8)
								: Integer.parseInt(str, 1, end, 8);
					} else if (unsignedLiteral) {
						radixLiteral = true;
						val = Integer.parseUnsignedInt(str, 0, end, 10);
					} else {
						val = Integer.parseInt(str);
					}
				} else if (unsignedLiteral) {
					radixLiteral = true;
					val = Integer.parseUnsignedInt(str, 0, end, 10);
				} else
					val = Integer.parseInt(str);

				return new ConstantExpression(Type.Int) {
					@Override
					public void evaluateTo(FunctionContext context, FunctionReturn functionReturn) {
						functionReturn.intReturn = val;
					}
				};
			} catch (NumberFormatException ex) {
				p = ex;
			}

			// A literal written in a radix form must parse in that radix or be
			// refused; it must never fall through to Float.parseFloat, which
			// would silently re-read it as a decimal float (08 -> 8.0,
			// 020000000000 -> 2.0e10).
			if (radixLiteral) {
				throw new RuntimeException("Illegal number: " + str, p);
			}

			// Float.parseFloat also accepts the Java-only double suffix
			// (1d, 1.0d, 1e3D), landing it as a canonical float constant
			// even though this grammar's float suffix is f. A trailing
			// d/D here is garbled and refuses like other bad literals;
			// a hex literal ending in d (0x1d) already resolved as an
			// integer above and never reaches this fallback.
			if (str.endsWith("d") || str.endsWith("D")) {
				throw new RuntimeException("Illegal number: " + str, p);
			}

			try {
				final float res = Float.parseFloat(str);
				if (!Float.isFinite(res)) {
					throw new RuntimeException("Illegal number: " + str);
				}
				return new ConstantExpression(Type.Float) {
					@Override
					public void evaluateTo(FunctionContext context, FunctionReturn functionReturn) {
						functionReturn.floatReturn = res;
					}
				};
			} catch (NumberFormatException ex) {
				RuntimeException exception = new RuntimeException("Illegal number: " + str, ex);
				exception.addSuppressed(p);
				throw exception;
			}
		});
	}

	private static boolean isAllDigits(String str, int from, int end) {
		for (int i = from; i < end; i++) {
			char c = str.charAt(i);
			if (c < '0' || c > '9') {
				return false;
			}
		}
		return true;
	}
}
