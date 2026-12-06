package org.soutalab.facet.forge.mcpatcher;

import java.lang.reflect.Field;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import net.minecraft.client.model.ModelBase;
import net.minecraft.client.model.ModelRenderer;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.monster.EntityCreeper;
import net.minecraft.entity.monster.EntityEnderman;
import net.minecraft.entity.monster.EntitySkeleton;
import net.minecraft.entity.monster.EntityZombie;
import net.minecraft.entity.passive.EntityCow;
import net.minecraft.entity.passive.EntityPig;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * CEM model-adapter registry (issue #429 §7 / D1 follow-up, SHADOW-Q0020 item A): maps a CEM
 * model name (the {@code optifine/cem/<modelName>.jem} file stem, which is the entity-kind key)
 * to the vanilla {@link ModelBase} implementation serving that kind and to a part-name table
 * resolving CEM part ids onto vanilla {@link ModelRenderer} fields of that model.
 *
 * <p>Resolution is reflective and failure-isolated per kind: a kind whose model class or part
 * fields cannot be resolved is skipped with a warning and never affects other kinds (the
 * whole-file rejection policy of the {@code .jem} parser stays untouched). Kinds without a
 * loaded {@link org.soutalab.facet.core.cem.CemProgram} are inert — the render seat consults
 * {@link FacetCem#program(String)} before applying anything.</p>
 */
public final class CemAdapterRegistry {

    private static final Logger LOGGER = LogManager.getLogger("FacetCEM");

    /** One registered kind: CEM part id -&gt; vanilla ModelRenderer field name. */
    public record Adapter(String modelName, Map<String, String> partFields) {
        public Adapter {
            partFields = Collections.unmodifiableMap(new LinkedHashMap<>(partFields));
        }
    }

    private static final Map<String, Adapter> BY_MODEL_NAME = new LinkedHashMap<>();
    private static final Map<Class<?>, String> MODEL_NAME_BY_ENTITY = new LinkedHashMap<>();

    static {
        Map<String, String> biped = new LinkedHashMap<>();
        biped.put("head", "bipedHead");
        biped.put("body", "bipedBody");
        biped.put("arm_right", "bipedRightArm");
        biped.put("right_arm", "bipedRightArm");
        biped.put("arm_left", "bipedLeftArm");
        biped.put("left_arm", "bipedLeftArm");
        biped.put("leg_right", "bipedRightLeg");
        biped.put("right_leg", "bipedRightLeg");
        biped.put("leg_left", "bipedLeftLeg");
        biped.put("left_leg", "bipedLeftLeg");
        register("zombie", EntityZombie.class, biped);
        register("skeleton", EntitySkeleton.class, biped);
        register("enderman", EntityEnderman.class, biped);

        Map<String, String> quadruped = new LinkedHashMap<>();
        quadruped.put("head", "head");
        quadruped.put("body", "body");
        quadruped.put("leg1", "leg1");
        quadruped.put("leg2", "leg2");
        quadruped.put("leg3", "leg3");
        quadruped.put("leg4", "leg4");
        register("creeper", EntityCreeper.class, quadruped);
        register("pig", EntityPig.class, quadruped);
        register("cow", EntityCow.class, quadruped);
    }

    private CemAdapterRegistry() {}

    public static void register(String modelName, Class<? extends EntityLivingBase> entityClass,
            Map<String, String> partFields) {
        BY_MODEL_NAME.put(modelName, new Adapter(modelName, partFields));
        MODEL_NAME_BY_ENTITY.put(entityClass, modelName);
    }

    public static Adapter adapterForModel(String modelName) {
        return modelName == null ? null : BY_MODEL_NAME.get(modelName);
    }

    /** CEM model name for {@code entity}'s kind, walking superclasses; {@code null} if unregistered. */
    public static String modelNameForEntity(EntityLivingBase entity) {
        if (entity == null) {
            return null;
        }
        Class<?> cls = entity.getClass();
        while (cls != null) {
            String name = MODEL_NAME_BY_ENTITY.get(cls);
            if (name != null) {
                return name;
            }
            cls = cls.getSuperclass();
        }
        return null;
    }

    public static Map<String, Adapter> adapters() {
        return Collections.unmodifiableMap(BY_MODEL_NAME);
    }

    /**
     * Resolves an adapter's part table against a live model instance: CEM part id -&gt;
     * {@link ModelRenderer}. Parts whose field is missing or not a {@code ModelRenderer} are
     * skipped (logged once at debug level); the rest still resolve.
     */
    public static Map<String, ModelRenderer> resolveParts(ModelBase model, Adapter adapter) {
        Map<String, ModelRenderer> out = new LinkedHashMap<>();
        if (model == null || adapter == null) {
            return out;
        }
        for (Map.Entry<String, String> e : adapter.partFields().entrySet()) {
            Field field = findField(model.getClass(), e.getValue());
            if (field == null) {
                LOGGER.debug("CEM adapter {}: no field {} on {}", adapter.modelName(), e.getValue(),
                        model.getClass().getName());
                continue;
            }
            try {
                field.setAccessible(true);
                Object value = field.get(model);
                if (value instanceof ModelRenderer renderer) {
                    out.put(e.getKey(), renderer);
                }
            } catch (IllegalAccessException ex) {
                LOGGER.debug("CEM adapter {}: cannot read field {}", adapter.modelName(), e.getValue(), ex);
            }
        }
        return out;
    }

    private static Field findField(Class<?> cls, String name) {
        Class<?> cur = cls;
        while (cur != null) {
            try {
                return cur.getDeclaredField(name);
            } catch (NoSuchFieldException ignored) {
                cur = cur.getSuperclass();
            }
        }
        return null;
    }
}
