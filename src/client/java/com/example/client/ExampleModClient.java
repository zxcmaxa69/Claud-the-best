package com.example.client;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.MerchantScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ServerboundSelectTradePacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.MerchantMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.AABB;
import org.lwjgl.glfw.GLFW;

import java.util.List;

public class ExampleModClient implements ClientModInitializer {

    // 0 = block maydalovchi, 1 = crystal qiluvchi, 2 = comprest qiluvchi
    static final int N = 3;
    static double[][] STATIONS = new double[N][3];
    static final String[] NAMES = {"1: Block", "2: Crystal", "3: Comprest"};

    // Zanjir itemlari (rasmingizdagi tartib): shard -> 2-item -> 3-item -> amethyst bloki
    static final Item COMPREST = Items.MEDIUM_AMETHYST_BUD;  // 2-item
    static final Item SUPER = Items.AMETHYST_CLUSTER;        // 3-item

    static KeyMapping toggleKey, menuKey;
    static boolean running = false;
    static final int IDLE = 0, WALK = 1, OPEN = 2, TRADE = 3;
    static int state = IDLE, station = 0, tradeIdx = 0, t = 0, walkTicks = 0;
    static int sigBefore = 0;

    // ---------- yordamchi ----------
    static void msg(String s) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) mc.player.displayClientMessage(Component.literal(s), false);
    }

    static void stopKeys(Minecraft mc) {
        mc.options.keyUp.setDown(false);
        mc.options.keyJump.setDown(false);
    }

    static int count(Minecraft mc, Item... items) {
        int total = 0;
        if (mc.player == null) return 0;
        int size = mc.player.getInventory().getContainerSize();
        for (int i = 0; i < size; i++) {
            ItemStack st = mc.player.getInventory().getItem(i);
            if (st.isEmpty()) continue;
            for (Item it : items) {
                if (st.is(it)) { total += st.getCount(); break; }
            }
        }
        return total;
    }

    // Inventardagi zanjir itemlari "imzosi" (o'zgarish bo'lganini bilish uchun)
    static int signature(Minecraft mc) {
        return count(mc, Items.DIAMOND_BLOCK) * 3
                + count(mc, Items.EMERALD_BLOCK) * 5
                + count(mc, Items.GOLD_BLOCK) * 7
                + count(mc, Items.IRON_BLOCK) * 11
                + count(mc, Items.DIAMOND) * 13
                + count(mc, Items.EMERALD) * 17
                + count(mc, Items.GOLD_INGOT) * 19
                + count(mc, Items.IRON_INGOT) * 23
                + count(mc, Items.AMETHYST_SHARD) * 29
                + count(mc, COMPREST) * 31
                + count(mc, SUPER) * 37
                + count(mc, Items.AMETHYST_BLOCK) * 41;
    }

    static boolean hasWork(Minecraft mc, int s) {
        if (s == 0) {
            return count(mc, Items.DIAMOND_BLOCK, Items.EMERALD_BLOCK,
                    Items.GOLD_BLOCK, Items.IRON_BLOCK) > 0;
        }
        if (s == 1) {
            return count(mc, Items.DIAMOND, Items.EMERALD,
                    Items.GOLD_INGOT, Items.IRON_INGOT) > 0;
        }
        return count(mc, Items.AMETHYST_SHARD) >= 32
                || count(mc, COMPREST) >= 32
                || count(mc, SUPER) >= 32;
    }

    // from dan keyingi, ishi bor villager. Yo'q bo'lsa -1
    static int nextStation(Minecraft mc, int from) {
        for (int k = 0; k < N; k++) {
            int s = (from + 1 + k) % N;
            if (hasWork(mc, s)) return s;
        }
        return -1;
    }

    static boolean coordsSet() {
        for (int s = 0; s < N; s++) {
            if (STATIONS[s][0] == 0 && STATIONS[s][1] == 0 && STATIONS[s][2] == 0) return false;
        }
        return true;
    }

    static void goTo(Minecraft mc, int s) {
        station = s;
        state = WALK;
        walkTicks = 0;
        sigBefore = signature(mc);
        msg("-> " + NAMES[s]);
    }

    static void start() {
        Minecraft mc = Minecraft.getInstance();
        if (!coordsSet()) { msg("Avval menyuda 3 ta koordinatani kiriting"); return; }
        int first = nextStation(mc, -1);
        if (first < 0) { msg("Inventarda trade qiladigan narsa yo'q"); return; }
        running = true;
        msg("AutoTrade: BOSHLANDI");
        goTo(mc, first);
    }

    static void stop(String why) {
        running = false;
        state = IDLE;
        stopKeys(Minecraft.getInstance());
        msg("AutoTrade: TO'XTADI (" + why + ")");
    }

    // ---------- asosiy ----------
    @Override
    public void onInitializeClient() {
        toggleKey = KeyBindingHelper.registerKeyBinding(new KeyMapping(
                "key.autotrade.toggle", GLFW.GLFW_KEY_V, KeyMapping.Category.MISC));
        menuKey = KeyBindingHelper.registerKeyBinding(new KeyMapping(
                "key.autotrade.menu", GLFW.GLFW_KEY_RIGHT_SHIFT, KeyMapping.Category.MISC));

        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            while (menuKey.consumeClick()) {
                if (mc.screen == null) mc.setScreen(new AutoTradeScreen());
            }
            while (toggleKey.consumeClick()) {
                if (running) stop("V bosildi"); else start();
            }
            if (!running || mc.player == null || mc.level == null || mc.gameMode == null) return;

            if (state == WALK) {
                if (mc.screen != null) { stopKeys(mc); return; }
                double[] c = STATIONS[station];
                double dx = c[0] - mc.player.getX();
                double dz = c[2] - mc.player.getZ();
                double dist = Math.sqrt(dx * dx + dz * dz);
                if (dist < 2.2) {
                    stopKeys(mc);
                    state = OPEN;
                    t = 0;
                    return;
                }
                if (++walkTicks > 1200) { stop("yetib bo'lmadi"); return; }
                float yaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);
                mc.player.setYRot(yaw);
                mc.player.setXRot(0f);
                mc.options.keyUp.setDown(true);
                mc.options.keyJump.setDown(mc.player.horizontalCollision);
                return;
            }

            if (state == OPEN) {
                if (mc.screen instanceof MerchantScreen) {
                    state = TRADE;
                    tradeIdx = 0;
                    t = 0;
                    return;
                }
                t++;
                if (t > 100) { stop("villager topilmadi"); return; }
                if (t % 10 == 1) {
                    AABB box = mc.player.getBoundingBox().inflate(5.0);
                    List<Entity> list = mc.level.getEntities(mc.player, box,
                            e -> e.getType() == EntityType.VILLAGER);
                    if (!list.isEmpty()) {
                        mc.gameMode.interact(mc.player, list.get(0), InteractionHand.MAIN_HAND);
                    }
                }
                return;
            }

            if (state == TRADE) {
                if (!(mc.screen instanceof MerchantScreen screen)) { state = OPEN; t = 0; return; }
                MerchantMenu menu = screen.getMenu();
                int size = menu.getOffers().size();
                t++;
                if (size == 0) {
                    if (t > 60) stop("trade ro'yxati bo'sh");
                    return;
                }
                if (tradeIdx >= size) {
                    // shu villager tugadi
                    mc.player.closeContainer();
                    if (signature(mc) == sigBefore) {
                        stop("o'zgarish bo'lmadi");
                        return;
                    }
                    int next = nextStation(mc, station);
                    if (next < 0) {
                        stop("hammasi tugadi");
                    } else {
                        goTo(mc, next);
                    }
                    return;
                }
                int phase = t % 6;
                if (phase == 1) {
                    mc.getConnection().send(new ServerboundSelectTradePacket(tradeIdx));
                } else if (phase == 4) {
                    if (menu.getSlot(2).hasItem()) {
                        mc.gameMode.handleInventoryMouseClick(
                                menu.containerId, 2, 0, ClickType.QUICK_MOVE, mc.player);
                    } else {
                        tradeIdx++;
                    }
                }
            }
        });
    }

    // ---------- Menyu ----------
    static class AutoTradeScreen extends Screen {
        private final EditBox[][] boxes = new EditBox[N][3];

        AutoTradeScreen() {
            super(Component.literal("AutoTrade"));
        }

        @Override
        protected void init() {
            int cx = this.width / 2;
            String[] hints = {"X", "Y", "Z"};
            for (int s = 0; s < N; s++) {
                int y = 20 + s * 30;
                for (int i = 0; i < 3; i++) {
                    EditBox b = new EditBox(this.font, cx - 130 + i * 62, y, 58, 20, Component.literal(hints[i]));
                    b.setHint(Component.literal(NAMES[s].substring(0, 1) + hints[i]));
                    b.setMaxLength(12);
                    if (STATIONS[s][0] != 0 || STATIONS[s][1] != 0 || STATIONS[s][2] != 0) {
                        b.setValue(String.valueOf(Math.round(STATIONS[s][i] * 10.0) / 10.0));
                    }
                    boxes[s][i] = b;
                    this.addRenderableWidget(b);
                }
                final int row = s;
                this.addRenderableWidget(Button.builder(Component.literal("Joyim"), btn -> {
                    Minecraft mc = Minecraft.getInstance();
                    if (mc.player == null) return;
                    boxes[row][0].setValue(String.valueOf(Math.round(mc.player.getX() * 10.0) / 10.0));
                    boxes[row][1].setValue(String.valueOf(Math.round(mc.player.getY() * 10.0) / 10.0));
                    boxes[row][2].setValue(String.valueOf(Math.round(mc.player.getZ() * 10.0) / 10.0));
                }).bounds(cx + 60, y, 50, 20).build());
            }
            int by = 20 + N * 30 + 5;
            this.addRenderableWidget(Button.builder(Component.literal("START"), btn -> {
                try {
                    for (int s = 0; s < N; s++)
                        for (int i = 0; i < 3; i++)
                            STATIONS[s][i] = Double.parseDouble(boxes[s][i].getValue().trim());
                } catch (Exception e) {
                    msg("Koordinata noto'g'ri");
                    return;
                }
                Minecraft.getInstance().setScreen(null);
                start();
            }).bounds(cx - 60, by, 55, 20).build());
            this.addRenderableWidget(Button.builder(Component.literal("STOP"), btn -> {
                Minecraft.getInstance().setScreen(null);
                stop("menyudan");
            }).bounds(cx + 5, by, 55, 20).build());
        }
    }
                   }
