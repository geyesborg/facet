package com.rustvulkan;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import net.minecraft.client.model.ModelBoat;
import net.minecraft.client.model.ModelBox;
import net.minecraft.client.model.TexturedQuad;
import net.minecraft.util.math.MathHelper;

import org.lwjgl.util.vector.Matrix4f;
import org.lwjgl.util.vector.Vector3f;

/** The dedicated boat tag is gone: the hull/paddles ride the generic
 * {@code TAG_MATRIX_MODEL_POSE} path and the water-mask pass is just another
 * pose whose material carries the colour-mask-off state the multipass draws
 * under. This fixture emits both records the same way {@code JavaModelCapture}
 * would after observing the model's own draw selection. */
final class BoatBridgeCheck {
    static void run(FeedBuffer feed, MemorySegment buffer) throws Exception {
        ModelBoat boat = new ModelBoat();
        var roots = JavaModelCapture.roots(boat);
        var nodes = EntityModels.snapshot(roots, BoatBridgeCheck::quads, ignored -> false);
        check(nodes.size() == 8 && nodes.stream().mapToInt(node -> node.quads().size()).sum() == 60,
                "all hull, paddle and water-mask geometry exported");
        feed.discard();
        EntityModels.writeDefinition(feed, 99, nodes);
        var position = FeedBuffer.class.getDeclaredField("position");
        position.setAccessible(true);
        long definitionEnd = (long) position.get(feed);

        double x = 30_000_000.25, y = 65, z = -30_000_000.75;
        float yaw = 35, hit = 7.5F, damage = 2.5F, direction = -1, left = 0.3F, right = 2.4F;
        Matrix4f root = new Matrix4f();
        root.translate(new Vector3f(0, 0.375F, 0));
        root.rotate((float) Math.toRadians(180 - yaw), new Vector3f(0, 1, 0));
        root.rotate((float) Math.toRadians(MathHelper.sin(hit) * hit * damage / 10 * direction), new Vector3f(1, 0, 0));
        root.scale(new Vector3f(-1, -1, 1));
        root.rotate((float) (Math.PI / 2), new Vector3f(0, 1, 0));
        float[] rootValues = new float[16];
        root.store(FloatBuffer.wrap(rootValues));

        // Paddle poses, same animation math ModelBoat.setRotationAngles applies.
        for (int i = 0; i < 8; i++) {
            var part = roots[i];
            if (i == 5 || i == 6) {
                float phase = i == 5 ? left : right;
                part.rotateAngleX = (float) MathHelper.clampedLerp((float) (-Math.PI / 3), (float) (-Math.PI / 12), (MathHelper.sin(-phase) + 1) / 2);
                part.rotateAngleY = (float) MathHelper.clampedLerp((float) (-Math.PI / 4), (float) (Math.PI / 4), (MathHelper.sin(-phase + 1) + 1) / 2);
                if (i == 6) part.rotateAngleY = (float) Math.PI - part.rotateAngleY;
            }
        }
        var snapshots = new ArrayList<EntityModels.Transform>(8);
        for (int i = 0; i < 8; i++) {
            snapshots.add(EntityModels.Transform.snapshot(roots[i]));
        }

        // Body pass: the hull and paddles drew under the opaque entity state.
        List<EntityModels.Transform> body = new ArrayList<>(8);
        for (int i = 0; i < 8; i++) {
            body.add(i < 7 ? snapshots.get(i) : EntityModels.Transform.hidden());
        }
        EntityModels.writeMatrixPose(feed, 1, 99, 42, x, y, z, rootValues,
                EntityModels.Material.opaque(7, 15728720), body);

        // Water-mask pass: only noWater drew, under the multipass colour-mask.
        var opaque = EntityModels.Material.opaque(7, 15728720);
        var masked = new EntityModels.Material(7, 0, opaque.color(), opaque.lightmap(),
                opaque.flags() | (15 << 9), opaque.depth(), opaque.blend(), opaque.alphaFunc(),
                opaque.alphaRef(), opaque.blendColor(), opaque.overlay(), null);
        List<EntityModels.Transform> water = new ArrayList<>(8);
        for (int i = 0; i < 8; i++) {
            water.add(i == 7 ? snapshots.get(i) : EntityModels.Transform.hidden());
        }
        EntityModels.writeMatrixPose(feed, 1, 99, 42, x, y, z, rootValues, masked, water);

        long size = (long) position.get(feed);
        Files.write(Path.of("build", "bridge-check", "native-boat.bin"),
                buffer.asSlice(0, size).toArray(ValueLayout.JAVA_BYTE));
        check(buffer.get(ValueLayout.JAVA_INT_UNALIGNED, 0) == FeedBuffer.TAG_GL_LIST_RESET,
                "boat fixture opens with the model's mesh records");
        long pose = 4 + 284 + 40L * 8;
        check(buffer.get(ValueLayout.JAVA_INT_UNALIGNED, definitionEnd) == FeedBuffer.TAG_MATRIX_MODEL_POSE
                && buffer.get(ValueLayout.JAVA_INT_UNALIGNED, definitionEnd + pose) == FeedBuffer.TAG_MATRIX_MODEL_POSE,
                "body and water-mask poses ride the generic record");
        // Colour-mask bits live in the material's draw-state flags: offset
        // 8+4+4+4+24+64+8+16+8 = 140 into the second pose record.
        check((buffer.get(ValueLayout.JAVA_INT_UNALIGNED, definitionEnd + pose + 140) & (15 << 9)) == 15 << 9,
                "water-mask pose carries the colour-mask-off state");

        ByteBuffer expected = ByteBuffer.allocate(8 * 64).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < 8; i++) {
            var part = roots[i];
            Matrix4f matrix = new Matrix4f(root);
            matrix.translate(new Vector3f(part.rotationPointX / 16, part.rotationPointY / 16, part.rotationPointZ / 16));
            matrix.rotate(part.rotateAngleZ, new Vector3f(0, 0, 1));
            matrix.rotate(part.rotateAngleY, new Vector3f(0, 1, 0));
            matrix.rotate(part.rotateAngleX, new Vector3f(1, 0, 0));
            float[] values = new float[16];
            matrix.store(FloatBuffer.wrap(values));
            for (float value : values) expected.putFloat(value);
        }
        Files.write(Path.of("build", "bridge-check", "native-boat-matrices.bin"), expected.array());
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
