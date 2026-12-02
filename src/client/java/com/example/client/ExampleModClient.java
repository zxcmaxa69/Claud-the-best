package com.example.client;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.MerchantScreen;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.MerchantMenu;
import org.lwjgl.glfw.GLFW;

public class ExampleModClient implements ClientModInitializer {

    private static KeyMapping toggleKey;
    private static boolean running = false;
    private static int tick = 0;

    // Qaysi trade qatorini bosish kerak (0 dan boshlanadi). Hozircha 0 = birinchi qator
    private static final int TRADE_INDEX = 0;

    @Override
    public void onInitializeClient() {
        toggleKey = KeyBindingHelper.registerKeyBinding(new KeyMapping(
                "key.autotrade.toggle",
                GLFW.GLFW_KEY_R,
                KeyMapping.Category.MISC
        ));

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (toggleKey.consumeClick()) {
                running = !running;
                if (client.player != null) {
                    client.player.displayClientMessage(
                            net.minecraft.network.chat.Component.literal(
                                    "AutoTrade: " + (running ? "YOQILDI" : "O'CHDI")), true);
                }
            }

            if (!running) return;
            if (!(client.screen instanceof MerchantScreen screen)) return;

            // Har 4 tickda bir marta (sekinroq, xavfsizroq)
            tick++;
            if (tick % 4 != 0) return;

            Player player = client.player;
            MerchantMenu menu = screen.getMenu();
            if (player == null || client.gameMode == null) return;

            // 1) Trade qatorini tanlash
            client.gameMode.handleInventoryMouseClick(menu.containerId, 0, 0, ClickType.QUICK_MOVE, player);
            menu.setSelectionHint(TRADE_INDEX);
            menu.tryMoveItems(TRADE_INDEX);

            // 2) Natija slotidan (2-slot) Shift+bosish bilan olish
            client.gameMode.handleInventoryMouseClick(menu.containerId, 2, 0, ClickType.QUICK_MOVE, player);
        });
    }
}
