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
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.MerchantMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.trading.MerchantOffer;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class ExampleModClient implements ClientModInitializer {

    // 0 = block maydalovchi, 1 = crystal qiluvchi, 2 = comprest qiluvchi
    static final int N = 3;
    static double[][] STATIONS = new double[N][3];
    static final String[] NAMES = {"1: Block", "2: Crystal", "3: Comprest"};

    // Zanjir: crystal(shard) -> comprest(large bud) -> super(cluster) -> ultra(block)
    static final Item SHARD = Items.AMETHYST_SHARD;
    static final Item COMPREST = Items.LARGE_AMETHYST_BUD;
    static final Item SUPER = Items.AMETHYST_CLUSTER;
    static final Item ULTRA = Items.AMETHYST_BLOCK;
    static final Item[] BLOCKS = {Items.DIAMOND_BLOCK, Items.EMERALD_BLOCK, Items.GOLD_BLOCK, Items.IRON_BLOCK};
    static final Item[] RAWS = {Items.DIAMOND, Items.EMERALD, Items.GOLD_INGOT, Items.IRON_INGOT};
    static final Item[] ALL = {Items.DIAMOND_BLOCK, Items.EMERALD_BLOCK, Items.GOLD_BLOCK, Items.IRON_BLOCK,
            Items.DIAMOND, Items.EMERALD, Items.GOLD_INGOT, Items.IRON_INGOT,
            Items.AMETHYST_SHARD, Items.LARGE_AMETHYST_BUD, Items.AMETHYST_CLUSTER, Items.AMETHYST_BLOCK};

    static final int BLOCK_BUDGET = 64; // bir borishda maydalanadigan block soni (1 stak)
    static final int RESERVE = 64;      // inventarda doim qoldiriladigan joy (drop bo'lmasligi uchun)

    static KeyMapping toggleKey, menuKey;
    static boolean running = false;
    static final int IDLE = 0, WALK = 1, OPEN = 2, TRADE = 3, HELP = 4;
    static int state = IDLE, station = 0, fromStation = -1, t = 0;
    static int sigBefore = 0;

    // yurish
    static List<double[]> route = new ArrayList<>();
    static int routeIdx = 0, walkTicks = 0, blockTicks = 0, avoidDir = 0, avoidTicks = 0, clearCount = 0;
    static boolean flipped = false;

    // o'rganilgan yo'llar
    static Map<Integer, List<double[]>> learned = new HashMap<>();
    static List<double[]> rec = new ArrayList<>();
    static int helpTick = 0;

    // trade
    static int ti = 0, ph = 0, wait = 0, pending = 0, sub = 0, budget = 0;
    static boolean spaceFull = false;
    static boolean did = false, passProgress = false;

    // ---------- yordamchi ----------
    static void msg(String s) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) mc.player.displayClientMessage(Component.literal(s), true); // ortada
    }

    static void stopKeys(Minecraft mc) {
        mc.options.keyUp.setDown(false);
        mc.options.keyJump.setDown(false);
        mc.options.keySprint.setDown(false);
    }

    static boolean in(Item it, Item[] arr) {
        for (Item a : arr) {
            if (a == it) return true;
        }
        return false;
    }

    static int count(Minecraft mc, Item... items) {
        int total = 0;
        if (mc.player == null) return 0;
        for (int i = 0; i < 36; i++) {
            ItemStack st = mc.player.getInventory().getItem(i);
            if (st.isEmpty()) continue;
            for (Item it : items) {
                if (st.is(it)) {
                    total += st.getCount();
                    break;
                }
            }
        }
        return total;
    }

    static int signature(Minecraft mc) {
        int sum = 0;
        for (int i = 0; i < ALL.length; i++) {
            sum += count(mc, ALL[i]) * (i * 2 + 3);
        }
        return sum;
    }

    static int room(Minecraft mc, Item item) {
        int max = new ItemStack(item).getMaxStackSize();
        int r = 0;
        for (int i = 0; i < 36; i++) {
            ItemStack s = mc.player.getInventory().getItem(i);
            if (s.isEmpty()) r += max;
            else if (s.is(item)) r += Math.max(0, max - s.getCount());
        }
        return r;
    }

    static Item nextOf(Item i) {
        if (i == SHARD) return COMPREST;
        if (i == COMPREST) return SUPER;
        if (i == SUPER) return ULTRA;
        return null;
    }

    static boolean accept(MerchantOffer o, int s) {
        ItemStack a = o.getCostA();
        ItemStack res = o.getResult();
        if (a.isEmpty() || res.isEmpty()) return false;
        if (!o.getCostB().isEmpty()) return false;
        if (o.isOutOfStock()) return false;
        Item ai = a.getItem();
        Item ri = res.getItem();
        if (s == 0) return in(ai, BLOCKS) && !in(ri, BLOCKS);
        if (s == 1) return in(ai, RAWS) && ri == SHARD;
        return a.getCount() == 32 && nextOf(ai) != null && ri == nextOf(ai);
    }

    static boolean hasWork(Minecraft mc, int s) {
        if (s == 0) return count(mc, BLOCKS) > 0;
        if (s == 1) return count(mc, RAWS) > 0;
        return count(mc, SHARD) >= 32 || count(mc, COMPREST) >= 32 || count(mc, SUPER) >= 32;
    }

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

    // ---------- yurish yordamchilari ----------
    static float approach(float cur, float target, float maxStep) {
        float d = Mth.wrapDegrees(target - cur);
        if (Math.abs(d) <= maxStep) return cur + d;
        return cur + Math.signum(d) * maxStep;
    }

    static boolean clear(Minecraft mc, float yaw, double dist) {
        double vx = -Math.sin(Math.toRadians(yaw));
        double vz = Math.cos(Math.toRadians(yaw));
        AABB box = mc.player.getBoundingBox();
        for (double d = 0.5; d <= dist + 0.001; d += 0.5) {
            if (!mc.level.noCollision(mc.player, box.move(vx * d, 0, vz * d))) return false;
        }
        return true;
    }

    static Entity nearestVillager(Minecraft mc) {
        AABB box = mc.player.getBoundingBox().inflate(6.0);
        List<Entity> list = mc.level.getEntities(mc.player, box, e -> e.getType() == EntityType.VILLAGER);
        Entity best = null;
        double bd = 1e9;
        for (Entity e : list) {
            double d = e.distanceToSqr(mc.player);
            if (d < bd) {
                bd = d;
                best = e;
            }
        }
        return best;
    }

    // villagerga silliq qarash. Qarab bo'lsa true
    static boolean lookAt(Minecraft mc, Entity e, float step) {
        Vec3 eye = mc.player.getEyePosition();
        double dx = e.getX() - eye.x;
        double dy = (e.getY() + e.getBbHeight() * 0.6) - eye.y;
        double dz = e.getZ() - eye.z;
        double hd = Math.sqrt(dx * dx + dz * dz);
        float yaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);
        float pitch = (float) (-Math.toDegrees(Math.atan2(dy, hd)));
        mc.player.setYRot(approach(mc.player.getYRot(), yaw, step));
        mc.player.setXRot(approach(mc.player.getXRot(), pitch, step));
        return Math.abs(Mth.wrapDegrees(yaw - mc.player.getYRot())) < 3f
                && Math.abs(pitch - mc.player.getXRot()) < 3f;
    }

    static double horiz(Minecraft mc, double[] c) {
        double dx = c[0] - mc.player.getX();
        double dz = c[2] - mc.player.getZ();
        return Math.sqrt(dx * dx + dz * dz);
    }

    // ---------- boshqaruv ----------
    static void goTo(Minecraft mc, int s, int from) {
        station = s;
        fromStation = from;
        state = WALK;
        walkTicks = 0;
        blockTicks = 0;
        avoidDir = 0;
        clearCount = 0;
        flipped = false;
        route = new ArrayList<>();
        List<double[]> l = learned.get((from + 1) * 10 + s);
        if (l != null) route.addAll(l);
        route.add(STATIONS[s]);
        routeIdx = 0;
        sigBefore = signature(mc);
        msg("-> " + NAMES[s]);
    }

    static void start() {
        Minecraft mc = Minecraft.getInstance();
        if (!coordsSet()) {
            msg("Avval menyuda 3 ta koordinatani kiriting");
            return;
        }
        int first = nextStation(mc, -1);
        if (first < 0) {
            msg("Inventarda trade qiladigan narsa yo'q");
            return;
        }
        running = true;
        msg("AutoTrade: YONDI");
        goTo(mc, first, -1);
    }

    static void stop(String why) {
        running = false;
        state = IDLE;
        stopKeys(Minecraft.getInstance());
        msg("AutoTrade: O'CHDI (" + why + ")");
    }

    static void startHelp(Minecraft mc) {
        stopKeys(mc);
        state = HELP;
        helpTick = 0;
        rec = new ArrayList<>();
        rec.add(new double[]{mc.player.getX(), mc.player.getY(), mc.player.getZ()});
        msg("YORDAM KERAK: yo'ldan o'zingiz o'ting");
    }

    static void finishVisit(Minecraft mc) {
        mc.player.closeContainer();
        if (signature(mc) == sigBefore) {
            stop(spaceFull ? "inventar to'ldi" : "o'zgarish bo'lmadi");
            return;
        }
        int next = nextStation(mc, station);
        if (next < 0) {
            stop("hammasi tugadi");
        } else {
            goTo(mc, next, station);
        }
    }

    // ---------- har tickda ----------
    static void tick(Minecraft mc) {
        while (menuKey.consumeClick()) {
            if (mc.screen == null) mc.setScreen(new AutoTradeScreen());
        }
        while (toggleKey.consumeClick()) {
            if (running) stop("V bosildi");
            else start();
        }
        if (!running || mc.player == null || mc.level == null || mc.gameMode == null) return;

        if (state == HELP) {
            tickHelp(mc);
        } else if (state == WALK) {
            tickWalk(mc);
        } else if (state == OPEN) {
            tickOpen(mc);
        } else if (state == TRADE) {
            tickTrade(mc);
        }
    }
        // ===== YORDAM: o'yinchi o'zi o'tadi, mod yo'lni yozib oladi =====
    static void tickHelp(Minecraft mc) {
        helpTick++;
        if (helpTick % 60 == 0) msg("YORDAM KERAK: yo'ldan o'zingiz o'ting");
        double[] last = rec.get(rec.size() - 1);
        double ddx = mc.player.getX() - last[0];
        double ddy = mc.player.getY() - last[1];
        double ddz = mc.player.getZ() - last[2];
        if (Math.sqrt(ddx * ddx + ddy * ddy + ddz * ddz) > 1.5) {
            rec.add(new double[]{mc.player.getX(), mc.player.getY(), mc.player.getZ()});
        }
        if (horiz(mc, STATIONS[station]) < 2.2) {
            learned.put((fromStation + 1) * 10 + station, new ArrayList<>(rec));
            msg("Yo'l eslab qolindi");
            state = OPEN;
            t = 0;
        }
    }

    // ===== YURISH =====
    static void tickWalk(Minecraft mc) {
        if (mc.screen != null) {
            stopKeys(mc);
            return;
        }
        double[] c = route.get(routeIdx);
        boolean last = routeIdx == route.size() - 1;
        double dx = c[0] - mc.player.getX();
        double dz = c[2] - mc.player.getZ();
        double dist = Math.sqrt(dx * dx + dz * dz);
        if (dist < (last ? 2.0 : 1.5)) {
            if (last) {
                stopKeys(mc);
                state = OPEN;
                t = 0;
            } else {
                routeIdx++;
            }
            return;
        }
        walkTicks++;
        if (walkTicks > 2400) {
            stop("yetib bo'lmadi");
            return;
        }

        float heading = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);

        if (mc.player.horizontalCollision) blockTicks++;
        else if (blockTicks > 0) blockTicks--;

        if (avoidDir == 0) {
            if (blockTicks > 14) {
                boolean leftClear = clear(mc, heading - 90f, 2.0);
                boolean rightClear = clear(mc, heading + 90f, 2.0);
                if (leftClear) {
                    avoidDir = -1;
                } else if (rightClear) {
                    avoidDir = 1;
                } else {
                    startHelp(mc);
                    return;
                }
                avoidTicks = 0;
                flipped = false;
                blockTicks = 0;
                clearCount = 0;
            }
        } else {
            avoidTicks++;
            if (clear(mc, heading, 2.5)) clearCount++;
            else clearCount = 0;
            if (clearCount >= 4) {
                avoidDir = 0;
                blockTicks = 0;
            } else if (blockTicks > 10) {
                if (!flipped) {
                    avoidDir = -avoidDir;
                    flipped = true;
                    blockTicks = 0;
                } else {
                    startHelp(mc);
                    return;
                }
            } else if (avoidTicks > 200) {
                startHelp(mc);
                return;
            }
        }

        float moveYaw = heading;
        if (avoidDir == -1) moveYaw = heading - 90f;
        if (avoidDir == 1) moveYaw = heading + 90f;
        mc.player.setYRot(approach(mc.player.getYRot(), moveYaw, 30f));
        mc.player.setXRot(approach(mc.player.getXRot(), 0f, 10f));
        boolean aligned = Math.abs(Mth.wrapDegrees(moveYaw - mc.player.getYRot())) < 60f;
        mc.options.keyUp.setDown(aligned);
        mc.options.keySprint.setDown(true);
        mc.options.keyJump.setDown(mc.player.onGround()); // sakrab yugurish
    }

    // ===== VILLAGERNI OCHISH (silliq qarab) =====
    static void tickOpen(Minecraft mc) {
        if (mc.screen instanceof MerchantScreen) {
            state = TRADE;
            ti = 0;
            ph = 0;
            wait = 3;
            pending = 0;
            sub = 0;
            budget = BLOCK_BUDGET;
            spaceFull = false;
            did = false;
            passProgress = false;
            t = 0;
            return;
        }
        if (mc.screen != null) return;
        stopKeys(mc);
        t++;
        if (t > 400) {
            stop("villager topilmadi");
            return;
        }
        Entity v = nearestVillager(mc);
        if (v == null) {
            if (t > 80) stop("villager topilmadi");
            return;
        }
        boolean aimed = lookAt(mc, v, 4.0f);
        if (aimed && t % 8 == 0) {
            mc.gameMode.interact(mc.player, v, InteractionHand.MAIN_HAND);
        }
    }

    // ===== TRADE =====
    static void tickTrade(Minecraft mc) {
        if (!(mc.screen instanceof MerchantScreen screen)) {
            state = OPEN;
            t = 0;
            return;
        }
        MerchantMenu menu = screen.getMenu();
        int size = menu.getOffers().size();
        if (size == 0) {
            t++;
            if (t > 80) stop("trade ro'yxati bo'sh");
            return;
        }
        if (wait > 0) {
            wait--;
            return;
        }

        if (ph == 0) { // keyingi mos trade'ni topish
            while (ti < size && !accept(menu.getOffers().get(ti), station)) ti++;
            if (ti >= size || (station == 0 && budget <= 0)) {
                // comprest villageri: yangi hosil bo'lgan itemlar uchun qayta aylanish
                if (station == 2 && passProgress && hasWork(mc, 2)) {
                    passProgress = false;
                    ti = 0;
                    return;
                }
                finishVisit(mc);
                return;
            }
            mc.getConnection().send(new ServerboundSelectTradePacket(ti));
            ph = 1;
            wait = 4;
            return;
        }

        if (ph == 1) { // nechta trade qilish mumkinligini hisoblash
            did = false;
            MerchantOffer o = menu.getOffers().get(ti);
            ItemStack input = menu.getSlot(0).getItem();
            int c = o.getCostA().getCount();
            int r = o.getResult().getCount();
            int avail = 0;
            if (!input.isEmpty() && input.is(o.getCostA().getItem())) avail = input.getCount() / c;
            if (avail <= 0) {
                ph = 3;
                return;
            }
            int roomTrades = Math.max(0, (room(mc, o.getResult().getItem()) - RESERVE) / r);
            int n = Math.min(avail, roomTrades);
            if (station == 0) n = Math.min(n, budget);
            if (n <= 0) {
                if (roomTrades <= 0) spaceFull = true;
                ph = 3;
                return;
            }
            if (station == 0) budget -= n;
            did = true;
            if (n == avail) {
                mc.gameMode.handleInventoryMouseClick(menu.containerId, 2, 0, ClickType.QUICK_MOVE, mc.player);
                ph = 3;
                wait = 3;
            } else {
                pending = n;
                sub = 0;
                ph = 2;
            }
            return;
        }

        if (ph == 2) { // bittalab trade (joy yoki limit yetmasa)
            if (pending <= 0) {
                ph = 3;
                return;
            }
            if (sub == 0) {
                if (!menu.getSlot(2).hasItem()) {
                    pending = 0;
                    return;
                }
                mc.gameMode.handleInventoryMouseClick(menu.containerId, 2, 0, ClickType.PICKUP, mc.player);
                sub = 1;
                wait = 1;
            } else {
                ItemStack carried = menu.getCarried();
                int target = -1;
                for (int i = 3; i < 39 && target < 0; i++) {
                    ItemStack st = menu.getSlot(i).getItem();
                    if (!st.isEmpty() && st.is(carried.getItem())
                            && st.getCount() + carried.getCount() <= st.getMaxStackSize()) {
                        target = i;
                    }
                }
                for (int i = 3; i < 39 && target < 0; i++) {
                    if (menu.getSlot(i).getItem().isEmpty()) target = i;
                }
                if (target < 0) {
                    pending = 0;
                    spaceFull = true;
                    return;
                }
                mc.gameMode.handleInventoryMouseClick(menu.containerId, target, 0, ClickType.PICKUP, mc.player);
                pending--;
                sub = 0;
                wait = 1;
            }
            return;
        }

        if (ph == 3) { // qolgan kirish itemlarini inventarga qaytarish
            if (!menu.getSlot(0).getItem().isEmpty()) {
                mc.gameMode.handleInventoryMouseClick(menu.containerId, 0, 0, ClickType.QUICK_MOVE, mc.player);
            }
            if (!menu.getSlot(1).getItem().isEmpty()) {
                mc.gameMode.handleInventoryMouseClick(menu.containerId, 1, 0, ClickType.QUICK_MOVE, mc.player);
            }
            if (did) {
                passProgress = true; // shu trade'ni qayta tanlab, qolgan itemlarni ham o'tkazamiz
            } else {
                ti++;
            }
            did = false;
            ph = 0;
            wait = 2;
        }
                        }
        // ---------- kirish nuqtasi ----------
    @Override
    public void onInitializeClient() {
        toggleKey = KeyBindingHelper.registerKeyBinding(new KeyMapping(
                "key.autotrade.toggle", GLFW.GLFW_KEY_V, KeyMapping.Category.MISC));
        menuKey = KeyBindingHelper.registerKeyBinding(new KeyMapping(
                "key.autotrade.menu", GLFW.GLFW_KEY_RIGHT_SHIFT, KeyMapping.Category.MISC));

        ClientTickEvents.END_CLIENT_TICK.register(mc -> tick(mc));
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
                    for (int s = 0; s < N; s++) {
                        for (int i = 0; i < 3; i++) {
                            STATIONS[s][i] = Double.parseDouble(boxes[s][i].getValue().trim());
                        }
                    }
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
