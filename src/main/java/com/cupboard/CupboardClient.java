package com.cupboard;

import com.cupboard.config.CupboardConfig;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.minecraft.client.Minecraft;


public class CupboardClient implements ClientModInitializer {

    @Override
    public void onInitializeClient() {
        ScreenEvents.AFTER_INIT.register((a,b,c,d) -> CupboardConfig.initloadAll());
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (!Minecraft.getInstance().hasSingleplayerServer()) {
                CupboardConfig.pollConfigs();
            }
        });
    }
}
