package com.example.client;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.User;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;

import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Akkauntlar menejeri.
 * - Asosiy akkaunt (o'yin ochilganda kirilgan) ro'yxatning 1-o'rnida turadi va FAYLGA SAQLANMAYDI.
 * - Qo'shilgan akkauntlar (nik + parol) faylga saqlanadi.
 * - "Yoqish" bosilganda sessiya shu nikga almashadi, serverga qayta kiradi,
 *   server /register yoki /login so'rasa parol avtomatik yoziladi.
 * Eslatma: bir vaqtning o'zida faqat BITTA akkaunt o'yinda bo'la oladi.
 */
public class AltManager {

    static class Acc {
        String name;
        String pass = "";
        boolean main;
        boolean enabled = false;   // "Yoqish" bosilgan (saqlanmaydi)
        SecondBot bot;             // fonda ishlayotgan ikkinchi ulanish

        Acc(String name, boolean main) {
            this.name = name;
            this.main = main;
        }
    }

    static final List<Acc> SAVED = new ArrayList<>();
    static User mainUser;
    static Acc mainAcc;
    static ServerData lastServer;
    static final List<String> CHAT_LOG = new ArrayList<>();

    // avto /register /login
    static String autoPass = null;
    static int autoCool = 0, autoTries = 0;

    // almashtirish bosqichlari
    static final int SW_NONE = 0, SW_DISC = 1, SW_CONNECT = 2;
    static int sw = SW_NONE, swTicks = 0;
    static Acc swTarget = null;

    static int sel = 0, scroll = 0;
    static boolean showInv = false;   // tor ekranda inventar ko'rsatilsinmi
    static String nickText = "";     // nik yozish joyidagi matn (qayta chizilganda saqlanadi)
    static String addErr = "";
    static int chatOff = 0;           // chatni tepaga aylantirish (qator)

    // ---------- kirish ----------
    static void init() {
        Minecraft mc = Minecraft.getInstance();
        mainUser = mc.getUser();
        mainAcc = new Acc(mainUser.getName(), true);
        load();
        ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
            if (!overlay) onChat(message.getString());
        });
        ClientReceiveMessageEvents.CHAT.register((message, signed, sender, params, ts) -> {
            String t;
            try {
                t = params.decorate(message).getString();
            } catch (Throwable e) {
                t = (sender != null ? "<" + sender.name() + "> " : "") + message.getString();
            }
            onChat(t);
        });
        ClientTickEvents.END_CLIENT_TICK.register(AltManager::tick);
    }

    static List<Acc> all() {
        List<Acc> l = new ArrayList<>();
        l.add(mainAcc);
        l.addAll(SAVED);
        return l;
    }

    static boolean isActive(Minecraft mc, Acc a) {
        User u = mc.getUser();
        if (a.main) return u == mainUser;
        return u != mainUser && u.getName().equals(a.name);
    }

    // ---------- saqlash ----------
    static Path file() {
        return FabricLoader.getInstance().getConfigDir().resolve("autotrade_accounts.txt");
    }

    static void save() {
        StringBuilder sb = new StringBuilder();
        for (Acc a : SAVED) sb.append(a.name).append('\t').append(a.pass).append('\n');
        try {
            Files.writeString(file(), sb.toString(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            ExampleModClient.msg("Akkauntlarni saqlab bo'lmadi");
        }
    }

    static void load() {
        SAVED.clear();
        try {
            Path p = file();
            if (!Files.exists(p)) return;
            for (String line : Files.readAllLines(p, StandardCharsets.UTF_8)) {
                if (line.isBlank()) continue;
                String[] parts = line.split("\t", -1);
                Acc a = new Acc(parts[0].trim(), false);
                if (parts.length > 1) a.pass = parts[1];
                if (!a.name.isEmpty()) SAVED.add(a);
            }
        } catch (IOException e) {
            // e'tiborsiz
        }
    }

    // ---------- chat ----------
    static void onChat(String text) {
        synchronized (CHAT_LOG) {
            CHAT_LOG.add(text);
            while (CHAT_LOG.size() > 500) CHAT_LOG.remove(0);
        }
        autoLogin(text);
    }

    static void autoLogin(String text) {
        if (autoPass == null || autoCool > 0) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        String low = text.toLowerCase();
        if (low.contains("/login")) {
            mc.player.connection.sendCommand("login " + autoPass);
        } else {
            return;
        }
        autoCool = 40;
        autoTries++;
        if (autoTries >= 4) autoPass = null;
    }

    static void sendChat(String text) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || text.isEmpty()) return;
        if (text.startsWith("/")) mc.player.connection.sendCommand(text.substring(1));
        else mc.player.connection.sendChat(text);
    }

    // ---------- almashtirish ----------
    static void stopBot(Acc a) {
        if (a.bot != null) {
            a.bot.stop();
            a.bot = null;
        }
        a.enabled = false;
    }

    /** Fonda ikkinchi ulanish ochadi (asosiy akkaunt serverda turgan bo'lishi kerak). */
    static boolean startBot(Acc a) {
        Minecraft mc = Minecraft.getInstance();
        ServerData sd = mc.getCurrentServer();
        if (sd == null || mc.getConnection() == null) {
            addErr = "Avval asosiy akkaunt bilan serverga kiring";
            return false;
        }
        try {
            ServerAddress addr = ServerAddress.parseString(sd.ip);
            a.bot = new SecondBot(a.name, a.pass, addr.getHost(), addr.getPort(),
                    mc.getConnection().registryAccess());
            a.bot.start();
            addErr = "";
            return true;
        } catch (Throwable e) {
            addErr = "Bot ochilmadi: " + e.getMessage();
            return false;
        }
    }

    static void switchTo(Acc a) {
        Minecraft mc = Minecraft.getInstance();
        if (ExampleModClient.running) ExampleModClient.stop("akkaunt almashdi");
        stopBot(a);
        swTarget = a;
        autoPass = null;
        swTicks = 0;
        if (mc.getCurrentServer() != null) lastServer = mc.getCurrentServer();
        if (mc.level != null && mc.getConnection() != null) {
            mc.getConnection().getConnection().disconnect(Component.literal("Akkaunt almashtirilmoqda"));
            sw = SW_DISC;
        } else {
            sw = SW_CONNECT;
        }
        ExampleModClient.msg("Akkaunt: " + a.name + " ga o'tilmoqda...");
    }

    static int joinTicks = 0;

    static void tick(Minecraft mc) {
        if (autoCool > 0) autoCool--;
        // server /login so'ramasa ham, kirgandan ~5 soniya keyin bir marta /login yoziladi
        if (autoPass != null && autoTries == 0 && mc.player != null) {
            if (++joinTicks >= 100) {
                mc.player.connection.sendCommand("login " + autoPass);
                autoTries++;
                autoCool = 40;
                joinTicks = 0;
            }
        } else {
            joinTicks = 0;
        }
        if (mc.getCurrentServer() != null) lastServer = mc.getCurrentServer();
        if (sw == SW_DISC) {
            swTicks++;
            if ((mc.level == null && mc.getConnection() == null) || swTicks > 200) {
                sw = SW_CONNECT;
                swTicks = 0;
            }
        } else if (sw == SW_CONNECT) {
            swTicks++;
            if (swTicks < 5) return;
            sw = SW_NONE;
            doConnect(mc);
        }
    }

    static void doConnect(Minecraft mc) {
        Acc a = swTarget;
        if (a == null) return;
        User u = a.main ? mainUser : makeOffline(a.name);
        if (u == null || !setUser(mc, u)) {
            ExampleModClient.msg("Sessiyani almashtirib bo'lmadi");
            return;
        }
        synchronized (CHAT_LOG) {
            CHAT_LOG.clear();
        }
        autoTries = 0;
        autoCool = 0;
        autoPass = (a.main || a.pass.isEmpty()) ? null : a.pass;
        if (lastServer == null) {
            ExampleModClient.msg(a.name + " tayyor. Serverga o'zingiz kiring");
            return;
        }
        connect(mc, lastServer);
    }

    static User makeOffline(String name) {
        try {
            UUID id = UUID.nameUUIDFromBytes(("OfflinePlayer:" + name).getBytes(StandardCharsets.UTF_8));
            for (Constructor<?> c : User.class.getDeclaredConstructors()) {
                Class<?>[] p = c.getParameterTypes();
                Object[] args = new Object[p.length];
                int strs = 0;
                boolean ok = true;
                for (int i = 0; i < p.length; i++) {
                    if (p[i] == String.class) {
                        args[i] = (strs++ == 0) ? name : "0";
                    } else if (p[i] == UUID.class) {
                        args[i] = id;
                    } else if (p[i] == Optional.class) {
                        args[i] = Optional.empty();
                    } else if (p[i].isEnum()) {
                        Object[] cs = p[i].getEnumConstants();
                        Object pick = cs[0];
                        for (Object o : cs) {
                            if (o.toString().equalsIgnoreCase("MSA")) pick = o;
                        }
                        args[i] = pick;
                    } else {
                        ok = false;
                        break;
                    }
                }
                if (!ok) continue;
                c.setAccessible(true);
                return (User) c.newInstance(args);
            }
        } catch (Throwable e) {
            // pastda null qaytadi
        }
        return null;
    }

    static boolean setUser(Minecraft mc, User u) {
        try {
            for (Field f : Minecraft.class.getDeclaredFields()) {
                if (f.getType() == User.class && !Modifier.isStatic(f.getModifiers())) {
                    f.setAccessible(true);
                    f.set(mc, u);
                    return true;
                }
            }
        } catch (Throwable e) {
            // false qaytadi
        }
        return false;
    }

    static void connect(Minecraft mc, ServerData sd) {
        try {
            ServerAddress addr = ServerAddress.parseString(sd.ip);
            Screen parent = new JoinMultiplayerScreen(new TitleScreen());
            for (Method m : ConnectScreen.class.getDeclaredMethods()) {
                if (!Modifier.isStatic(m.getModifiers())) continue;
                Class<?>[] p = m.getParameterTypes();
                if (p.length >= 5 && p[0] == Screen.class && p[1] == Minecraft.class
                        && p[2] == ServerAddress.class && p[3] == ServerData.class && p[4] == boolean.class) {
                    Object[] args = new Object[p.length];
                    args[0] = parent;
                    args[1] = mc;
                    args[2] = addr;
                    args[3] = sd;
                    args[4] = false;
                    for (int i = 5; i < p.length; i++) {
                        if (p[i] == boolean.class) args[i] = false;
                    }
                    m.setAccessible(true);
                    m.invoke(null, args);
                    return;
                }
            }
        } catch (Throwable e) {
            // pastdagi xabar chiqadi
        }
        ExampleModClient.msg("Serverga ulab bo'lmadi, o'zingiz kiring");
    }

    // ---------- ekran ----------
    static class AccountsScreen extends Screen {
        private final Screen parent;
        private boolean passOpen = false;
        private EditBox nickBox, passBox, chatBox;
        private int infoY, invY, chatTop, chatX, chatW, listX, listW, x0, visible;
        private boolean wide;

        AccountsScreen(Screen parent) {
            super(Component.literal("Oyinchilar"));
            this.parent = parent;
        }

        private boolean lastOnline = false;

        @Override
        public void tick() {
            super.tick();
            List<Acc> l = all();
            if (sel < l.size()) {
                Acc c = l.get(sel);
                boolean on = c.bot != null && c.bot.online;
                if (on != lastOnline) {
                    lastOnline = on;
                    this.rebuildWidgets();
                }
            }
        }

        @Override
        public boolean isPauseScreen() {
            return false;
        }

        private void flowBtn(int[] pos, int maxX, String label, Runnable r) {
            int w = 62;
            if (pos[0] + w > maxX) {
                pos[0] = x0;
                pos[1] += 22;
            }
            this.addRenderableWidget(Button.builder(Component.literal(label), b -> r.run())
                    .bounds(pos[0], pos[1], w, 20).build());
            pos[0] += w + 4;
        }

        @Override
        protected void init() {
            Minecraft mc = Minecraft.getInstance();
            List<Acc> list = all();
            if (sel >= list.size()) sel = 0;
            if (sel < 0) sel = 0;
            Acc cur = list.get(sel);

            listX = 4;
            listW = Math.max(90, Math.min(130, this.width / 3));
            x0 = listX + listW + 8;
            int listTop = 28;
            int listBottom = this.height - 44;
            visible = Math.max(1, (listBottom - listTop) / 22);
            int maxScroll = Math.max(0, list.size() - visible);
            if (scroll > maxScroll) scroll = maxScroll;
            if (scroll < 0) scroll = 0;

            // orqaga (o'ng tepada)
            this.addRenderableWidget(Button.builder(Component.literal("Orqaga"), b -> {
                Minecraft.getInstance().setScreen(parent);
            }).bounds(this.width - 64, 4, 60, 18).build());

            // ro'yxat
            for (int r = 0; r < visible; r++) {
                int idx = scroll + r;
                if (idx >= list.size()) break;
                Acc a = list.get(idx);
                String label = (isActive(mc, a) ? "> " : "") + a.name + (a.main ? " *" : "");
                if (idx == sel) label = "[" + label + "]";
                final int fi = idx;
                this.addRenderableWidget(Button.builder(Component.literal(label), b -> {
                    sel = fi;
                    passOpen = false;
                    this.rebuildWidgets();
                }).bounds(listX, listTop + r * 22, listW - 22, 20).build());
            }
            if (list.size() > visible) {
                this.addRenderableWidget(Button.builder(Component.literal("^"), b -> {
                    if (scroll > 0) scroll--;
                    this.rebuildWidgets();
                }).bounds(listX + listW - 20, listTop, 20, 20).build());
                this.addRenderableWidget(Button.builder(Component.literal("v"), b -> {
                    if (scroll < maxScroll) scroll++;
                    this.rebuildWidgets();
                }).bounds(listX + listW - 20, listBottom - 20, 20, 20).build());
            }

            // chap pastda: nik yozish joyi doim turadi, "+" bosilganda akkaunt qo'shiladi
            nickBox = new EditBox(this.font, listX, this.height - 24, listW - 28, 20, Component.literal("nik"));
            nickBox.setHint(Component.literal("nik yozing"));
            nickBox.setMaxLength(16);
            nickBox.setValue(nickText);
            nickBox.setResponder(v -> nickText = v);
            this.addRenderableWidget(nickBox);
            this.addRenderableWidget(Button.builder(Component.literal("+"), b -> addNick())
                    .bounds(listX + listW - 26, this.height - 24, 24, 20).build());

            // o'ng panel: tugmalar
            int[] pos = {x0, 28};
            int maxX = this.width - 4;
            if (!cur.main) {
                flowBtn(pos, maxX, cur.enabled ? "O'chirish" : "Yoqish", () -> {
                    if (cur.enabled) {
                        stopBot(cur);
                        // shu akkaunt hozir o'yinda bo'lsa, asosiy akkauntga qaytiladi
                        if (isActive(Minecraft.getInstance(), cur)) switchTo(mainAcc);
                    } else if (isActive(Minecraft.getInstance(), cur)) {
                        cur.enabled = true;
                    } else if (startBot(cur)) {
                        cur.enabled = true;
                    }
                    this.rebuildWidgets();
                });
                flowBtn(pos, maxX, "Parol", () -> {
                    passOpen = !passOpen;
                    this.rebuildWidgets();
                });
                flowBtn(pos, maxX, "X", () -> {
                    SAVED.remove(cur);
                    save();
                    sel = 0;
                    passOpen = false;
                    this.rebuildWidgets();
                });
            }
            wide = this.width - x0 >= 330;
            if (!wide) {
                flowBtn(pos, maxX, showInv ? "Inventar: ON" : "Inventar: OFF", () -> {
                    showInv = !showInv;
                    this.rebuildWidgets();
                });
            }
            flowBtn(pos, maxX, "O'yinga o't", () -> {
                if (!isActive(Minecraft.getInstance(), cur)) {
                    if (!cur.main) cur.enabled = true;
                    switchTo(cur);
                }
                Minecraft.getInstance().setScreen(null);
            });

            int y = pos[1] + 26;
            if (passOpen && !cur.main) {
                passBox = new EditBox(this.font, x0, y, Math.max(60, this.width - x0 - 70), 20,
                        Component.literal("parol"));
                passBox.setHint(Component.literal("parol kiriting"));
                passBox.setMaxLength(40);
                passBox.setValue(cur.pass);
                this.addRenderableWidget(passBox);
                this.addRenderableWidget(Button.builder(Component.literal("Saqlash"), b -> {
                    String p = passBox.getValue().trim();
                    if (p.contains(" ") || p.contains("\t")) {
                        ExampleModClient.msg("Parolda bo'sh joy bo'lmasin");
                        return;
                    }
                    cur.pass = p;
                    save();
                    passOpen = false;
                    this.rebuildWidgets();
                }).bounds(passBox.getX() + passBox.getWidth() + 4, y, 62, 20).build());
                y += 24;
            } else {
                passBox = null;
            }
            infoY = y;
            invY = infoY + 24;
            if (wide) {
                chatX = x0 + 170;
                chatTop = invY;
            } else {
                chatX = x0;
                chatTop = showInv ? invY + 5 * 18 + 8 : invY;
            }
            chatW = this.width - chatX - 4;

            // chat yozish (faqat shu akkaunt o'yinda bo'lsa)
            if ((isActive(mc, cur) && mc.player != null) || (cur.bot != null && cur.bot.online)) {
                chatBox = new EditBox(this.font, x0, this.height - 24, Math.max(60, this.width - x0 - 70), 20,
                        Component.literal("chat"));
                chatBox.setHint(Component.literal("chatga yozing"));
                chatBox.setMaxLength(256);
                this.addRenderableWidget(chatBox);
                this.addRenderableWidget(Button.builder(Component.literal("Yubor"), b -> {
                    String t = chatBox.getValue();
                    if (cur.bot != null) cur.bot.sendChatText(t.trim());
                    else sendChat(t.trim());
                    chatBox.setValue("");
                }).bounds(chatBox.getX() + chatBox.getWidth() + 4, this.height - 24, 62, 20).build());
            } else {
                chatBox = null;
            }
        }

        private void addNick() {
            String n = nickBox == null ? nickText.trim() : nickBox.getValue().trim();
            if (!n.matches("[A-Za-z0-9_]{3,16}")) {
                addErr = "Nik: 3-16 harf/raqam/_ bo'lsin";
                return;
            }
            for (Acc a : all()) {
                if (a.name.equalsIgnoreCase(n)) {
                    addErr = "Bu nik allaqachon bor";
                    return;
                }
            }
            SAVED.add(new Acc(n, false));
            save();
            nickText = "";
            addErr = "";
            sel = SAVED.size();
            scroll = Math.max(0, all().size() - visible);
            this.rebuildWidgets();
        }

        @Override
        public boolean mouseScrolled(double mx, double my, double sx, double sy) {
            if (mx < listX + listW) {
                int maxScroll = Math.max(0, all().size() - visible);
                int ns = scroll - (int) Math.signum(sy);
                ns = Math.max(0, Math.min(maxScroll, ns));
                if (ns != scroll) {
                    scroll = ns;
                    this.rebuildWidgets();
                }
                return true;
            }
            if (mx >= x0) {
                chatOff = Math.max(0, chatOff + (int) Math.signum(sy) * 3);
                return true;
            }
            return super.mouseScrolled(mx, my, sx, sy);
        }

        private String trim(String s, int w) {
            while (s.length() > 3 && this.font.width(s) > w) s = s.substring(0, s.length() - 1);
            return s;
        }

        @Override
        public void render(GuiGraphics g, int mx, int my, float pt) {
            super.render(g, mx, my, pt);
            Minecraft mc = Minecraft.getInstance();
            Font f = this.font;
            g.drawString(f, "Oyinchilar", 4, 10, 0xFFFFFFFF);
            if (!addErr.isEmpty()) {
                g.drawString(f, trim(addErr, listW + 20), listX, this.height - 38, 0xFFFF5555);
            }

            List<Acc> list = all();
            if (sel >= list.size()) return;
            Acc cur = list.get(sel);
            boolean active = isActive(mc, cur);
            String st = cur.bot != null ? "bot: " + cur.bot.status : active ? "hozir o'yinda" : (cur.main ? "o'yinda emas" : (cur.enabled ? "yoqilgan, kirishga tayyor" : "o'chiq"));
            String pw = cur.main ? "asosiy akkaunt" : (cur.pass.isEmpty() ? "parol yo'q" : "parol bor");
            g.drawString(f, trim("Nik: " + cur.name + "  |  " + st + "  |  " + pw, this.width - x0 - 4),
                    x0, infoY + 2, 0xFFFFFFFF);
            if (sw != SW_NONE) {
                g.drawString(f, "Almashtirilmoqda...", x0, infoY + 13, 0xFFFFFF55);
            }

            SecondBot bt = cur.bot;
            if (bt != null || (active && mc.player != null)) {
                if (wide || showInv) {
                    if (bt != null) drawBotInv(g, f, bt, x0, invY);
                    else drawInv(g, f, mc.player, x0, invY);
                }
                int bottom = this.height - 36;
                int n = Math.max(0, (bottom - chatTop) / 10);
                g.fill(chatX - 2, chatTop - 2, chatX + chatW + 2, bottom + 2, 0x88000000);
                List<FormattedCharSequence> lines = new ArrayList<>();
                List<String> src = bt != null ? bt.chat : CHAT_LOG;
                synchronized (src) {
                    int start = Math.max(0, src.size() - 150);
                    for (int i = start; i < src.size(); i++) {
                        lines.addAll(f.split(Component.literal(src.get(i)), Math.max(40, chatW)));
                    }
                }
                int maxOff = Math.max(0, lines.size() - n);
                if (chatOff > maxOff) chatOff = maxOff;
                int to = lines.size() - chatOff;
                int from = Math.max(0, to - n);
                int yy = chatTop;
                for (int i = from; i < to; i++) {
                    g.drawString(f, lines.get(i), chatX, yy, 0xFFFFFFFF);
                    yy += 10;
                }
                if (chatOff > 0) {
                    g.drawString(f, "^ eski xabarlar (g'ildirak bilan pastga)", chatX, bottom + 4, 0xFFFFFF55);
                }
            } else {
                g.drawString(f, "Inventar va chat uchun bu akkauntni yoqing", x0, invY + 4, 0xFFAAAAAA);
            }
        }

        private void slot(GuiGraphics g, Font f, ItemStack st, int x, int y) {
            g.fill(x, y, x + 17, y + 17, 0xFF555555);
            g.fill(x + 1, y + 1, x + 16, y + 16, 0xFF8B8B8B);
            if (!st.isEmpty()) {
                g.renderItem(st, x + 1, y + 1);
                g.renderItemDecorations(f, st, x + 1, y + 1);
            }
        }

        private void drawBotInv(GuiGraphics g, Font f, SecondBot b, int x, int y) {
            slot(g, f, b.inv[5], x, y);
            slot(g, f, b.inv[6], x + 18, y);
            slot(g, f, b.inv[7], x + 36, y);
            slot(g, f, b.inv[8], x + 54, y);
            slot(g, f, b.inv[45], x + 90, y);
            for (int r = 0; r < 3; r++) {
                for (int c = 0; c < 9; c++) {
                    slot(g, f, b.inv[9 + r * 9 + c], x + c * 18, y + 18 + r * 18);
                }
            }
            for (int c = 0; c < 9; c++) {
                slot(g, f, b.inv[36 + c], x + c * 18, y + 18 + 3 * 18 + 4);
            }
        }

        private void drawInv(GuiGraphics g, Font f, LocalPlayer p, int x, int y) {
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
        }
    }
}
