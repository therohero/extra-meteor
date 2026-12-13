package com.extrameteor.mixin;

import meteordevelopment.meteorclient.systems.modules.Module;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(value = Module.class, remap = false)
public interface ModuleAccessor {
    @Accessor("active")
    boolean extraMeteor$isSwitchedOn();

    @Accessor("active")
    void extraMeteor$setSwitchedOn(boolean on);
}
