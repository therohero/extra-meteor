package com.extrameteor.mixin;

import meteordevelopment.meteorclient.systems.modules.Module;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Code that asks whether a module is switched on, not whether it is running, keeps seeing halted modules as on: the
 * GUI, enabling and disabling, and loading a profile. The last two screens only exist in the Bolide fork.
 */
@Pseudo
@Mixin(targets = {
    "meteordevelopment.meteorclient.systems.modules.Module",
    "meteordevelopment.meteorclient.gui.themes.meteor.widgets.WMeteorModule",
    "meteordevelopment.meteorclient.gui.screens.ModuleScreen",
    "meteordevelopment.meteorclient.gui.screens.modern.PanelScreen",
    "meteordevelopment.meteorclient.gui.screens.modern.ColumnsScreen"
}, remap = false)
public abstract class SwitchedOnMixin {
    @Redirect(method = "*", at = @At(value = "INVOKE", target = "Lmeteordevelopment/meteorclient/systems/modules/Module;isActive()Z"), require = 0)
    private static boolean extraMeteor$isSwitchedOn(Module module) {
        return ((ModuleAccessor) module).extraMeteor$isSwitchedOn();
    }
}
