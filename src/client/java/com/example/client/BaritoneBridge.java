package com.example.client;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;

import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;

/**
 * Baritone (alohida mod) bilan ko'prik. Reflection ishlatiladi, shuning uchun Baritone
 * o'rnatilmagan bo'lsa ham mod buzilmaydi.
 *   #<buyruq>   ->  /maxazxc <buyruq>
 *   #? (help)   ->  /maxahelp
 * Eski "#" chat boshqaruvi o'chiriladi.
 */
public class BaritoneBridge {

    private static int ticks = 0;

    static void init() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> {
            dispatcher.register(ClientCommandManager.literal("maxazxc")
                    .executes(c -> {
                        run("help");
                        return 1;
                    })
                    .then(ClientCommandManager.argument("buyruq", StringArgumentType.greedyString())
                            .suggests((ctx, builder) -> suggest(builder))
                            .executes(c -> {
                                run(StringArgumentType.getString(c, "buyruq"));
                                return 1;
                            })));
            dispatcher.register(ClientCommandManager.literal("maxahelp")
                    .executes(c -> {
                        run("help");
                        return 1;
                    }));
        });
        ClientTickEvents.END_CLIENT_TICK.register(BaritoneBridge::tick);
    }

    // ---------- sozlamalar ----------
    private static void tick(Minecraft mc) {
        ticks++;
        if (ticks == 1 || ticks % 200 == 0) applySettings();
    }

    private static void applySettings() {
        if (!FabricLoader.getInstance().isModLoaded("baritone")) return;
        try {
            Object s = Class.forName("baritone.api.BaritoneAPI").getMethod("getSettings").invoke(null);
            setVal(s, "prefixControl", Boolean.FALSE);  // "#" bilan boshqarish o'chadi
            setVal(s, "chatControl", Boolean.FALSE);    // oddiy chat so'zlari buyruq bo'lmaydi
            setVal(s, "prefix", "/maxazxc ");           // Baritone matnlarida shu ko'rinadi
        } catch (Throwable e) {
            // e'tiborsiz
        }
    }

    private static void setVal(Object settings, String field, Object value) throws Exception {
        Object st = settings.getClass().getField(field).get(settings);
        st.getClass().getField("value").set(st, value);
    }

    // ---------- Baritone'ga uzatish ----------
    private static Object commandManager() throws Exception {
        Object provider = Class.forName("baritone.api.BaritoneAPI").getMethod("getProvider").invoke(null);
        Object bar = Class.forName("baritone.api.IBaritoneProvider").getMethod("getPrimaryBaritone").invoke(provider);
        return Class.forName("baritone.api.IBaritone").getMethod("getCommandManager").invoke(bar);
    }

    static void run(String cmd) {
        if (!FabricLoader.getInstance().isModLoaded("baritone")) {
            ExampleModClient.msg("Baritone yuklanmagan (jar ichida yo'q yoki eski jar)");
            return;
        }
        try {
            applySettings();
            Object cm = commandManager();
            Object ok = Class.forName("baritone.api.command.manager.ICommandManager")
                    .getMethod("execute", String.class).invoke(cm, cmd);
            if (ok instanceof Boolean && !((Boolean) ok) && !cmd.trim().isEmpty()) {
                ExampleModClient.msg("Buyruq topilmadi. /maxahelp ni yozing");
            }
        } catch (Throwable e) {
            ExampleModClient.msg("Baritone xatosi: " + e);
        }
    }

    @SuppressWarnings("unchecked")
    private static CompletableFuture<Suggestions> suggest(SuggestionsBuilder builder) {
        try {
            if (FabricLoader.getInstance().isModLoaded("baritone")) {
                String remaining = builder.getRemaining();
                Object cm = commandManager();
                Object res = Class.forName("baritone.api.command.manager.ICommandManager")
                        .getMethod("tabComplete", String.class).invoke(cm, remaining);
                if (res instanceof Stream) {
                    int idx = remaining.lastIndexOf(' ') + 1;
                    SuggestionsBuilder sb = builder.createOffset(builder.getStart() + idx);
                    ((Stream<String>) res).forEach(sb::suggest);
                    return sb.buildFuture();
                }
            }
        } catch (Throwable e) {
            // e'tiborsiz
        }
        return builder.buildFuture();
    }
}
