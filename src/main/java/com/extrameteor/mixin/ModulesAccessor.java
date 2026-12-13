package com.extrameteor.mixin;

import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.systems.modules.Modules;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(value = Modules.class, remap = false)
public interface ModulesAccessor {
    @Invoker("addActive")
    void extraMeteor$addActive(Module module);

    @Invoker("removeActive")
    void extraMeteor$removeActive(Module module);
}
