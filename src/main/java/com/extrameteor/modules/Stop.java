package com.extrameteor.modules;

import com.extrameteor.ExtraMeteor;
import com.extrameteor.mixin.ModuleAccessor;
import com.extrameteor.mixin.ModulesAccessor;
import meteordevelopment.meteorclient.MeteorClient;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.systems.modules.Modules;
import meteordevelopment.meteorclient.utils.Utils;

import java.util.List;

/**
 * Halts every other module without switching it off. They are paused the way Meteor pauses them when you leave a world,
 * and report being inactive meanwhile, which covers the features Meteor runs from mixins.
 */
public class Stop extends Module {
    private static boolean halted;

    public Stop() {
        super(ExtraMeteor.CATEGORY, "stop", "Stops all other modules from working, without turning them off.");
        // So it also holds when it is saved as on and loaded before joining a world.
        runInMainMenu = true;
        autoSubscribe = false;
    }

    public static boolean halts(Module module) {
        return halted && !(module instanceof Stop);
    }

    /** Switches a halted module on or off without running it. */
    public static void flip(Module module) {
        ModuleAccessor accessor = (ModuleAccessor) module;
        boolean on = !accessor.extraMeteor$isSwitchedOn();
        accessor.extraMeteor$setSwitchedOn(on);

        ModulesAccessor modules = (ModulesAccessor) Modules.get();
        if (on) modules.extraMeteor$addActive(module);
        else modules.extraMeteor$removeActive(module);
    }

    @Override
    public void onActivate() {
        for (Module module : running()) {
            if (module.autoSubscribe) MeteorClient.EVENT_BUS.unsubscribe(module);
            module.onDeactivate();
        }
        halted = true;
    }

    @Override
    public void onDeactivate() {
        halted = false;
        for (Module module : running()) {
            module.settings.onActivated();
            if (module.autoSubscribe) MeteorClient.EVENT_BUS.subscribe(module);
            module.onActivate();
        }
    }

    /** The other modules that are switched on and would be running here. A copy, as they may switch themselves off. */
    private List<Module> running() {
        return Modules.get().getActive().stream()
            .filter(module -> module != this && (module.runInMainMenu || Utils.canUpdate()))
            .toList();
    }
}
