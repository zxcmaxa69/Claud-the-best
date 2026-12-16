package com.example.client;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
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
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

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

    static void init() {
        ScreenEvents.AFTER_INIT.register((client, screen, w, h) -> {
            if (screen instanceof TitleScreen || screen instanceof JoinMultiplayerScreen
                    || screen instanceof PauseScreen) {
                ScreenEvents.beforeRender(screen).register((s, g, mx, my, dt) -> hideButtons(s, mx, my));
            } else if (screen.getClass().getName().equals("dev.multiafk.a.a")) {
                ScreenEvents.afterRender(screen).register((s, g, mx, my, dt) -> drawEditInventory(s, g));
            }
        });
        ClientTickEvents.END_CLIENT_TICK.register(MultiAfkBridge::tick);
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
    static void openManager(Screen parent) {
        Minecraft mc = Minecraft.getInstance();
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
