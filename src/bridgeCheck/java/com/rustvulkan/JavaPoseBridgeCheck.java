package com.rustvulkan;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.client.model.ModelBase;
import net.minecraft.client.model.ModelCow;
import net.minecraft.client.model.ModelBox;
import net.minecraft.client.model.ModelRenderer;
import net.minecraft.client.model.TexturedQuad;
import org.lwjgl.util.vector.Matrix4f;
import org.lwjgl.util.vector.Vector3f;

import com.rustvulkan.gl.GlMirror;

final class JavaPoseBridgeCheck {
    static void run(FeedBuffer feed, MemorySegment buffer) throws Exception {
        ModelCow cow = new ModelCow();
        cow.isChild = false;
        var roots = JavaModelCapture.roots(cow);
        var nodes = EntityModels.snapshot(roots, JavaPoseBridgeCheck::quads, ignored -> false);
        // ModelCow registers its two horns as independent boxList parts (their
        // angles are copied from the head in setRotationAngles), so the generic
        // derivation yields 8 roots — the old hardcoded list silently dropped them.
        check(nodes.size() == 8, "generic quadruped topology (roots=" + roots.length + " nodes=" + nodes.size()
                + " boxList=" + cow.boxList.size() + ")");
        ModelBase nested = new ModelBase() {};
        ModelRenderer parent = new ModelRenderer(nested, "parent");
        ModelRenderer child = new ModelRenderer(nested, "child");
        parent.addChild(child);
        var nestedRoots = JavaModelCapture.roots(nested);
        check(nestedRoots.length == 1 && nestedRoots[0] == parent, "children attach under their parent");
        feed.discard();
        EntityModels.writeDefinition(feed, 101, nodes);
        ByteBuffer expected = ByteBuffer.allocate(2 * roots.length * 64).order(ByteOrder.LITTLE_ENDIAN);
        for (int sample = 0; sample < 2; sample++) {
            GlMirror.matrixMode(5888);
            GlMirror.loadIdentity();
            GlMirror.translate(-12.5F, 3.25F, -8.75F);
            GlMirror.pushMatrix();
            GlMirror.translate(12.5F, -3.25F, 8.75F);
            GlMirror.rotate(145 + sample * 90, 0, 1, 0);
            GlMirror.scale(-1, -1, 1);
            GlMirror.translate(0, -1.501F, 0);
            float[] root = GlMirror.modelview();
            check(root[3] == 0 && root[7] == 0 && root[11] == 0 && root[15] == 1,
                    "CPU root transform is affine and independent of render origin");
            Matrix4f reference = new Matrix4f();
            reference.rotate((float) Math.toRadians(145 + sample * 90), new Vector3f(0, 1, 0));
            reference.scale(new Vector3f(-1, -1, 1));
            reference.translate(new Vector3f(0, -1.501F, 0));
            float[] rootReference = new float[16];
            reference.store(FloatBuffer.wrap(rootReference));
            for (int i = 0; i < 16; i++) check(Math.abs(root[i] - rootReference[i]) < 1e-6, "no doubled translation");
            cow.setLivingAnimations(null, 1.3F + sample, 0.7F, 0.5F);
            cow.setRotationAngles(1.3F + sample, 0.7F, 10, 25 - sample * 60, 12 + sample * 10, 0.0625F, null);
            cow.setRotationAngles(1.3F + sample, 0.7F, 10, 25 - sample * 60, 12 + sample * 10, 0.0625F, null);
            EntityModels.writeMatrixPose(feed, 1, 101, 42, 30_000_000.25, 65.5, -30_000_000.75,
                    root, EntityModels.Material.opaque(7, 15728720),
                    nodes.stream().map(node -> EntityModels.Transform.snapshot(node.source())).toList());
            for (var part : roots) {
                Matrix4f matrix = new Matrix4f(reference);
                matrix.translate(new Vector3f(part.offsetX + part.rotationPointX / 16,
                        part.offsetY + part.rotationPointY / 16, part.offsetZ + part.rotationPointZ / 16));
                matrix.rotate(part.rotateAngleZ, new Vector3f(0, 0, 1));
                matrix.rotate(part.rotateAngleY, new Vector3f(0, 1, 0));
                matrix.rotate(part.rotateAngleX, new Vector3f(1, 0, 0));
                float[] values = new float[16];
                matrix.store(FloatBuffer.wrap(values));
                for (float value : values) expected.putFloat(value);
            }
            GlMirror.popMatrix();
            check(GlMirror.modelview()[12] == -12.5F, "root scope stack restores previous transform");
            GlMirror.stackUnderflow = false;
            GlMirror.popMatrix();
            check(GlMirror.stackUnderflow, "stack underflow rejects CPU capture");
        }
        var position = FeedBuffer.class.getDeclaredField("position");
        position.setAccessible(true);
        long size = (long) position.get(feed);
        Files.write(Path.of("build", "bridge-check", "java-model-poses.bin"), buffer.asSlice(0, size).toArray(ValueLayout.JAVA_BYTE));
        Files.write(Path.of("build", "bridge-check", "java-model-matrices.bin"), expected.array());
        feed.discard();
        for (float bad : new float[] {1, Float.NaN, Float.POSITIVE_INFINITY}) {
            var root = JavaModelCapture.translation(0, 0, 0);
            root[3] = bad;
            boolean rejected = false;
            try {
                EntityModels.writeMatrixPose(feed, 1, 101, 42, 0, 0, 0, root, EntityModels.Material.opaque(7, 0),
                        nodes.stream().map(EntityModels.Node::bind).toList());
            } catch (IllegalArgumentException invalid) {
                rejected = true;
            }
            check(rejected && (long) position.get(feed) == 0, "invalid matrix cannot partially write the feed");
        }

        feed.discard();
        EntityModels.reset();
        var writePose = EntityModels.class.getDeclaredMethod("writePose", FeedBuffer.class, int.class, int.class,
                double.class, double.class, double.class, float[].class, EntityModels.Material.class, int[].class, int.class);
        writePose.setAccessible(true);
        var frames = EntityCapture.class.getDeclaredField("frames");
        frames.setAccessible(true);
        int oldFrame = frames.getInt(null);
        EntityModels.Material material = EntityModels.Material.opaque(7, 15728880);
        int[] body = EntityModels.newBody(2);
        material.writeInts(body);
        float[] poseRoot = JavaModelCapture.translation(0, 0, 0);
        frames.setInt(null, oldFrame + 1);
        writePose.invoke(null, feed, 999, 424242, 1.0, 2.0, 3.0, poseRoot, material, body, body.length);
        long fullSize = 4 + 284 + 40L * 2;
        long cursor = fullSize;
        check((long) position.get(feed) == cursor && buffer.get(ValueLayout.JAVA_INT_UNALIGNED, 0) == FeedBuffer.TAG_MATRIX_MODEL_POSE,
                "first pose body is a full record");
        int firstBody = buffer.get(ValueLayout.JAVA_INT_UNALIGNED, 16);

        frames.setInt(null, oldFrame + 2);
        writePose.invoke(null, feed, 999, 424242, 2.0, 2.0, 3.0, poseRoot, material, body, body.length);
        int placeAt = (int) cursor;
        check((long) position.get(feed) == cursor + 24
                && buffer.get(ValueLayout.JAVA_INT_UNALIGNED, placeAt) == FeedBuffer.TAG_MATRIX_MODEL_POSE_PLACE
                && buffer.get(ValueLayout.JAVA_INT_UNALIGNED, placeAt + 8) == firstBody
                && buffer.get(ValueLayout.JAVA_INT_UNALIGNED, placeAt + 12) == 1 << 12,
                "a moved but otherwise unchanged pose sends one sparse position word");
        cursor += 24;

        frames.setInt(null, oldFrame + 3);
        writePose.invoke(null, feed, 999, 424242, 2.0, 2.0, 3.0, poseRoot, material, body, body.length);
        check((long) position.get(feed) == cursor,
                "an unchanged pose and position queues one batched repeat without moving the wire");

        body[EntityModels.BODY_MATERIAL_INTS] = Float.floatToRawIntBits(1.0F);
        frames.setInt(null, oldFrame + 4);
        writePose.invoke(null, feed, 999, 424242, 2.0, 2.0, 3.0, poseRoot, material, body, body.length);
        long repeatBatchSize = 16;
        long deltaSize = 4 + 24 + 4 + 4;
        int batchAt = (int) cursor;
        int deltaAt = (int) (cursor + repeatBatchSize);
        check((long) position.get(feed) == cursor + repeatBatchSize + deltaSize
                && buffer.get(ValueLayout.JAVA_INT_UNALIGNED, batchAt) == FeedBuffer.TAG_MATRIX_MODEL_POSE_REPEAT_BATCH
                && buffer.get(ValueLayout.JAVA_INT_UNALIGNED, batchAt + 4) == 8
                && buffer.get(ValueLayout.JAVA_INT_UNALIGNED, batchAt + 8) == 1
                && buffer.get(ValueLayout.JAVA_INT_UNALIGNED, batchAt + 12) == firstBody
                && buffer.get(ValueLayout.JAVA_INT_UNALIGNED, deltaAt) == FeedBuffer.TAG_MATRIX_MODEL_POSE_NODE_DELTA
                && buffer.get(ValueLayout.JAVA_INT_UNALIGNED, deltaAt + 8) == firstBody
                && buffer.get(ValueLayout.JAVA_INT_UNALIGNED, deltaAt + 12) != firstBody
                && buffer.get(ValueLayout.JAVA_INT_UNALIGNED, deltaAt + 28) == 1,
                "a stationary node-only pose change flushes the prior repeat before its sparse field edit");
        int deltaBody = buffer.get(ValueLayout.JAVA_INT_UNALIGNED, deltaAt + 12);
        cursor += repeatBatchSize + deltaSize;

        frames.setInt(null, oldFrame + 5);
        writePose.invoke(null, feed, 999, 424242, 2.0, 2.0, 3.0, poseRoot, material, body, body.length);
        check((long) position.get(feed) == cursor,
                "the reused cache entry queues the sparse replacement body as a repeat");

        body[EntityModels.BODY_MATERIAL_INTS] = Float.floatToRawIntBits(2.0F);
        frames.setInt(null, oldFrame + 6);
        writePose.invoke(null, feed, 999, 424242, 3.0, 2.0, 3.0, poseRoot, material, body, body.length);
        long movedDeltaSize = 4 + 28 + 8 + 4 + 4;
        batchAt = (int) cursor;
        int movedAt = (int) (cursor + repeatBatchSize);
        check((long) position.get(feed) == cursor + repeatBatchSize + movedDeltaSize
                && buffer.get(ValueLayout.JAVA_INT_UNALIGNED, batchAt) == FeedBuffer.TAG_MATRIX_MODEL_POSE_REPEAT_BATCH
                && buffer.get(ValueLayout.JAVA_INT_UNALIGNED, batchAt + 4) == 8
                && buffer.get(ValueLayout.JAVA_INT_UNALIGNED, batchAt + 8) == 1
                && buffer.get(ValueLayout.JAVA_INT_UNALIGNED, batchAt + 12) == deltaBody
                && buffer.get(ValueLayout.JAVA_INT_UNALIGNED, movedAt) == FeedBuffer.TAG_MATRIX_MODEL_POSE_MOVED_NODE_DELTA
                && buffer.get(ValueLayout.JAVA_INT_UNALIGNED, movedAt + 8) == deltaBody
                && buffer.get(ValueLayout.JAVA_INT_UNALIGNED, movedAt + 12) != deltaBody
                && buffer.get(ValueLayout.JAVA_INT_UNALIGNED, movedAt + 24) == 1 << 12
                && buffer.get(ValueLayout.JAVA_INT_UNALIGNED, movedAt + 36) == 1
                && buffer.get(ValueLayout.JAVA_INT_UNALIGNED, movedAt + 40) == 1,
                "a moved node-only pose change flushes the cached-body repeat before one sparse node/placement edit");
        int sharedBody = buffer.get(ValueLayout.JAVA_INT_UNALIGNED, movedAt + 12);
        cursor += repeatBatchSize + movedDeltaSize;

        EntityModels.Material changedMaterial = EntityModels.Material.opaque(8, 15728880);
        changedMaterial.writeInts(body);
        frames.setInt(null, oldFrame + 7);
        writePose.invoke(null, feed, 999, 424242, 3.0, 2.0, 3.0, poseRoot, changedMaterial, body, body.length);
        long sharedPartsSize = 4 + 284;
        int sharedPartsAt = (int) cursor;
        check((long) position.get(feed) == cursor + sharedPartsSize
                && buffer.get(ValueLayout.JAVA_INT_UNALIGNED, sharedPartsAt) == FeedBuffer.TAG_MATRIX_MODEL_POSE_SHARED_PARTS
                && buffer.get(ValueLayout.JAVA_INT_UNALIGNED, sharedPartsAt + 8) == sharedBody
                && buffer.get(ValueLayout.JAVA_INT_UNALIGNED, sharedPartsAt + 12) != sharedBody,
                "a material-only pose change reuses the cached node transforms");
        cursor += sharedPartsSize;

        EntityModels.Material bothChangedMaterial = EntityModels.Material.opaque(9, 15728880);
        bothChangedMaterial.writeInts(body);
        body[EntityModels.BODY_MATERIAL_INTS] = Float.floatToRawIntBits(3.0F);
        frames.setInt(null, oldFrame + 8);
        writePose.invoke(null, feed, 999, 424242, 3.0, 2.0, 3.0, poseRoot, bothChangedMaterial, body, body.length);
        check((long) position.get(feed) == cursor + fullSize
                && buffer.get(ValueLayout.JAVA_INT_UNALIGNED, (int) cursor) == FeedBuffer.TAG_MATRIX_MODEL_POSE,
                "a simultaneous material and node change writes a self-contained full pose");
        frames.setInt(null, oldFrame);
        feed.discard();

        // Frame-scoped poses (first-person hands) run after the entity pass but
        // still use the same cache: outside the pass, the first write is full and
        // an unchanged next-frame write is a 12-byte repeat.
        EntityModels.reset();
        var recording = EntityCapture.class.getDeclaredField("recording");
        recording.setAccessible(true);
        boolean oldRecording = recording.getBoolean(null);
        recording.setBoolean(null, true);
        try {
            java.util.List<EntityModels.Transform> handParts = java.util.List.of(EntityModels.Transform.identity());
            frames.setInt(null, oldFrame + 10);
            check(EntityModels.framePose(999, -1, 0, 0, 0, poseRoot, material, handParts),
                    "frame pose writes outside the entity pass");
            long frameFullSize = 4 + 284 + 40;
            check((long) position.get(feed) == frameFullSize
                    && buffer.get(ValueLayout.JAVA_INT_UNALIGNED, 0) == FeedBuffer.TAG_MATRIX_MODEL_POSE,
                    "first frame-scoped pose is a full record");
            check(EntityModels.framePose(999, -1, 0, 0, 0, poseRoot, material, handParts),
                    "a second tint pose writes in the same frame");
            check((long) position.get(feed) == frameFullSize * 2
                    && buffer.get(ValueLayout.JAVA_INT_UNALIGNED, (int) frameFullSize) == FeedBuffer.TAG_MATRIX_MODEL_POSE,
                    "same-frame frame-scoped poses keep separate cache ordinals");
            int firstHandBody = buffer.get(ValueLayout.JAVA_INT_UNALIGNED, 16);
            int secondHandBody = buffer.get(ValueLayout.JAVA_INT_UNALIGNED, (int) frameFullSize + 16);
            frames.setInt(null, oldFrame + 11);
            check(EntityModels.framePose(999, -1, 0, 0, 0, poseRoot, material, handParts),
                    "unchanged frame-scoped pose writes again");
            check(EntityModels.framePose(999, -1, 0, 0, 0, poseRoot, material, handParts),
                    "unchanged second tint pose writes again");
            feed.finishPoseRepeats();
            check((long) position.get(feed) == frameFullSize * 2 + 20
                    && buffer.get(ValueLayout.JAVA_INT_UNALIGNED, (int) (frameFullSize * 2)) == FeedBuffer.TAG_MATRIX_MODEL_POSE_REPEAT_BATCH
                    && buffer.get(ValueLayout.JAVA_INT_UNALIGNED, (int) (frameFullSize * 2 + 4)) == 12
                    && buffer.get(ValueLayout.JAVA_INT_UNALIGNED, (int) (frameFullSize * 2 + 8)) == 2
                    && buffer.get(ValueLayout.JAVA_INT_UNALIGNED, (int) (frameFullSize * 2 + 12)) == firstHandBody
                    && buffer.get(ValueLayout.JAVA_INT_UNALIGNED, (int) (frameFullSize * 2 + 16)) == secondHandBody,
                    "unchanged frame-scoped poses batch in order under their own cached poses");
        } finally {
            recording.setBoolean(null, oldRecording);
            frames.setInt(null, oldFrame);
        }
        feed.discard();
    }

    private static TexturedQuad[] quads(ModelBox box) {
        try {
            var field = ModelBox.class.getDeclaredField("quadList");
            field.setAccessible(true);
            return (TexturedQuad[]) field.get(box);
        } catch (ReflectiveOperationException error) {
            throw new IllegalStateException(error);
        }
    }

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
}
