package com.extrameteor;

import com.extrameteor.modules.BetterAttributeSwap;
import com.extrameteor.modules.InstantSteal;
import com.mojang.logging.LogUtils;
import meteordevelopment.meteorclient.addons.MeteorAddon;
import meteordevelopment.meteorclient.systems.modules.Category;
import meteordevelopment.meteorclient.systems.modules.Modules;
import org.slf4j.Logger;

public class ExtraMeteor extends MeteorAddon {
    public static final Logger LOG = LogUtils.getLogger();
    public static final Category CATEGORY = new Category("Extra");

    @Override
    public void onInitialize() {
        LOG.info("Initializing Extra Meteor");

        Modules.get().add(new InstantSteal());
        Modules.get().add(new BetterAttributeSwap());
    }

    @Override
    public void onRegisterCategories() {
        Modules.registerCategory(CATEGORY);
    }

    @Override
    public String getPackage() {
        return "com.extrameteor";
    }
}
