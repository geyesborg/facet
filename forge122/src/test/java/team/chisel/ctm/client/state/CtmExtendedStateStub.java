package team.chisel.ctm.client.state;

import com.google.common.collect.ImmutableMap;
import net.minecraft.block.state.BlockStateContainer;
import net.minecraft.block.state.IBlockState;
import net.minecraftforge.common.property.IExtendedBlockState;
import net.minecraftforge.common.property.IUnlistedProperty;

import java.util.Collection;
import java.util.Collections;
import java.util.Optional;

/**
 * The shape of CTM's {@code CTMExtendedState} (CTM-MC1.12.2-1.0.2.31): the
 * state CTM's transformer wraps around every {@code Block.getExtendedState}
 * answer. Its unlisted properties are the wrapped state's own, and it declares
 * none when the wrapped state is not an extended one.
 */
public final class CtmExtendedStateStub extends BlockStateContainer.StateImplementation
        implements IExtendedBlockState {
    private final IBlockState wrapped;
    private final IExtendedBlockState extended;

    public CtmExtendedStateStub(IBlockState wrapped) {
        super(wrapped.getBlock(), wrapped.getProperties());
        this.wrapped = wrapped;
        this.extended = wrapped instanceof IExtendedBlockState ext ? ext : null;
    }

    @Override
    public Collection<IUnlistedProperty<?>> getUnlistedNames() {
        return extended == null ? Collections.emptyList() : extended.getUnlistedNames();
    }

    @Override
    public <V> V getValue(IUnlistedProperty<V> property) {
        return extended == null ? null : extended.getValue(property);
    }

    @Override
    public <V> IExtendedBlockState withProperty(IUnlistedProperty<V> property, V value) {
        return extended == null ? this : new CtmExtendedStateStub(extended.withProperty(property, value));
    }

    @Override
    public ImmutableMap<IUnlistedProperty<?>, Optional<?>> getUnlistedProperties() {
        return extended == null ? ImmutableMap.of() : extended.getUnlistedProperties();
    }

    @Override
    public IBlockState getClean() {
        return extended == null ? wrapped : extended.getClean();
    }
}
