package com.extrameteor.mixin;

import com.extrameteor.modules.Stop;
import meteordevelopment.meteorclient.systems.modules.Module;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = Module.class, remap = false)
public abstract class ModuleMixin {
    @Inject(method = "isActive", at = @At("HEAD"), cancellable = true)
    private void extraMeteor$halted(CallbackInfoReturnable<Boolean> cir) {
        if (Stop.halts((Module) (Object) this)) cir.setReturnValue(false);
    }

    @Inject(method = "toggle", at = @At("HEAD"), cancellable = true)
    private void extraMeteor$toggleHalted(CallbackInfo ci) {
        Module module = (Module) (Object) this;
        if (!Stop.halts(module)) return;

        Stop.flip(module);
        ci.cancel();
    }
}
