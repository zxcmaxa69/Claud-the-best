package com.example.client;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * MultiAFK Manager (alohida mod, MIT litsenziya) bilan ko'prik:
 *  - MultiAFK tugmalari bosh menyu, multiplayer va pauza oynasida sichqoncha olib borilganda ko'rinadi
 *  - bizning menyudagi "Akk" tugmasi MultiAFK menejerini ochadi, "Go AFK" tugmasi akkauntni fonga qo'yadi
 *  - MultiAFK'ning "I" tugmasi bo'shatiladi
 *  - MultiAFK "Edit" oynasida chap pastda akkaunt inventari chiziladi
 * MultiAFK moduli o'rnatilmagan bo'lsa, hech narsa buzilmaydi.
 */
public class MultiAfkBridge {

    private static boolean keyDone = false;

    // Mod Menu ro'yxatida ko'rinmasligi kerak bo'lgan ichki modlar
    private static final String[] HIDE = {
            "multiafk", "baritone",
            "io_netty_netty-codec-socks", "io_netty_netty-handler-proxy", "dev_babbaj_nether-pathfinder"
    };

    /** config/modmenu.json dagi "hidden_mods" ga ichki modlarni qo'shadi (Mod Menu ularni ko'rsatmaydi). */
    private static void hideFromModMenu() {
        try {
            Path p = FabricLoader.getInstance().getConfigDir().resolve("modmenu.json");
            JsonObject root = new JsonObject();
            if (Files.exists(p)) {
                try {
                    JsonElement e = JsonParser.parseString(Files.readString(p));
                    if (e.isJsonObject()) root = e.getAsJsonObject();
                } catch (Exception ex) {
                    return; // buzuq fayl: tegmaymiz
                }
            }
            JsonArray arr = root.has("hidden_mods") && root.get("hidden_mods").isJsonArray()
                    ? root.getAsJsonArray("hidden_mods") : new JsonArray();
            Set<String> have = new HashSet<>();
            for (JsonElement e : arr) have.add(e.getAsString());
            boolean changed = false;
            for (String id : HIDE) {
                if (have.add(id)) {
                    arr.add(id);
                    changed = true;
                }
            }
            if (changed) {
                root.add("hidden_mods", arr);
                Files.writeString(p, new GsonBuilder().setPrettyPrinting().create().toJson(root));
            }
        } catch (Throwable e) {
            // e'tiborsiz
        }
    }

    static void init() {
        hideFromModMenu();
        ScreenEvents.AFTER_INIT.register((client, screen, w, h) -> {
            if (screen instanceof TitleScreen || screen instanceof JoinMultiplayerScreen
                    || screen instanceof PauseScreen) {
                ScreenEvents.beforeRender(screen).register((s, g, mx, my, dt) -> hideButtons(s, mx, my));
            } else if (screen.getClass().getName().equals("dev.multiafk.a.a")) {
                ScreenEvents.afterRender(screen).register((s, g, mx, my, dt) -> drawEditInventory(s, g));
            }
        });
        ClientTickEvents.END_CLIENT_TICK.register(MultiAfkBridge::tick);
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) ->
                dispatcher.register(ClientCommandManager.literal("maxaacc")
                        .then(ClientCommandManager.argument("nik", StringArgumentType.word())
                                .suggests((ctx, b) -> {
                                    String pre = b.getRemainingLowerCase();
                                    for (String n : accountNames()) {
                                        if (n.toLowerCase().startsWith(pre)) b.suggest(n);
                                    }
                                    return b.buildFuture();
                                })
                                .then(ClientCommandManager.literal("autotrade")
                                        .then(ClientCommandManager.argument("holat", BoolArgumentType.bool())
                                                .executes(c -> {
                                                    String nik = StringArgumentType.getString(c, "nik");
                                                    if (BoolArgumentType.getBool(c, "holat")) autoTradeOn(nik);
                                                    else autoTradeOff(nik);
                                                    return 1;
                                                })))
                                .then(ClientCommandManager.literal("bgtrade")
                                        .then(ClientCommandManager.argument("holat", BoolArgumentType.bool())
                                                .executes(c -> {
                                                    String nik = StringArgumentType.getString(c, "nik");
                                                    if (BoolArgumentType.getBool(c, "holat")) bgOn(nik);
                                                    else bgOff(nik);
                                                    return 1;
                                                }))))));
    }

    // ---------- /maxaacc <nik> autotrade true|false ----------
    // Oyna MultiAFK orqali shu akkauntga o'tadi, AutoTrade ishlaydi, tugagach oyna avvalgi akkauntga qaytadi.
    private static int phase = 0; // 0 bo'sh, 1 o'tilmoqda, 2 savdo, 3 qaytilmoqda
    private static String target = null, back = null;
    private static int pt = 0;
    private static boolean abort = false;

    private static Object cfgList() throws Exception {
        Object cfg = Class.forName("dev.multiafk.d").getMethod("a").invoke(null);
        return cfg.getClass().getField("a").get(cfg);
    }

    private static String accName(Object acc) throws Exception {
        Field f = acc.getClass().getDeclaredField("a");
        f.setAccessible(true);
        return (String) f.get(acc);
    }

    static List<String> accountNames() {
        List<String> out = new ArrayList<>();
        try {
            for (Object a : (List<?>) cfgList()) out.add(accName(a));
        } catch (Throwable e) {
            // e'tiborsiz
        }
        return out;
    }

    private static Object findAcc(String nik) {
        try {
            for (Object a : (List<?>) cfgList()) {
                if (accName(a).equalsIgnoreCase(nik)) return a;
            }
        } catch (Throwable e) {
            // e'tiborsiz
        }
        return null;
    }

    private static String windowName(Minecraft mc) {
        try {
            Method m = Class.forName("dev.multiafk.b").getDeclaredMethod("a", Minecraft.class);
            m.setAccessible(true);
            return (String) m.invoke(null, mc);
        } catch (Throwable e) {
            return null;
        }
    }

    /** Akkauntni shu oynaga o'tkazadi. Xato bo'lsa matn, bo'lmasa null. */
    private static String play(Minecraft mc, String nik) {
        try {
            Object acc = findAcc(nik);
            if (acc == null) return "Bunday akkaunt MultiAFK'da yo'q: " + nik;
            Method m = Class.forName("dev.multiafk.b").getDeclaredMethod("c", Minecraft.class, acc.getClass());
            m.setAccessible(true);
            return (String) m.invoke(null, mc, acc);
        } catch (Throwable e) {
            return "O'tib bo'lmadi: " + e;
        }
    }

    private static void autoTradeOn(String nik) {
        Minecraft mc = Minecraft.getInstance();
        if (missing()) return;
        if (phase != 0) {
            ExampleModClient.msg("Band: avval hozirgi ish tugashini kuting (" + target + ")");
            return;
        }
        if (ExampleModClient.running) {
            ExampleModClient.msg("AutoTrade allaqachon ishlayapti");
            return;
        }
        if (findAcc(nik) == null) {
            ExampleModClient.msg("Bunday akkaunt MultiAFK'da yo'q: " + nik);
            return;
        }
        String cur = windowName(mc);
        abort = false;
        if (cur != null && cur.equalsIgnoreCase(nik)) {
            target = cur;
            back = null;
            ExampleModClient.start();
            phase = ExampleModClient.running ? 2 : 0;
            pt = 0;
            return;
        }
        String err = play(mc, nik);
        if (err != null) {
            ExampleModClient.msg(err);
            return;
        }
        target = nik;
        back = cur;
        phase = 1;
        pt = 0;
        ExampleModClient.msg("[" + nik + "] ga o'tilmoqda, savdo boshlanadi");
    }

    private static void autoTradeOff(String nik) {
        if (phase == 0 || target == null || !target.equalsIgnoreCase(nik)) {
            ExampleModClient.msg("[" + nik + "] uchun ishlayotgan auto trade yo'q");
            return;
        }
        if (phase == 1) {
            abort = true;
        } else if (phase == 2 && ExampleModClient.running) {
            ExampleModClient.stop("buyruq bilan to'xtatildi");
        }
    }

    // ---------- /maxaacc <nik> bgtrade true|false (fon rejimi, oyna o'tmaydi) ----------
    private static boolean bgActive = false, bgStarted = false;
    private static String bgNik = null;
    private static Object bgHolder = null;
    private static String bgEnd = null;

    private static Object sessionOf(String nik) {
        try {
            Class<?> bc = Class.forName("dev.multiafk.b");
            for (Method m : bc.getDeclaredMethods()) {
                if (Modifier.isStatic(m.getModifiers()) && m.getParameterCount() == 1
                        && m.getParameterTypes()[0] == String.class
                        && m.getReturnType().getName().equals("dev.multiafk.e")) {
                    m.setAccessible(true);
                    return m.invoke(null, nik);
                }
            }
        } catch (Throwable e) {
            // e'tiborsiz
        }
        return null;
    }

    private static boolean parked(Object sess) {
        try {
            Method m = sess.getClass().getDeclaredMethod("e");
            m.setAccessible(true);
            return (Boolean) m.invoke(sess);
        } catch (Throwable e) {
            return false;
        }
    }

    private static Object holderOf(Object sess) {
        try {
            for (Field f : sess.getClass().getDeclaredFields()) {
                if (f.getType().getName().equals("dev.multiafk.i")) {
                    f.setAccessible(true);
                    return f.get(sess);
                }
            }
        } catch (Throwable e) {
            // e'tiborsiz
        }
        return null;
    }

    private static void bgOn(String nik) {
        Minecraft mc = Minecraft.getInstance();
        if (missing()) return;
        if (bgActive || phase != 0 || ExampleModClient.running) {
            ExampleModClient.msg("Band: avval hozirgi auto trade tugashini kuting");
            return;
        }
        String cur = windowName(mc);
        if (cur != null && cur.equalsIgnoreCase(nik)) {
            ExampleModClient.msg("Bu akkaunt hozir oynada. Oddiy autotrade ishlating");
            return;
        }
        Object sess = sessionOf(nik);
        if (sess == null) {
            ExampleModClient.msg("[" + nik + "] MultiAFK da ishga tushirilmagan");
            return;
        }
        if (!parked(sess)) {
            ExampleModClient.msg("[" + nik + "] oddiy fon rejimida (dunyosiz). Avval uni Play bilan oynada oching, "
                    + "keyin Go AFK bosing. Shunda u dunyosi bilan saqlanadi");
            return;
        }
        Object holder = holderOf(sess);
        if (holder == null) {
            ExampleModClient.msg("[" + nik + "] hali serverga to'liq kirmagan");
            return;
        }
        bgNik = nik;
        bgHolder = holder;
        bgStarted = false;
        bgEnd = null;
        bgActive = true;
        ExampleModClient.bgRun = true;
        ExampleModClient.msg("[" + nik + "] fonda savdo boshlanmoqda");
    }

    private static void bgOff(String nik) {
        if (!bgActive || bgNik == null || !bgNik.equalsIgnoreCase(nik)) {
            ExampleModClient.msg("[" + nik + "] uchun fon savdosi ishlamayapti");
            return;
        }
        if (ExampleModClient.running) ExampleModClient.stop("buyruq bilan to'xtatildi");
        bgEnd = "to'xtatildi";
    }

    private static void bgFinish(String why) {
        if (bgActive) ExampleModClient.msg("[" + bgNik + "] fon auto trade o'chdi (" + why + ")");
        bgActive = false;
        bgStarted = false;
        bgHolder = null;
        ExampleModClient.bgRun = false;
        ExampleModClient.bg = false;
    }

    private static void bgTick(Minecraft mc) throws Exception {
        if (!bgActive) return;
        if (bgEnd != null) {
            bgFinish(bgEnd);
            return;
        }
        String cur = windowName(mc);
        if (cur != null && cur.equalsIgnoreCase(bgNik)) {
            if (ExampleModClient.running) ExampleModClient.stop("oynaga o'tdingiz");
            bgFinish("siz bu akkauntga o'tdingiz");
            return;
        }
        Object sess = sessionOf(bgNik);
        if (sess == null || !parked(sess)) {
            if (ExampleModClient.running) ExampleModClient.stop("akkaunt uzildi");
            bgFinish("akkaunt uzildi");
            return;
        }
        Method swap = null;
        for (Method m : Class.forName("dev.multiafk.a").getDeclaredMethods()) {
            Class<?>[] pt = m.getParameterTypes();
            if (Modifier.isStatic(m.getModifiers()) && pt.length == 2 && pt[1] == Runnable.class
                    && pt[0].getName().equals("dev.multiafk.i")) {
                swap = m;
                break;
            }
        }
        if (swap == null) {
            bgFinish("MultiAFK versiyasi mos emas");
            return;
        }
        swap.setAccessible(true);
        swap.invoke(null, bgHolder, (Runnable) () -> bgInside(mc));
        if (bgEnd != null) bgFinish(bgEnd);
    }

    /** MultiAFK'ning swap'i ichida chaqiriladi: mc.player/level/gameMode fon akkauntniki. */
    private static void bgInside(Minecraft mc) {
        LocalPlayer p = mc.player;
        if (p == null || mc.level == null || mc.gameMode == null) return;
        Entity prevCam = mc.getCameraEntity();
        mc.setCameraEntity(p);
        ExampleModClient.bg = true;
        try {
            if (!bgStarted) {
                bgStarted = true;
                ExampleModClient.start();
                if (!ExampleModClient.running) bgEnd = "boshlanmadi";
            } else if (!ExampleModClient.running) {
                bgEnd = "tugadi";
            } else {
                mc.gameRenderer.pick(1.0f);
                ExampleModClient.engineTick(mc);
            }
            p.tick();
            mc.gameMode.tick();
        } catch (Throwable e) {
            if (ExampleModClient.running) ExampleModClient.stop("xato");
            bgEnd = "xato: " + e;
        } finally {
            ExampleModClient.bg = false;
            mc.setCameraEntity(prevCam);
            KeyMapping.setAll();
        }
    }

    private static void finishReturn(Minecraft mc) {
        if (back != null) {
            String e = play(mc, back);
            if (e != null) ExampleModClient.msg(e);
            phase = 3;
        } else {
            phase = 0;
        }
        pt = 0;
    }

    private static void autoTick(Minecraft mc) {
        if (phase == 0) return;
        pt++;
        String cur = windowName(mc);
        if (phase == 1) {
            if (cur != null && cur.equalsIgnoreCase(target) && mc.player != null && mc.level != null && pt > 40) {
                if (abort) {
                    finishReturn(mc);
                    return;
                }
                ExampleModClient.start();
                if (ExampleModClient.running) {
                    phase = 2;
                    pt = 0;
                } else {
                    ExampleModClient.msg("[" + target + "] auto trade boshlanmadi");
                    finishReturn(mc);
                }
            } else if (pt > 1200) {
                ExampleModClient.msg("[" + target + "] ga o'tib bo'lmadi");
                phase = 0;
            }
        } else if (phase == 2) {
            if (!ExampleModClient.running) {
                ExampleModClient.msg("[" + target + "] auto trade o'chdi");
                finishReturn(mc);
            }
        } else if (phase == 3) {
            if ((cur != null && cur.equalsIgnoreCase(back)) || pt > 1200) phase = 0;
        }
    }

    // ---------- tugmalarni yashirish ----------
    private static void hideButtons(Screen s, int mx, int my) {
        try {
            for (AbstractWidget w : Screens.getButtons(s)) {
                String t = w.getMessage().getString();
                if (t.startsWith("MultiAFK") || t.equals("Go AFK (background)")) {
                    w.setAlpha(w.isMouseOver(mx, my) ? 1.0f : 0.0f);
                }
            }
        } catch (Throwable e) {
            // e'tiborsiz
        }
    }

    // ---------- "I" tugmasini bo'shatish ----------
    private static void tick(Minecraft mc) {
        try {
            autoTick(mc);
        } catch (Throwable e) {
            phase = 0;
        }
        try {
            bgTick(mc);
        } catch (Throwable e) {
            bgFinish("xato: " + e);
        }
        if (keyDone || mc.options == null) return;
        keyDone = true;
        try {
            for (KeyMapping k : mc.options.keyMappings) {
                if (k.getName().equals("key.multiafk.park") && k.saveString().equals("key.keyboard.i")) {
                    k.setKey(InputConstants.UNKNOWN);
                    KeyMapping.resetMapping();
                    mc.options.save();
                }
            }
        } catch (Throwable e) {
            // e'tiborsiz
        }
    }

    // ---------- bizning menyudan chaqiriladi ----------
    private static boolean missing() {
        if (!FabricLoader.getInstance().isModLoaded("multiafk")) {
            ExampleModClient.msg("MultiAFK yuklanmagan: jar ichida yo'q (eski jar ishlatilyapti yoki jar to'g'ri joylanmagan)");
            return true;
        }
        return false;
    }

    static void openManager(Screen parent) {
        Minecraft mc = Minecraft.getInstance();
        if (missing()) return;
        try {
            Class<?> c = Class.forName("dev.multiafk.a.c");
            for (Constructor<?> k : c.getDeclaredConstructors()) {
                Class<?>[] p = k.getParameterTypes();
                if (p.length == 1 && p[0] == Screen.class) {
                    k.setAccessible(true);
                    mc.setScreen((Screen) k.newInstance(parent));
                    return;
                }
            }
            ExampleModClient.msg("MultiAFK menejeri topilmadi (versiya mos emas)");
        } catch (ClassNotFoundException e) {
            ExampleModClient.msg("MultiAFK moduli o'rnatilmagan");
        } catch (Throwable e) {
            ExampleModClient.msg("MultiAFK ochilmadi: " + e);
        }
    }

    static void goAfk() {
        Minecraft mc = Minecraft.getInstance();
        if (missing()) return;
        try {
            Class<?> b = Class.forName("dev.multiafk.b");
            Method park = b.getDeclaredMethod("a", Minecraft.class, String.class);
            park.setAccessible(true);
            mc.setScreen(null);
            String r = (String) park.invoke(null, mc, null);
            if (r != null) {
                Method say = b.getDeclaredMethod("b", String.class);
                say.setAccessible(true);
                say.invoke(null, r);
                if (mc.level != null) mc.gui.setOverlayMessage(Component.literal("MultiAFK: " + r), false);
            }
        } catch (ClassNotFoundException e) {
            ExampleModClient.msg("MultiAFK moduli o'rnatilmagan");
        } catch (Throwable e) {
            ExampleModClient.msg("Go AFK ishlamadi: " + e);
        }
    }

    // ---------- Edit oynasida inventar ----------
    private static String accountName(Screen s) {
        try {
            for (Field f : s.getClass().getDeclaredFields()) {
                if (f.getType().getName().equals("dev.multiafk.d$a")) {
                    f.setAccessible(true);
                    Object acc = f.get(s);
                    if (acc == null) return null;
                    Field n = acc.getClass().getDeclaredField("a");
                    n.setAccessible(true);
                    Object v = n.get(acc);
                    return v instanceof String ? (String) v : null;
                }
            }
        } catch (Throwable e) {
            // e'tiborsiz
        }
        return null;
    }

    private static LocalPlayer playerOf(Minecraft mc, String name) {
        try {
            Class<?> bc = Class.forName("dev.multiafk.b");
            Object sess = null;
            for (Method m : bc.getDeclaredMethods()) {
                if (Modifier.isStatic(m.getModifiers()) && m.getParameterCount() == 1
                        && m.getParameterTypes()[0] == String.class
                        && m.getReturnType().getName().equals("dev.multiafk.e")) {
                    m.setAccessible(true);
                    sess = m.invoke(null, name);
                    break;
                }
            }
            if (sess != null) {
                for (Field f : sess.getClass().getDeclaredFields()) {
                    if (f.getType().getName().equals("dev.multiafk.i")) {
                        f.setAccessible(true);
                        Object holder = f.get(sess);
                        if (holder == null) continue;
                        for (Method m : holder.getClass().getDeclaredMethods()) {
                            if (m.getReturnType() == LocalPlayer.class && m.getParameterCount() == 0) {
                                m.setAccessible(true);
                                Object pl = m.invoke(holder);
                                if (pl instanceof LocalPlayer) return (LocalPlayer) pl;
                            }
                        }
                    }
                }
            }
        } catch (Throwable e) {
            // e'tiborsiz
        }
        if (mc.player != null && mc.getUser().getName().equalsIgnoreCase(name)) return mc.player;
        return null;
    }

    private static void slot(GuiGraphics g, Font f, ItemStack st, int x, int y) {
        g.fill(x, y, x + 17, y + 17, 0xFF555555);
        g.fill(x + 1, y + 1, x + 16, y + 16, 0xFF8B8B8B);
        if (!st.isEmpty()) {
            g.renderItem(st, x + 1, y + 1);
            g.renderItemDecorations(f, st, x + 1, y + 1);
        }
    }

    private static void drawEditInventory(Screen s, GuiGraphics g) {
        try {
            Minecraft mc = Minecraft.getInstance();
            String name = accountName(s);
            if (name == null) return;
            LocalPlayer p = playerOf(mc, name);
            if (p == null) return;
            Font f = mc.font;
            int x = 6;
            int y = s.height - 4 - (5 * 18 + 4);
            g.fill(x - 3, y - 14, x + 9 * 18 + 1, y + 5 * 18 + 6, 0x99000000);
            g.drawString(f, name + " inventari", x, y - 11, 0xFFFFFFFF);
            slot(g, f, p.getItemBySlot(EquipmentSlot.HEAD), x, y);
            slot(g, f, p.getItemBySlot(EquipmentSlot.CHEST), x + 18, y);
            slot(g, f, p.getItemBySlot(EquipmentSlot.LEGS), x + 36, y);
            slot(g, f, p.getItemBySlot(EquipmentSlot.FEET), x + 54, y);
            slot(g, f, p.getOffhandItem(), x + 90, y);
            for (int r = 0; r < 3; r++) {
                for (int c = 0; c < 9; c++) {
                    slot(g, f, p.getInventory().getItem(9 + r * 9 + c), x + c * 18, y + 18 + r * 18);
                }
            }
            for (int c = 0; c < 9; c++) {
                slot(g, f, p.getInventory().getItem(c), x + c * 18, y + 18 + 3 * 18 + 4);
            }
        } catch (Throwable e) {
            // e'tiborsiz
        }
    }
}
