package com.extrameteor.mixin;

import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.systems.modules.Modules;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Binds that are held down still switch a halted module off again on release. */
@Mixin(value = Modules.class, remap = false)
public abstract class ModulesMixin {
    @Redirect(method = { "onAction", "onOpenScreen" }, at = @At(value = "INVOKE", target = "Lmeteordevelopment/meteorclient/systems/modules/Module;isActive()Z"))
    private boolean extraMeteor$isSwitchedOn(Module module) {
        return ((ModuleAccessor) module).extraMeteor$isSwitchedOn();
    }
}
