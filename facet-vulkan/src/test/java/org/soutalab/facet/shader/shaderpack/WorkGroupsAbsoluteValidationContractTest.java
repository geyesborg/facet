package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.joml.Vector3i;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.shader.PackExecutionPlan.OrderedPass.ComputeDispatch;

/**
 * {@code workGroups} counts are the compute dispatch's exact group
 * counts. The parser stored them verbatim, so a zero axis rode into
 * the plan and the executor silently clamped it to one group, while
 * a negative axis threw out of the compiler when it built the
 * {@code Absolute} record. A non-positive count must be refused at
 * parse time, like a malformed directive (the {@code
 * workGroupsRender} shape from #2995), leaving the relative or cover
 * dispatch — or an earlier valid declaration — in place, and the
 * plan record must not admit one either.
 */
class WorkGroupsAbsoluteValidationContractTest {

    private static ComputeSource parse(String value) {
        ComputeSource source = new ComputeSource("comp", "", null);
        parseInto(source, value);
        return source;
    }

    private static void parseInto(ComputeSource source, String value) {
        ComputeDirectiveParser.setComputeWorkGroups(source,
                new ConstDirectiveParser.ConstDirective(
                        ConstDirectiveParser.Type.IVEC3, "workGroups", value));
    }

    @Test
    void zeroAxesAreRefusedAtParseTime() {
        assertNull(parse("ivec3(0, 4, 2)").getWorkGroups());
        assertNull(parse("ivec3(8, 0, 2)").getWorkGroups());
        assertNull(parse("ivec3(8, 4, 0)").getWorkGroups());
        // Splat form of the same.
        assertNull(parse("ivec3(0)").getWorkGroups());
    }

    @Test
    void negativeAxesAreRefusedAtParseTime() {
        assertNull(parse("ivec3(-1, 4, 2)").getWorkGroups());
        assertNull(parse("ivec3(8, -4, 2)").getWorkGroups());
        assertNull(parse("ivec3(8, 4, -2)").getWorkGroups());
        assertNull(parse("ivec3(-3)").getWorkGroups());
    }

    @Test
    void refusedDeclarationKeepsEarlierValidCounts() {
        ComputeSource source = parse("ivec3(8, 4, 2)");
        parseInto(source, "ivec3(0, 1, 1)");
        assertEquals(new Vector3i(8, 4, 2), source.getWorkGroups());
        parseInto(source, "ivec3(-1, 1, 1)");
        assertEquals(new Vector3i(8, 4, 2), source.getWorkGroups());
    }

    @Test
    void validCountsStillParse() {
        assertEquals(new Vector3i(8, 4, 2), parse("ivec3(8, 4, 2)").getWorkGroups());
        assertEquals(new Vector3i(1, 1, 1), parse("ivec3(1, 1, 1)").getWorkGroups());
        assertEquals(new Vector3i(4, 4, 4), parse("ivec3(4)").getWorkGroups());
    }

    @Test
    void planRecordRefusesNonPositiveCounts() {
        assertThrows(IllegalArgumentException.class,
                () -> new ComputeDispatch.Absolute(0, 4, 2));
        assertThrows(IllegalArgumentException.class,
                () -> new ComputeDispatch.Absolute(8, 0, 2));
        assertThrows(IllegalArgumentException.class,
                () -> new ComputeDispatch.Absolute(8, 4, 0));
        assertThrows(IllegalArgumentException.class,
                () -> new ComputeDispatch.Absolute(-1, 4, 2));
        assertEquals(new ComputeDispatch.Absolute(8, 4, 2),
                new ComputeDispatch.Absolute(8, 4, 2));
    }
}
