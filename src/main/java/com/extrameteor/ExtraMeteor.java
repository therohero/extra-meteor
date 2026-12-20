package com.extrameteor;

import com.extrameteor.commands.FindCommand;
import com.extrameteor.fixes.DoublePositionFix;
import com.extrameteor.modules.AntiDebuff;
import com.extrameteor.modules.FlyFollow;
import com.extrameteor.modules.AutoBlockExplosives;
import com.extrameteor.modules.BetterAttributeSwap;
import com.extrameteor.modules.CartAura;
import com.extrameteor.modules.ChestMemory;
import com.extrameteor.modules.AutoLibrarian;
import com.extrameteor.modules.AutoTrade;
import com.extrameteor.modules.AutoFarm;
import com.extrameteor.modules.ElytraSwap;
import com.extrameteor.modules.WindBoost;
import com.extrameteor.modules.SprintReset;
import com.extrameteor.modules.ExplosionWarning;
import com.extrameteor.modules.DurabilityGuard;
import com.extrameteor.modules.InstantSteal;
import com.extrameteor.modules.InvulnStretcher;
import com.extrameteor.modules.CreativeFlight;
import com.extrameteor.modules.Stop;
import com.extrameteor.modules.SpearOnetap;
import com.extrameteor.modules.SpearAura;
import com.mojang.logging.LogUtils;
import meteordevelopment.meteorclient.MeteorClient;
import meteordevelopment.meteorclient.addons.MeteorAddon;
import meteordevelopment.meteorclient.commands.Commands;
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
        Modules.get().add(new ChestMemory());
        Modules.get().add(new AutoLibrarian());
        Modules.get().add(new AutoTrade());
        Modules.get().add(new AutoFarm());
        Modules.get().add(new ElytraSwap());
        Modules.get().add(new WindBoost());
        Modules.get().add(new SprintReset());
        Modules.get().add(new ExplosionWarning());
        Modules.get().add(new DurabilityGuard());
        Modules.get().add(new CartAura());
        Modules.get().add(new AntiDebuff());
        Modules.get().add(new FlyFollow());
        Modules.get().add(new AutoBlockExplosives());
        Modules.get().add(new InvulnStretcher());
        Modules.get().add(new CreativeFlight());
        Modules.get().add(new SpearOnetap());
        Modules.get().add(new SpearAura());
        Modules.get().add(new Stop());

        Commands.add(new FindCommand());

        // Always on: without it some Meteor modules get you kicked.
        MeteorClient.EVENT_BUS.subscribe(new DoublePositionFix());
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
