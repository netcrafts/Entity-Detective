package netcrafts.detective.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import netcrafts.detective.query.EntityProfiler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ServerLevel.class)
public abstract class EntityTickMixin {

    @WrapOperation(method = "tickNonPassenger", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/Entity;tick()V"))
    private void detectiveTickEntity(Entity entity, Operation<Void> original) {
        detectiveMeasureTick(entity, original);
    }

    @WrapOperation(method = "tickPassenger", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/Entity;rideTick()V"))
    private void detectiveTickPassenger(Entity entity, Operation<Void> original) {
        detectiveMeasureTick(entity, original);
    }

    @Unique
    private void detectiveMeasureTick(Entity entity, Operation<Void> original) {
        ServerLevel world = (ServerLevel) (Object) this;
        EntityProfiler profiler = EntityProfiler.INSTANCE;
        if (!profiler.shouldTime(entity, world)) {
            original.call(entity);
            return;
        }
        long start = System.nanoTime();
        original.call(entity);
        long elapsed = System.nanoTime() - start;
        if (profiler.isHotspotMode()) {
            profiler.recordHotspot(entity, world, elapsed);
        } else if (profiler.isAllTypesMode()) {
            profiler.recordByType(entity.getType(), elapsed);
        } else {
            profiler.recordTick(world, elapsed);
        }
    }
}
