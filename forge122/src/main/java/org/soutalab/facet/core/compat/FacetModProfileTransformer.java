package org.soutalab.facet.core.compat;

import java.util.List;
import net.minecraft.launchwrapper.IClassTransformer;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.soutalab.facet.core.compat.ModGlVersionProfiles.Profile;
import org.soutalab.facet.forge.mixin.FacetMixinPlugin;

/**
 * Rewrites a profiled mod's own capability judgment seat: inside the mod's gate class, the
 * read of the declared boolean capabilities field ({@code GETFIELD} on the profile's caps
 * owner and field name) becomes a call to
 * {@link ModGlVersionProfiles#resolveAdvertisedFlag(Object, String)} carrying the profile id.
 * The stack shape is unchanged (the capabilities reference is consumed, one boolean is
 * produced); the writer recomputes max stack because the replacement passes through one extra
 * slot.
 * <p>
 * The rewrite lands only when the profile fires - {@link ModGlVersionProfiles#tryFire} proves
 * the required-command contract against the converter's capability ledger first, and when the
 * contract fails this transformer returns the class bytes untouched, so the mod's gate reads
 * the global answer and stops the mod with its own reasoned message. Nothing outside the
 * target class is rewritten: the global capabilities object and every other class keep the
 * global advertisement, which is what confines the apparent version to the one judgment seat.
 * <p>
 * The visitor API is a literal for the reason {@code FacetGllessWindowTransformer} records:
 * this module compiles against an ASM whose {@code Opcodes} predates the ASM9 constant, while
 * the game's ASM (9.10.1) is what has to read the transformed class.
 */
public class FacetModProfileTransformer implements IClassTransformer {
    private static final int ASM_API = 9 << 16;
    private static final String HELPER_OWNER = "org/soutalab/facet/core/compat/ModGlVersionProfiles";
    private static final String HELPER_METHOD = "resolveAdvertisedFlag";
    private static final String HELPER_DESC = "(Ljava/lang/Object;Ljava/lang/String;)Z";

    @Override
    public byte[] transform(String name, String transformedName, byte[] basicClass) {
        if (basicClass == null) {
            return null;
        }
        String target = transformedName != null ? transformedName : name;
        List<Profile> profiles = ModGlVersionProfiles.profilesForTarget(target);
        if (profiles.isEmpty()) {
            return basicClass;
        }
        try {
            ClassReader reader = new ClassReader(basicClass);
            ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS);
            int[] rewritten = {0};
            Profile[] seatProfile = {null};
            reader.accept(new ClassVisitor(ASM_API, writer) {
                @Override
                public MethodVisitor visitMethod(int access, String methodName, String descriptor,
                                                 String signature, String[] exceptions) {
                    MethodVisitor next = super.visitMethod(access, methodName, descriptor, signature, exceptions);
                    return new MethodVisitor(ASM_API, next) {
                        @Override
                        public void visitFieldInsn(int opcode, String owner, String fieldName,
                                                   String fieldDescriptor) {
                            Profile match = null;
                            if (opcode == Opcodes.GETFIELD && "Z".equals(fieldDescriptor)) {
                                for (Profile profile : profiles) {
                                    if (profile.capsOwner.equals(owner)
                                            && profile.flagField.equals(fieldName)) {
                                        match = profile;
                                        break;
                                    }
                                }
                            }
                            if (match == null) {
                                super.visitFieldInsn(opcode, owner, fieldName, fieldDescriptor);
                                return;
                            }
                            // [..., caps] -> LDC profileId -> resolveAdvertisedFlag(caps, id) -> boolean
                            super.visitLdcInsn(match.id);
                            super.visitMethodInsn(Opcodes.INVOKESTATIC, HELPER_OWNER, HELPER_METHOD,
                                    HELPER_DESC, false);
                            rewritten[0]++;
                            seatProfile[0] = match;
                        }
                    };
                }
            }, 0);
            if (rewritten[0] == 0) {
                return basicClass;
            }
            if (!ModGlVersionProfiles.tryFire(seatProfile[0])) {
                FacetMixinPlugin.LOGGER.error(
                        "Mod GL profile transformer left {} untouched: profile {} did not fire",
                        target, seatProfile[0].id);
                return basicClass;
            }
            FacetMixinPlugin.LOGGER.info(
                    "Mod GL profile transformer rewrote {} judgment-seat read(s) in {} for profile {}",
                    Integer.valueOf(rewritten[0]), target, seatProfile[0].id);
            return writer.toByteArray();
        } catch (Throwable error) {
            FacetMixinPlugin.LOGGER.error(
                    "Mod GL profile transformer failed on {}; the class keeps the global advertisement",
                    target, error);
            return basicClass;
        }
    }
}
