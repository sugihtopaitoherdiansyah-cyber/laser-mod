package com.example.laser.mixin;

import com.example.laser.client.Corpses;
import net.minecraft.client.render.Frustum;
import net.minecraft.client.render.entity.EntityRenderDispatcher;
import net.minecraft.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(EntityRenderDispatcher.class)
public class HideSlicedMixin {
    @Inject(method = "shouldRender", at = @At("HEAD"), cancellable = true)
    private void laser$hide(Entity entity, Frustum frustum, double x, double y, double z,
                            CallbackInfoReturnable<Boolean> cir) {
        if (Corpses.isHidden(entity.getId())) cir.setReturnValue(false);
    }
}
