package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * {@code PackPipelineFactory} built the colour-format array for
 * {@code VkPipelineRenderingCreateInfo} with a stream
 * {@code mapToInt(...).toArray()} on every graphics pipeline creation
 * (cache miss, including the prewarm pool) - the last stream pipeline
 * in the file. A plain presized loop now does it. Declaration order is
 * the attachment order the blend state and fragment outputs are
 * composed against, so duplicates and ordering must survive exactly;
 * the rows below pin that against the original stream expression.
 */
class PackPipelineFactoryColorFormatsContractTest {

    @Test
    void declarationOrderAndDuplicatesSurvive() {
        assertArrayEquals(new int[]{44, 44, 37, 44, 0, -1},
                PackPipelineFactory.colorFormatArray(List.of(44, 44, 37, 44, 0, -1)));
        assertArrayEquals(new int[]{97},
                PackPipelineFactory.colorFormatArray(List.of(97)));
    }

    @Test
    void emptyListIsAnEmptyArray() {
        // The caller only asks when colour attachments exist, but the
        // conversion itself must stay total for a colourless request.
        assertEquals(0, PackPipelineFactory.colorFormatArray(List.of()).length);
    }

    @Test
    void matchesTheOriginalStreamExpression() {
        Random random = new Random(1822L);
        for (int trial = 0; trial < 500; trial++) {
            int size = random.nextInt(12);
            List<Integer> formats = new ArrayList<>(size);
            for (int i = 0; i < size; i++) {
                formats.add(random.nextInt(200) - 10);
            }
            assertArrayEquals(
                    formats.stream().mapToInt(Integer::intValue).toArray(),
                    PackPipelineFactory.colorFormatArray(formats),
                    () -> "formats " + formats);
        }
    }

    @Test
    void nullShapesStillFailByUnboxing() {
        assertThrows(NullPointerException.class,
                () -> PackPipelineFactory.colorFormatArray(null));
        assertThrows(NullPointerException.class,
                () -> PackPipelineFactory.colorFormatArray(
                        Arrays.asList(44, null, 37)));
    }
}
