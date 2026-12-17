package netcrafts.detective.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import netcrafts.detective.query.EntityProfiler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ServerLevel.class)
public abstract class ScheduledTickMixin {
    @WrapOperation(method = "tickBlock", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/block/state/BlockState;tick(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/core/BlockPos;Lnet/minecraft/util/RandomSource;)V"))
    private void detectiveTickBlock(BlockState state, ServerLevel world, BlockPos pos, RandomSource random,
                                    Operation<Void> original) {
        var profiler = EntityProfiler.INSTANCE;
        if (!profiler.shouldTimeScheduledTick(world, pos)) {
            original.call(state, world, pos, random);
            profiler.observeScheduledBlock(state.getBlock(), world, pos);
            return;
        }
        long start = System.nanoTime();
        original.call(state, world, pos, random);
        long elapsed = System.nanoTime() - start;
        if (profiler.isCombinedHotspotMode()) profiler.recordHotspotBlock(state.getBlock(), world, pos, elapsed);
        else profiler.recordScheduledBlock(state.getBlock(), elapsed);
    }

    @WrapOperation(method = "tickFluid", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/material/FluidState;tick(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;)V"))
    private void detectiveTickFluid(FluidState state, ServerLevel world, BlockPos pos, BlockState block,
                                    Operation<Void> original) {
        var profiler = EntityProfiler.INSTANCE;
        if (!profiler.shouldTimeScheduledTick(world, pos)) {
            original.call(state, world, pos, block);
            profiler.observeScheduledFluid(state.getType(), world, pos);
            return;
        }
        long start = System.nanoTime();
        original.call(state, world, pos, block);
        long elapsed = System.nanoTime() - start;
        if (profiler.isCombinedHotspotMode()) profiler.recordHotspotFluid(state.getType(), world, pos, elapsed);
        else profiler.recordScheduledFluid(state.getType(), elapsed);
    }
}
