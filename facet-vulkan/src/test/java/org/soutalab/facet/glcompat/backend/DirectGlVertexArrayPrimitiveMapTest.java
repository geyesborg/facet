package org.soutalab.facet.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.management.ThreadMXBean;
import java.lang.management.ManagementFactory;
import java.lang.reflect.Method;
import java.nio.IntBuffer;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * The vertex array record's attribute/binding ledgers are primitive-keyed:
 * {@code DirectGlDrawAssembler.hasDivisorAttrib} scans the attribs ledger on every
 * instanced draw, and attribute indices past the {@code Integer} cache made the
 * boxed form allocate on that path. Semantics must stay identical: creation is
 * on-absent-only (a repeat mutator call updates the same record), an absent index
 * reads as no record (the GL query answers 0 and creates nothing), an absent
 * binding leaves the attribute's own buffer/offset/stride in the resolved layout,
 * and the resolved layout stays in sorted guest-index order even though the
 * primitive map's iteration order is unspecified.
 */
class DirectGlVertexArrayPrimitiveMapTest {

    private static final int GL_FLOAT = 0x1406;
    private static final int GL_VERTEX_ATTRIB_ARRAY_ENABLED = 0x8622;
    private static final int GL_VERTEX_ATTRIB_ARRAY_SIZE = 0x8623;
    private static final int GL_VERTEX_ATTRIB_BINDING = 0x82D4;
    private static final int GL_VERTEX_ATTRIB_RELATIVE_OFFSET = 0x82D5;

    private static Object invoke(Object target, String name) throws Exception {
        Method method = target.getClass().getDeclaredMethod(name);
        method.setAccessible(true);
        return method.invoke(target);
    }

    private static Object invokeAccessor(Object target, String name) throws Exception {
        Method method = target.getClass().getDeclaredMethod(name);
        method.setAccessible(true);
        return method.invoke(target);
    }

    @Test
    void attribAndBindingSemanticsSurvivePastTheIntegerCache() throws Exception {
        DirectGlRuntime runtime = new DirectGlRuntime();
        DirectGlDrawAssembler assembler = runtime.drawAssembler;
        int vaoId = assembler.genVertexArrays();
        assembler.bindVertexArray(vaoId);
        DirectGlRecords.VertexArray vao = assembler.vertexArrays.get(vaoId);

        // Out-of-order creation at indices far past the Integer cache (127).
        assembler.vertexAttribPointer(300, 3, GL_FLOAT, false, 12, 4);
        assembler.vertexAttribPointer(5, 2, GL_FLOAT, false, 8, 0);
        assembler.vertexAttribPointer(1000, 4, GL_FLOAT, false, 16, 8);
        assembler.enableVertexAttribArray(300);
        assembler.enableVertexAttribArray(5);
        assembler.enableVertexAttribArray(1000);
        assertEquals(3, vao.attribs.size());

        // Create-on-absent-only: a repeat mutator call updates the same record.
        DirectGlRecords.Attrib before = vao.attribs.get(300);
        assembler.vertexAttribPointer(300, 1, GL_FLOAT, false, 4, 2);
        assertSame(before, vao.attribs.get(300), "repeat creation must reuse the record");
        assertEquals(3, vao.attribs.size());
        assertEquals(1, vao.attribs.get(300).size);

        // Absence reads as no record: the query answers 0 and creates nothing.
        assertNull(vao.attribs.get(301));
        IntBuffer params = IntBuffer.allocate(1);
        assembler.getVertexAttribi(301, GL_VERTEX_ATTRIB_ARRAY_ENABLED, params);
        assertEquals(0, params.get(0));
        assertEquals(3, vao.attribs.size(), "a query for an absent index must not create a record");
        assembler.getVertexAttribi(300, GL_VERTEX_ATTRIB_ARRAY_SIZE, params);
        assertEquals(1, params.get(0));

        // Bindings follow the same shape: create once, then update in place.
        assembler.bindVertexBuffer(400, 77, 100, 24);
        DirectGlRecords.Binding binding = vao.bindings.get(400);
        assembler.bindVertexBuffer(400, 77, 200, 32);
        assertSame(binding, vao.bindings.get(400));
        assertEquals(1, vao.bindings.size());
        assertEquals(200, vao.bindings.get(400).offset);
        assertNull(vao.bindings.get(401));

        // The resolved layout is sorted by guest index (the sort is load-bearing),
        // resolves attribute 300 through binding 400, and leaves attribute 5 -
        // whose bindingIndex names no binding - on its own buffer/offset/stride.
        assembler.vertexAttribBinding(300, 400);
        assembler.vertexAttribBinding(5, 999);
        List<?> resolved = (List<?>) invoke(assembler, "resolvedAttribs");
        assertEquals(3, resolved.size());
        assertEquals(5, invokeAccessor(resolved.get(0), "index"));
        assertEquals(300, invokeAccessor(resolved.get(1), "index"));
        assertEquals(1000, invokeAccessor(resolved.get(2), "index"));
        assertEquals(77, invokeAccessor(resolved.get(1), "buffer"),
                "attribute 300 resolved through binding 400's buffer");
        assertEquals(202L, invokeAccessor(resolved.get(1), "offset"),
                "attribute offset 2 plus binding offset 200");
        assertEquals(32, invokeAccessor(resolved.get(1), "stride"),
                "the binding's nonzero stride wins");
        assertEquals(8, invokeAccessor(resolved.get(0), "stride"),
                "an absent binding leaves the attribute's own stride in place");

        // The per-draw divisor scan sees the recorded divisor, and only that.
        assertFalse((Boolean) invoke(assembler, "hasDivisorAttrib"));
        assembler.vertexAttribDivisor(1000, 2);
        assertTrue((Boolean) invoke(assembler, "hasDivisorAttrib"));
    }

    @Test
    void bindingAndRelativeOffsetQueriesAnswerTrackedState() {
        DirectGlRuntime runtime = new DirectGlRuntime();
        DirectGlDrawAssembler assembler = runtime.drawAssembler;
        IntBuffer params = IntBuffer.allocate(1);

        // No record yet: GL's initial binding is the attribute's own
        // index, its initial relative offset 0, and the query creates
        // nothing.
        assembler.getVertexAttribi(7, GL_VERTEX_ATTRIB_BINDING, params);
        assertEquals(7, params.get(0));
        assembler.getVertexAttribi(7, GL_VERTEX_ATTRIB_RELATIVE_OFFSET, params);
        assertEquals(0, params.get(0));

        assembler.vertexAttribBinding(7, 3);
        assembler.vertexAttribFormat(7, 3, GL_FLOAT, false, 12);
        assembler.getVertexAttribi(7, GL_VERTEX_ATTRIB_BINDING, params);
        assertEquals(3, params.get(0));
        assembler.getVertexAttribi(7, GL_VERTEX_ATTRIB_RELATIVE_OFFSET, params);
        assertEquals(12, params.get(0));

        // A pointer call carries no relative offset of its own.
        assembler.vertexAttribPointer(7, 3, GL_FLOAT, false, 12, 64);
        assembler.getVertexAttribi(7, GL_VERTEX_ATTRIB_RELATIVE_OFFSET, params);
        assertEquals(0, params.get(0));
    }

    @Test
    void primitiveLookupsStayInsideTheAllocationBound() {
        DirectGlRecords.VertexArray vao = new DirectGlRecords.VertexArray();
        for (int i = 0; i < 256; i++) {
            DirectGlRecords.Attrib attrib = new DirectGlRecords.Attrib();
            attrib.enabled = true;
            vao.attribs.put(1000 + i, attrib);
            vao.bindings.put(1000 + i, new DirectGlRecords.Binding());
        }
        ThreadMXBean bean = (ThreadMXBean) ManagementFactory.getThreadMXBean();
        long threadId = Thread.currentThread().threadId();
        // Warm the lookup path so one-time class loading stays out of the measure.
        // The lookups are the consumers' own shapes at indices past the Integer
        // cache: the resolved-layout get(attrib) / get(binding) pair and the GL
        // query get - the boxed form boxed the key on every one of them.
        long sinkSum = 0;
        for (int i = 0; i < 4096; i++) {
            int index = 1000 + (i & 255);
            if (vao.attribs.get(index) != null) {
                sinkSum++;
            }
            if (vao.bindings.get(index) != null) {
                sinkSum++;
            }
        }
        long before = bean.getThreadAllocatedBytes(threadId);
        for (int i = 0; i < 65_536; i++) {
            int index = 1000 + (i & 255);
            if (vao.attribs.get(index) != null) {
                sinkSum++;
            }
            if (vao.bindings.get(index) != null) {
                sinkSum++;
            }
        }
        long allocated = bean.getThreadAllocatedBytes(threadId) - before;
        assertEquals(2L * (4096 + 65_536), sinkSum);
        assertTrue(allocated < 65_536,
                "131,072 primitive ledger lookups allocated " + allocated + " bytes");
    }
}
