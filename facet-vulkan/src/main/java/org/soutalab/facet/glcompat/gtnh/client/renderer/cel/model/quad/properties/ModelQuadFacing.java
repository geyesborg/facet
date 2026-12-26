package org.soutalab.facet.glcompat.gtnh.client.renderer.cel.model.quad.properties;
/*
 * Minimal subset carried into facet from GTNHLib (LGPL-3.0),
 * GTNewHorizons/GTNHLib (LGPL-3.0).
 * Only the types the converted GLSM front references are carried; the library
 * as a whole is NOT imported. See THIRD_PARTY_NOTICES.md.
 */


import java.util.ArrayList;
import java.util.List;


import org.soutalab.facet.glcompat.gtnh.client.renderer.cel.api.util.NormI8;


public enum ModelQuadFacing {

    POS_X(1, 0, 0, Axis.X),
    POS_Y(0, 1, 0, Axis.Y),
    POS_Z(0, 0, 1, Axis.Z),
    NEG_X(-1, 0, 0, Axis.X),
    NEG_Y(0, -1, 0, Axis.Y),
    NEG_Z(0, 0, -1, Axis.Z),
    UNASSIGNED(0, 0, 0, null);

    // Frozen lists, not bare arrays: declaration order is the contract
    // (COUNT/ALL derive from it and findNormalFace walks DIRECTIONS in
    // order, so the first closest facing wins ties), and a public array
    // would leave that order writable by any holder of the reference.
    public static final List<ModelQuadFacing> VALUES = List.of(ModelQuadFacing.values());
    public static final List<ModelQuadFacing> DIRECTIONS = directions();
    public static final List<ModelQuadFacing> HORIZONTAL_DIRECTIONS =
            horizontalDirections();

    // Plain loops, not stream pipelines: these tables are built once at
    // class load from seven constants, so the stream machinery is pure
    // overhead there. Members and declaration order are unchanged, and
    // List.copyOf keeps both tables frozen exactly as Stream.toList did.
    private static List<ModelQuadFacing> directions() {
        List<ModelQuadFacing> directions = new ArrayList<>(VALUES.size());
        for (ModelQuadFacing facing : VALUES) {
            if (facing.isDirection()) {
                directions.add(facing);
            }
        }
        return List.copyOf(directions);
    }

    private static List<ModelQuadFacing> horizontalDirections() {
        List<ModelQuadFacing> horizontal = new ArrayList<>(DIRECTIONS.size());
        for (ModelQuadFacing facing : DIRECTIONS) {
            if (facing.axis != Axis.Y) {
                horizontal.add(facing);
            }
        }
        return List.copyOf(horizontal);
    }

    public static final List<Axis> AXES = List.of(Axis.values());

    public static final int COUNT = VALUES.size();

    public static final int NONE = 0;
    public static final int ALL = (1 << COUNT) - 1;

    private final int packedNormal;

    private final int stepX, stepY, stepZ;

    public int getStepX() { return stepX; }
    public int getStepY() { return stepY; }
    public int getStepZ() { return stepZ; }

    private final Axis axis;

    ModelQuadFacing(int stepX, int stepY, int stepZ, Axis axis) {
        this.stepX = stepX;
        this.stepY = stepY;
        this.stepZ = stepZ;
        this.axis = axis;
        this.packedNormal = NormI8.pack(stepX, stepY, stepZ);
    }

    public ModelQuadFacing getOpposite() {
        return switch (this) {
            case POS_Y -> NEG_Y;
            case NEG_Y -> POS_Y;
            case POS_X -> NEG_X;
            case NEG_X -> POS_X;
            case POS_Z -> NEG_Z;
            case NEG_Z -> POS_Z;
            default -> UNASSIGNED;
        };
    }

    public boolean isDirection() {
        return this != UNASSIGNED;
    }

    public enum Axis {

        X,
        Y,
        Z;

        public ModelQuadFacing getFacing(boolean positive) {
            return switch (this) {
                case X -> positive ? POS_X : NEG_X;
                case Y -> positive ? POS_Y : NEG_Y;
                case Z -> positive ? POS_Z : NEG_Z;
            };
        }
    }


    // -- explicit accessors (delomboked during the S4 native conversion) --
    public int getPackedNormal() { return packedNormal; }
    public Axis getAxis() { return axis; }
}
