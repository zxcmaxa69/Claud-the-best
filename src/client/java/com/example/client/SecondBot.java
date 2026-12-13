package com.example.client;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import net.minecraft.SharedConstants;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.ProtocolInfo;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MessageSignature;
import net.minecraft.network.chat.SignedMessageBody;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ClientboundDisconnectPacket;
import net.minecraft.network.protocol.common.ClientboundKeepAlivePacket;
import net.minecraft.network.protocol.common.ClientboundPingPacket;
import net.minecraft.network.protocol.common.ClientboundResourcePackPushPacket;
import net.minecraft.network.protocol.common.ServerboundKeepAlivePacket;
import net.minecraft.network.protocol.common.ServerboundPongPacket;
import net.minecraft.network.protocol.common.ServerboundResourcePackPacket;
import net.minecraft.network.protocol.configuration.ClientboundFinishConfigurationPacket;
import net.minecraft.network.protocol.configuration.ClientboundSelectKnownPacks;
import net.minecraft.network.protocol.configuration.ConfigurationProtocols;
import net.minecraft.network.protocol.configuration.ServerboundFinishConfigurationPacket;
import net.minecraft.network.protocol.configuration.ServerboundSelectKnownPacks;
import net.minecraft.network.protocol.game.ClientboundContainerSetContentPacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;
import net.minecraft.network.protocol.game.ClientboundDisguisedChatPacket;
import net.minecraft.network.protocol.game.ClientboundLoginPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerChatPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.ClientboundSetPlayerInventoryPacket;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.network.protocol.game.GameProtocols;
import net.minecraft.network.protocol.game.ServerboundAcceptTeleportationPacket;
import net.minecraft.network.protocol.game.ServerboundChatCommandPacket;
import net.minecraft.network.protocol.game.ServerboundChatPacket;
import net.minecraft.network.protocol.handshake.ClientIntent;
import net.minecraft.network.protocol.handshake.ClientIntentionPacket;
import net.minecraft.network.protocol.handshake.HandshakeProtocols;
import net.minecraft.network.protocol.login.ClientboundHelloPacket;
import net.minecraft.network.protocol.login.ClientboundLoginCompressionPacket;
import net.minecraft.network.protocol.login.ClientboundLoginDisconnectPacket;
import net.minecraft.network.protocol.login.ClientboundLoginFinishedPacket;
import net.minecraft.network.protocol.login.LoginProtocols;
import net.minecraft.network.protocol.login.ServerboundHelloPacket;
import net.minecraft.network.protocol.login.ServerboundLoginAcknowledgedPacket;
import net.minecraft.world.item.ItemStack;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

/**
 * Asosiy o'yindan MUSTAQIL ikkinchi ulanish (offline-mode serverlar uchun).
 * Minecraft'ning o'z paket kodeklaridan foydalanadi, lekin o'yin holatiga tegmaydi.
 * Cheklov: asosiy akkaunt shu serverda turgan bo'lishi kerak (registry ma'lumoti undan olinadi).
 */
public class SecondBot implements Runnable {

    final String name, pass, host;
    final int port;
    final RegistryAccess access;

    volatile String status = "ulanmoqda...";
    volatile boolean online = false, stopped = false;
    final List<String> chat = new ArrayList<>();
    final ItemStack[] inv = new ItemStack[46];

    private Socket sock;
    private InputStream is;
    private OutputStream os;
    private int threshold = -1;
    private ProtocolInfo<?> in, out;
    private int phase = 0; // 0 login, 1 config, 2 play
    private long lastRx = System.currentTimeMillis();
    private long loginAt = 0;
    private int loginTries = 0;
    private long loginCool = 0;

    SecondBot(String name, String pass, String host, int port, RegistryAccess access) {
        this.name = name;
        this.pass = pass == null ? "" : pass;
        this.host = host;
        this.port = port;
        this.access = access;
        for (int i = 0; i < inv.length; i++) inv[i] = ItemStack.EMPTY;
    }

    void start() {
        Thread t = new Thread(this, "AltBot-" + name);
        t.setDaemon(true);
        t.start();
    }

    void stop() {
        stopped = true;
        online = false;
        try {
            if (sock != null) sock.close();
        } catch (IOException e) {
            // e'tiborsiz
        }
    }

    void log(String s) {
        synchronized (chat) {
            chat.add(s);
            while (chat.size() > 500) chat.remove(0);
        }
    }

    // ---------- yuborish ----------
    void sendChatText(String text) {
        if (!online || text == null || text.isEmpty()) return;
        try {
            if (text.startsWith("/")) {
                send(new ServerboundChatCommandPacket(text.substring(1)));
            } else {
                send((Packet<?>) build(ServerboundChatPacket.class, text, 0));
            }
        } catch (Throwable e) {
            log("[xato] yuborib bo'lmadi: " + e);
        }
    }

    // ---------- asosiy sikl ----------
    @Override
    public void run() {
        try {
            sock = new Socket();
            sock.connect(new InetSocketAddress(host, port), 8000);
            is = new BufferedInputStream(sock.getInputStream());
            os = sock.getOutputStream();

            out = HandshakeProtocols.SERVERBOUND;
            send(new ClientIntentionPacket(SharedConstants.getProtocolVersion(), host, port, ClientIntent.LOGIN));
            in = LoginProtocols.CLIENTBOUND;
            out = LoginProtocols.SERVERBOUND;
            UUID id = UUID.nameUUIDFromBytes(("OfflinePlayer:" + name).getBytes(StandardCharsets.UTF_8));
            send(new ServerboundHelloPacket(name, id));
            status = "login...";

            while (!stopped) {
                byte[] data = readFrame();
                long now = System.currentTimeMillis();
                if (data == null) {
                    if (now - lastRx > 90000) throw new IOException("javob yo'q");
                    tickWork(now);
                    continue;
                }
                lastRx = now;
                Packet<?> p;
                try {
                    ByteBuf buf = Unpooled.wrappedBuffer(data);
                    p = (Packet<?>) ((StreamCodec) in.codec()).decode(buf);
                } catch (Throwable e) {
                    continue; // tushunilmagan paket, o'tkazib yuboriladi
                }
                try {
                    handle(p);
                } catch (Throwable e) {
                    log("[xato] " + e);
                }
                tickWork(now);
            }
        } catch (Throwable e) {
            if (!stopped) status = "uzildi: " + e.getMessage();
        } finally {
            online = false;
            try {
                if (sock != null) sock.close();
            } catch (IOException e) {
                // e'tiborsiz
            }
            if (stopped && (status.equals("o'yinda") || status.startsWith("kir") || status.startsWith("sozl")
                    || status.startsWith("login") || status.startsWith("ulan"))) {
                status = "o'chirilgan";
            }
        }
    }

    private void tickWork(long now) {
        // server /login so'ramasa, kirgandan 4 soniya keyin bir marta /login yoziladi
        if (online && !pass.isEmpty() && loginTries == 0 && loginAt > 0 && now - loginAt > 4000) {
            doLogin(now);
        }
    }

    private void doLogin(long now) {
        if (pass.isEmpty() || loginTries >= 4 || now < loginCool) return;
        loginTries++;
        loginCool = now + 2000;
        send(new ServerboundChatCommandPacket("login " + pass));
    }

    // ---------- paket ishlovi ----------
    @SuppressWarnings({"rawtypes", "unchecked"})
    private void handle(Packet<?> p) throws Exception {
        if (p instanceof ClientboundLoginCompressionPacket c) {
            threshold = c.getCompressionThreshold();
        } else if (p instanceof ClientboundHelloPacket) {
            status = "server online-mode, ulanib bo'lmaydi";
            stop();
        } else if (p instanceof ClientboundLoginDisconnectPacket) {
            status = "rad etildi: " + textOf(p);
            stop();
        } else if (p instanceof ClientboundLoginFinishedPacket) {
            send(ServerboundLoginAcknowledgedPacket.INSTANCE);
            in = ConfigurationProtocols.CLIENTBOUND;
            out = ConfigurationProtocols.SERVERBOUND;
            phase = 1;
            status = "sozlash...";
        } else if (p instanceof ClientboundKeepAlivePacket) {
            send(new ServerboundKeepAlivePacket(longIn(p)));
        } else if (p instanceof ClientboundPingPacket) {
            send(new ServerboundPongPacket(intIn(p, 0)));
        } else if (p instanceof ClientboundDisconnectPacket) {
            status = "serverdan chiqarildi: " + textOf(p);
            stop();
        } else if (p instanceof ClientboundSelectKnownPacks) {
            send(new ServerboundSelectKnownPacks(new ArrayList<>()));
        } else if (p instanceof ClientboundResourcePackPushPacket) {
            UUID rid = (UUID) fld(p, UUID.class, 0);
            send(new ServerboundResourcePackPacket(rid, ServerboundResourcePackPacket.Action.ACCEPTED));
            send(new ServerboundResourcePackPacket(rid, ServerboundResourcePackPacket.Action.SUCCESSFULLY_LOADED));
        } else if (p instanceof ClientboundFinishConfigurationPacket) {
            send(ServerboundFinishConfigurationPacket.INSTANCE);
            Function<ByteBuf, RegistryFriendlyByteBuf> dec = RegistryFriendlyByteBuf.decorator(access);
            in = (ProtocolInfo<?>) bindTemplate(GameProtocols.CLIENTBOUND_TEMPLATE, dec);
            out = (ProtocolInfo<?>) bindTemplate(GameProtocols.SERVERBOUND_TEMPLATE, dec);
            phase = 2;
            status = "kirilmoqda...";
        } else if (p instanceof ClientboundLoginPacket) {
            online = true;
            status = "o'yinda";
            loginAt = System.currentTimeMillis();
            log("[bot] " + name + " serverga kirdi");
        } else if (p instanceof ClientboundPlayerPositionPacket) {
            send(new ServerboundAcceptTeleportationPacket(intIn(p, 0)));
        } else if (p instanceof ClientboundSystemChatPacket) {
            Object ov = fldPrim(p, boolean.class, 0);
            if (ov instanceof Boolean && (Boolean) ov) return; // actionbar
            addChat(textOf(p));
        } else if (p instanceof ClientboundPlayerChatPacket) {
            String who = boundName(fldByTypeName(p, "Bound"));
            Component un = (Component) fld(p, Component.class, 0);
            String msg;
            if (un != null) {
                msg = un.getString();
            } else {
                Object body = fld(p, SignedMessageBody.Packed.class, 0);
                msg = body == null ? "" : String.valueOf(fld(body, String.class, 0));
            }
            addChat("<" + who + "> " + msg);
        } else if (p instanceof ClientboundDisguisedChatPacket) {
            String who = boundName(fldByTypeName(p, "Bound"));
            addChat("<" + who + "> " + textOf(p));
        } else if (p instanceof ClientboundContainerSetContentPacket) {
            if (intIn(p, 0) == 0) {
                Object li = fld(p, List.class, 0);
                if (li instanceof List<?> l) {
                    for (int i = 0; i < l.size() && i < inv.length; i++) {
                        inv[i] = (ItemStack) l.get(i);
                    }
                }
            }
        } else if (p instanceof ClientboundContainerSetSlotPacket) {
            int cid = intIn(p, 0);
            int slot = intIn(p, 2);
            ItemStack st = (ItemStack) fld(p, ItemStack.class, 0);
            if (st == null) st = ItemStack.EMPTY;
            if (cid == 0 && slot >= 0 && slot < inv.length) inv[slot] = st;
            else if (cid == -2) setPlayerSlot(slot, st);
        } else if (p instanceof ClientboundSetPlayerInventoryPacket) {
            ItemStack st = (ItemStack) fld(p, ItemStack.class, 0);
            if (st == null) st = ItemStack.EMPTY;
            setPlayerSlot(intIn(p, 0), st);
        }
    }

    private void setPlayerSlot(int s, ItemStack st) {
        int idx = -1;
        if (s >= 0 && s <= 8) idx = 36 + s;
        else if (s >= 9 && s <= 35) idx = s;
        else if (s >= 36 && s <= 39) idx = 8 - (s - 36);
        else if (s == 40) idx = 45;
        if (idx >= 0 && idx < inv.length) inv[idx] = st;
    }

    private void addChat(String text) {
        log(text);
        if (text.toLowerCase().contains("/login")) {
            doLogin(System.currentTimeMillis());
        }
    }

    private String boundName(Object bn) {
        if (bn == null) return "?";
        Object c = fld(bn, Component.class, 0);
        return c instanceof Component ? ((Component) c).getString() : "?";
    }

    private String textOf(Object p) {
        Object c = fld(p, Component.class, 0);
        return c instanceof Component ? ((Component) c).getString() : "";
    }

    // ---------- reflection yordamchilari (nomga emas, turga qarab) ----------
    static Object fld(Object o, Class<?> type, int nth) {
        int k = 0;
        for (Field f : o.getClass().getDeclaredFields()) {
            if (Modifier.isStatic(f.getModifiers())) continue;
            if (type.isAssignableFrom(f.getType())) {
                if (k++ == nth) {
                    try {
                        f.setAccessible(true);
                        return f.get(o);
                    } catch (Throwable e) {
                        return null;
                    }
                }
            }
        }
        return null;
    }

    /** Turi nomida "Bound" bor birinchi maydon (ChatType.Bound / BoundNetwork). */
    static Object fldByTypeName(Object o, String part) {
        for (Field f : o.getClass().getDeclaredFields()) {
            if (Modifier.isStatic(f.getModifiers())) continue;
            if (f.getType().getName().contains(part)) {
                try {
                    f.setAccessible(true);
                    return f.get(o);
                } catch (Throwable e) {
                    return null;
                }
            }
        }
        return null;
    }

    /** bind(decorator[, context]) ni versiyadan qat'i nazar chaqiradi. */
    static Object bindTemplate(Object template, Function<ByteBuf, RegistryFriendlyByteBuf> dec) throws Exception {
        for (Method m : template.getClass().getDeclaredMethods()) {
            Class<?>[] pt = m.getParameterTypes();
            if (Modifier.isStatic(m.getModifiers()) || pt.length == 0 || pt[0] != Function.class) continue;
            m.setAccessible(true);
            if (pt.length == 1) return m.invoke(template, dec);
            if (pt.length == 2) {
                Object ctx = null;
                if (pt[1].isInterface()) {
                    ctx = Proxy.newProxyInstance(pt[1].getClassLoader(), new Class<?>[]{pt[1]},
                            (pr, me, a) -> me.getReturnType() == boolean.class ? Boolean.FALSE : null);
                }
                return m.invoke(template, dec, ctx);
            }
        }
        throw new IllegalStateException("bind topilmadi");
    }

    static Object fldPrim(Object o, Class<?> prim, int nth) {
        int k = 0;
        for (Field f : o.getClass().getDeclaredFields()) {
            if (Modifier.isStatic(f.getModifiers())) continue;
            if (f.getType() == prim) {
                if (k++ == nth) {
                    try {
                        f.setAccessible(true);
                        return f.get(o);
                    } catch (Throwable e) {
                        return null;
                    }
                }
            }
        }
        return null;
    }

    static int intIn(Object o, int nth) {
        Object v = fldPrim(o, int.class, nth);
        return v instanceof Integer ? (Integer) v : 0;
    }

    static long longIn(Object o) {
        Object v = fldPrim(o, long.class, 0);
        return v instanceof Long ? (Long) v : 0L;
    }

    static Object build(Class<?> c, String text, int depth) throws Exception {
        if (depth > 3) throw new IllegalStateException("chuqur");
        for (Constructor<?> k : c.getDeclaredConstructors()) {
            Class<?>[] pt = k.getParameterTypes();
            Object[] a = new Object[pt.length];
            boolean ok = true;
            for (int i = 0; i < pt.length; i++) {
                Class<?> t = pt[i];
                if (t == String.class) a[i] = text;
                else if (t == Instant.class) a[i] = Instant.now();
                else if (t == long.class) a[i] = 0L;
                else if (t == int.class) a[i] = 0;
                else if (t == byte.class) a[i] = (byte) 0;
                else if (t == boolean.class) a[i] = false;
                else if (t == BitSet.class) a[i] = new BitSet();
                else if (t == MessageSignature.class) a[i] = null;
                else if (t.isPrimitive() || t.isInterface() || t.getName().contains("ByteBuf")) {
                    ok = false;
                    break;
                } else {
                    try {
                        a[i] = build(t, text, depth + 1);
                    } catch (Throwable e) {
                        ok = false;
                        break;
                    }
                }
            }
            if (ok) {
                k.setAccessible(true);
                return k.newInstance(a);
            }
        }
        throw new IllegalStateException("konstruktor topilmadi: " + c.getName());
    }

    // ---------- tarmoq (kadrlar) ----------
    private static void writeVarInt(ByteArrayOutputStream o, int v) {
        while ((v & ~0x7F) != 0) {
            o.write((v & 0x7F) | 0x80);
            v >>>= 7;
        }
        o.write(v);
    }

    private static int readVarInt(InputStream s, int first) throws IOException {
        int v = 0, sh = 0, b = first;
        while (true) {
            v |= (b & 0x7F) << sh;
            if ((b & 0x80) == 0) return v;
            sh += 7;
            if (sh > 35) throw new IOException("varint katta");
            b = s.read();
            if (b < 0) throw new EOFException();
        }
    }

    /** null = hozircha ma'lumot yo'q (timeout). */
    private byte[] readFrame() throws IOException {
        sock.setSoTimeout(1000);
        int b;
        try {
            b = is.read();
        } catch (SocketTimeoutException e) {
            return null;
        }
        if (b < 0) throw new EOFException("server uzdi");
        sock.setSoTimeout(30000);
        int len = readVarInt(is, b);
        byte[] data = is.readNBytes(len);
        if (data.length < len) throw new EOFException();
        if (threshold >= 0) {
            ByteArrayInputStream bi = new ByteArrayInputStream(data);
            int first = bi.read();
            int dl = readVarInt(bi, first);
            byte[] rest = bi.readAllBytes();
            if (dl == 0) return rest;
            Inflater inf = new Inflater();
            try {
                inf.setInput(rest);
                byte[] outb = new byte[dl];
                int n = 0;
                while (n < dl && !inf.finished()) {
                    int r = inf.inflate(outb, n, dl - n);
                    if (r == 0 && (inf.needsInput() || inf.needsDictionary())) break;
                    n += r;
                }
                return outb;
            } catch (Exception e) {
                throw new IOException("inflate: " + e.getMessage());
            } finally {
                inf.end();
            }
        }
        return data;
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private synchronized void send(Packet<?> p) {
        if (os == null) return;
        ByteBuf buf = Unpooled.buffer();
        byte[] raw;
        try {
            ((StreamCodec) out.codec()).encode(buf, p);
            raw = new byte[buf.readableBytes()];
            buf.readBytes(raw);
        } finally {
            buf.release();
        }
        try {
            ByteArrayOutputStream body = new ByteArrayOutputStream();
            if (threshold >= 0) {
                if (raw.length >= threshold) {
                    writeVarInt(body, raw.length);
                    Deflater d = new Deflater();
                    d.setInput(raw);
                    d.finish();
                    byte[] tmp = new byte[8192];
                    while (!d.finished()) {
                        int n = d.deflate(tmp);
                        body.write(tmp, 0, n);
                    }
                    d.end();
                } else {
                    writeVarInt(body, 0);
                    body.write(raw);
                }
            } else {
                body.write(raw);
            }
            ByteArrayOutputStream frame = new ByteArrayOutputStream();
            writeVarInt(frame, body.size());
            frame.write(body.toByteArray());
            os.write(frame.toByteArray());
            os.flush();
        } catch (IOException e) {
            stop();
            status = "uzildi: " + e.getMessage();
        }
    }
}
