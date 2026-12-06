package org.soutalab.facet.core.cem;

import java.util.Objects;

/**
 * One ordered animation assignment {@code targetPart.variable = expr} inside a custom part's
 * update plan. Executed strictly sequentially with live read-after-write semantics.
 */
public record CemAnimation(
        int targetPartIndex,
        CemVariableType variable,
        CemExpr expression) {

    public CemAnimation {
        if (targetPartIndex < 0) {
            throw new IllegalArgumentException("targetPartIndex must be >= 0");
        }
        Objects.requireNonNull(variable, "variable");
        Objects.requireNonNull(expression, "expression");
        if (expression.type() != CemExpr.Type.FLOAT) {
            throw new IllegalArgumentException("CEM animation expression must be FLOAT");
        }
    }

    public void execute(CemState state, CemRenderContext ctx) {
        float val = expression.evalFloat(state, ctx);
        state.set(targetPartIndex, variable, val);
    }
}
