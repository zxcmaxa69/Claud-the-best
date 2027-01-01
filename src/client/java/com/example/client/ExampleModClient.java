package com.example.client;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.Identifier;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.Block;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.MerchantScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ServerboundSelectTradePacket;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.MerchantMenu;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.trading.MerchantOffer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.glfw.GLFW;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class ExampleModClient implements ClientModInitializer {

    // 0 = block maydalovchi, 1 = crystal qiluvchi, 2 = comprest qiluvchi
    static final int N = 3;
    static double[][] STATIONS = new double[N][3];
    static double[] ECH = new double[3]; // enderchest yonidagi joy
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

    static final int BLOCK_BUDGET = 64;      // villager 1 da bir borishda maydalanadigan block soni
    static final int RESERVE_SLOTS = 2;      // inventarda doim bo'sh qoladigan slot soni
    static final int TAKE_BLOCK_STACKS = 2;  // omborxonadan bir marta olinadigan block stak soni
    static final int TAKE_SHULKERS = 3;      // omborxonadan bir marta olinadigan shulker soni

    static KeyMapping toggleKey, menuKey;
    static boolean running = false;

    static final int IDLE = 0, WALK = 1, OPEN = 2, TRADE = 3, HELP = 4, STORAGE = 5, ST_JUNK = 6, ST_INV = 8;
    static int state = IDLE, station = 0, curLoc = -1, destId = 0, arriveState = OPEN, walkKey = 0, t = 0;
    static int sigBefore = 0;
    static double[] curTarget = new double[3];

    // ombor bosqichlari
    static final int SS_CMD = 0, SS_WAIT_TEAM = 1, SS_TAKE = 2, SS_OPEN_EC = 3, SS_FIND_SH = 4,
            SS_EQUIP = 5, SS_SH_WAIT = 6, SS_SH_TAKE = 7, SS_UNEQUIP = 8, SS_REOPEN = 9,
            SS_PUT = 10, SS_DONE = 11;
    static int sst = SS_CMD, src = 0, takeWait = 0, takenStacks = 0;
    static int shChestSlot = -1, shInv = -1, prevSel = 0, putState = 0;
    static boolean shSwapped = false, gotBlocks = false;
    static Set<Integer> shChestTried = new HashSet<>();
    static Set<Integer> shPre = new HashSet<>();

    // yurish
    static List<double[]> route = new ArrayList<>();
    static int routeIdx = 0, walkTicks = 0, blockTicks = 0, avoidDir = 0, avoidTicks = 0, clearCount = 0;
    static int lootTicks = 0, lootDetours = 0;
    static boolean flipped = false;
    static Set<Integer> ignored = new HashSet<>();

    // o'rganilgan yo'llar
    static Map<Integer, List<double[]>> learned = new HashMap<>();
    static List<double[]> rec = new ArrayList<>();
    static int helpTick = 0;

    // trade
    static int ti = 0, ph = 0, wait = 0, pending = 0, budget = 0, poll = 0;
    static boolean spaceFull = false;
    static boolean did = false, passProgress = false;

    // ---------- CHAT HELPER ----------
    static boolean chatAuto = false;   // auto javob (faqat mod ishlab turganda javob beradi)
    static boolean chatPause = true;   // javob yozilguncha joyida to'xtab turadi
    static int chatPage = 0;
    static final int RULE_PAGE = 4; // bir varoqdagi qatorlar soni
    static final List<String[]> RULES = defaultRules();

    static List<String[]> defaultRules() {
        List<String[]> l = new ArrayList<>();
        l.add(new String[]{"qq", "qq"});
        l.add(new String[]{"qq jg nma gap", "qq jg tinch ozizdachi nma gap"});
        l.add(new String[]{"qalesan|qalesan dus|qalesan dust|qalesan do'st", "tinc ozinci"});
        l.add(new String[]{"go duel ezz|duel ezz|ezz", "yoqal e dets"});
        l.add(new String[]{"duel", "yoq xozir vaqtim yoq"});
        l.add(new String[]{"ultra|super|comprest|crystal|netherite", "ozimda yoq ku ozimga kk ku"});
        l.add(new String[]{"nma qvos|nima qvos|nma qlvos|nima qilyapsan|nma qilyapsan", "ish"});
        l.add(new String[]{"minega|mine ga|obkrb|olib bor|olib qoy", "uzur xozir vaqtim yoq"});
        return l;
    }

    static final java.util.concurrent.ConcurrentLinkedQueue<String> CHAT_QUEUE =
            new java.util.concurrent.ConcurrentLinkedQueue<>();
    static final java.util.regex.Pattern WHISPER_ARROW =
            java.util.regex.Pattern.compile("^\\[(.+?)\\s*-+>\\s*(.+?)\\]\\s*(.*)$");
    static final java.util.regex.Pattern WHISPER_VANILLA =
            java.util.regex.Pattern.compile("^(\\S+) whispers to you: (.*)$");
    static boolean replyPending = false;
    static int replyDelay = 0, chatCooldown = 0, lastSentAge = 0;
    static String replyTarget = null, replyText = null, lastSentText = "";
    static final java.util.Random RND = new java.util.Random();

    static Path chatFile() {
        return FabricLoader.getInstance().getConfigDir().resolve("autotrade_chat.txt");
    }

    static void saveChat() {
        try {
            List<String> l = new ArrayList<>();
            l.add("bail\t" + bailChat);
            l.add("auto\t" + (chatAuto ? "1" : "0"));
            l.add("pause\t" + (chatPause ? "1" : "0"));
            for (String[] r : RULES) {
                if (!r[0].trim().isEmpty() || !r[1].trim().isEmpty()) l.add("r\t" + r[0] + "\t" + r[1]);
            }
            Files.write(chatFile(), l, StandardCharsets.UTF_8);
        } catch (IOException e) {
            // saqlab bo'lmadi: xotirada qoladi
        }
    }

    static void loadChat() {
        try {
            Path f = chatFile();
            if (!Files.exists(f)) return;
            RULES.clear();
            for (String line : Files.readAllLines(f, StandardCharsets.UTF_8)) {
                String[] p = line.split("\t", 3);
                if (p.length >= 2 && p[0].equals("bail")) bailChat = p[1];
                else if (p.length >= 2 && p[0].equals("auto")) chatAuto = p[1].equals("1");
                else if (p.length >= 2 && p[0].equals("pause")) chatPause = p[1].equals("1");
                else if (p.length == 3 && p[0].equals("r")) RULES.add(new String[]{p[1], p[2]});
            }
        } catch (IOException e) {
            // standart qiymatlar qoladi
        }
    }

    static boolean containsWord(String text, String kw) {
        return java.util.regex.Pattern.compile("(?<![\\p{L}\\p{N}])" + java.util.regex.Pattern.quote(kw)
                + "(?![\\p{L}\\p{N}])").matcher(text).find();
    }

    static String lastName(String s) {
        String[] t = s.trim().split("\\s+");
        return t[t.length - 1].replaceAll("[^A-Za-z0-9_]", "");
    }

    static boolean fromMe(String text, String me) {
        return java.util.regex.Pattern.compile("^[^\\p{L}\\p{N}_]*(\\[[^\\]]*\\]\\s*)*"
                + java.util.regex.Pattern.quote(me) + "\\s*[:»>\\]]",
                java.util.regex.Pattern.CASE_INSENSITIVE).matcher(text).find();
    }

    // Eng uzun (eng aniq) kalit so'z topilgan qoidaning javobi tanlanadi
    static String matchReply(String body) {
        String t = body.toLowerCase();
        String best = null;
        int bestLen = -1;
        for (String[] r : RULES) {
            if (r[0].trim().isEmpty() || r[1].trim().isEmpty()) continue;
            for (String kw : r[0].split("\\|")) {
                String k = kw.trim().toLowerCase();
                if (!k.isEmpty() && k.length() > bestLen && containsWord(t, k)) {
                    best = r[1].trim();
                    bestLen = k.length();
                }
            }
        }
        return best;
    }

    static void handleChatLine(Minecraft mc, String raw) {
        String me = mc.getUser().getName();
        String text = raw.trim();
        String sender = null;
        String body;
        java.util.regex.Matcher m = WHISPER_ARROW.matcher(text);
        if (m.matches()) {
            String from = lastName(m.group(1));
            String to = lastName(m.group(2));
            if (from.equalsIgnoreCase(me) || !to.equalsIgnoreCase(me)) return;
            sender = from;
            body = m.group(3);
        } else {
            m = WHISPER_VANILLA.matcher(text);
            if (m.matches()) {
                sender = lastName(m.group(1));
                if (sender.equalsIgnoreCase(me)) return;
                body = m.group(2);
            } else {
                // ommaviy chat: nikim gapda bor bo'lsa (boshida, oxirida yoki o'rtasida)
                if (!containsWord(text.toLowerCase(), me.toLowerCase())) return;
                if (fromMe(text, me)) return;
                if (lastSentAge > 0 && !lastSentText.isEmpty()
                        && text.toLowerCase().contains(lastSentText.toLowerCase())) return;
                body = text.replaceAll("(?i)" + java.util.regex.Pattern.quote(me), " ");
            }
        }
        String reply = matchReply(body);
        if (reply == null || replyPending || chatCooldown > 0) return;
        replyPending = true;
        replyTarget = sender;
        replyText = reply;
        // odamdek yozish vaqti
        replyDelay = Math.min(150, 30 + reply.length() * 4 + RND.nextInt(20));
    }

    static void tickChat(Minecraft mc) {
        if (mc.player == null || mc.getConnection() == null) {
            CHAT_QUEUE.clear();
            replyPending = false;
            return;
        }
        String line;
        while ((line = CHAT_QUEUE.poll()) != null) {
            if (chatAuto && running) handleChatLine(mc, line);
        }
        if (chatCooldown > 0) chatCooldown--;
        if (lastSentAge > 0) lastSentAge--;
        if (replyPending) {
            if (!chatAuto || !running) {
                replyPending = false;
                return;
            }
            replyDelay--;
            if (replyDelay <= 0) {
                if (replyTarget != null) mc.getConnection().sendCommand("msg " + replyTarget + " " + replyText);
                else mc.getConnection().sendChat(replyText);
                lastSentText = replyText;
                lastSentAge = 200;
                chatCooldown = 100;
                replyPending = false;
            }
        }
    }

    // ---------- MINER ----------
    static final int ST_MINER = 7;
    static final int SM_BLOCKS = 0, SM_PICK = 1, SM_DEPOSIT = 2, SM_INV = 3;
    static boolean invOn = false;          // Inv funksiyasi: start bosilganda avval inventarni omborga bo'shatadi
    static int invPass = 0, invWait = 0, invPhase = 0;
    static boolean shViaSwap = false;      // shulker omborddan SWAP bilan olinganmi (inventar to'la bo'lsa)
    static final int MS_PICK = 0, MS_WARP_WAIT = 1, MS_CHECK = 2, MS_MINE = 3,
            MS_TEAM_CMD = 4, MS_TEAM_DEP = 5, MS_SPAWN_WAIT = 6;
    static final int WARP_WAIT = 140;   // 7 soniya (warp)
    static final int SPAWN_WAIT = 140;  // 7 soniya (/spawn)
    static final int KEEP_STACKS = 2;   // enderchestga qo'yganda inventarda qoladigan block stak soni
    static final Item[] PICKS = {Items.NETHERITE_PICKAXE, Items.DIAMOND_PICKAXE, Items.IRON_PICKAXE};
    static final String[] MINER_CMDS = {"/warp vip", "/warp pro", "/warp mvp", "/warp elite", "/warp immortal"};
    static final String[] MINER_XYZ = {"", "", "", "", ""}; // har bir warp koordinatasi: "x y z" (bo'sh bo'lsa tekshirilmaydi)
    static final double ARRIVE_TOL = 40.0;   // warpga tushgandan keyin koordinatadan shuncha blokkacha og'ish mumkin
    static final double PEOPLE_WARP_DIST = 25.0; // warpga kelganda shu masofada odam bo'lsa keyingi warpga o'tadi
    static final double PEOPLE_MINE_DIST = 10.0; // mine paytida shu masofaga odam kelsa boshqa warpga o'tadi
    static final int MINE_BOX_X = 15;  // kenglik 30 blok (markazdan +-15)
    static final int MINE_BOX_Z = 15;  // uzunlik 30 blok (markazdan +-15)
    static final int MINE_BOX_Y = 7;   // balandlik 15 blok (markazdan +-7)
    static final double MINE_RADIUS = 150.0; // mine paytida koordinatadan shuncha uzoqlashsa teleport deb hisoblanadi
    static final double REGEN_LIFT_MAX = 12.0; // mine yangilanganda server shuncha blokkacha tepaga chiqaradi (teleport emas)
    static final double JUMP_DIST = 5.0;     // bir tickda shuncha blokdan ko'p siljish = teleport
    static final double NEAR_TP_DIST = 5.0;  // boshqa o'yinchi shu masofa ichiga birdan paydo bo'lsa = teleport
    static final double NEAR_TP_JUMP = 8.0;  // oldingi tickdagi masofa shundan katta bo'lsa (yoki yo'q edi) = sakrash
    static final int BAIL_WAIT_TICKS = 60;   // xabardan keyin 3 soniya (60 tick) jim turadi, keyin chiqadi
    static final Map<java.util.UUID, Double> PREV_DIST = new HashMap<>();
    static String bailChat = "ketdim man, e bo'madi nimadur";
    static int bailTimer = 0;
    static double lastX = 0, lastY = 0, lastZ = 0;
    static boolean lastPosSet = false;
    static final boolean[] MINER_ON = {true, true, true, true, true}; // har bir komandani yoqish/o'chirish
    static boolean minerWithPeople = false; // "Odam bilan": warpda odam bo'lsa keyingisiga o'tadi
    static boolean minerAuto = true;        // block tugasa o'zi mine'ga boradi
    // ---------- Tier: ombordagi comprest/super/ultra ni eslab qolish ----------
    static boolean tierOn = false;
    static double[] TIER_POS = new double[3];                       // tier kit yasaladigan vileger koordinatasi
    static final Map<String, int[]> TIER_SEEN = new HashMap<>();   // omborlar: {comprest, super, ultra}
    static int tierScanId = -1;
    static String tierLastMsg = "";
    // 2..10-tier uchun BITTA zirh narxi (comprest hisobida: 1 super = 32, 1 ultra = 1024)
    static final long[] TIER_COST = {12, 24, 64, 6 * 32, 24 * 32, 64 * 32, 8 * 1024, 16 * 1024, 32 * 1024};
    static final int TIER_PIECES = 3; // ko'krak, shim, botinka (shlem kerak emas)

    static boolean tierPosSet() {
        return TIER_POS[0] != 0 || TIER_POS[1] != 0 || TIER_POS[2] != 0;
    }

    // Ochilgan ombor/shulkerdagi comprest, super, ultra ni sanab, eslab qoladi
    static void tierScan(Minecraft mc, AbstractContainerMenu menu, int cs) {
        if (!tierOn || menu.containerId == tierScanId) return;
        tierScanId = menu.containerId;
        int c = 0;
        int sp = 0;
        int u = 0;
        for (int i = 0; i < cs; i++) {
            ItemStack st = menu.getSlot(i).getItem();
            if (st.isEmpty()) continue;
            if (st.getItem() == COMPREST) c += st.getCount();
            else if (st.getItem() == SUPER) sp += st.getCount();
            else if (st.getItem() == ULTRA) u += st.getCount();
        }
        String key = (sst == SS_SH_TAKE ? "sh" + src + ":" + shChestSlot : "c" + src);
        TIER_SEEN.put(key, new int[]{c, sp, u});
        tierReport(mc);
    }

    static void tierReport(Minecraft mc) {
        long c = count(mc, COMPREST);
        long sp = count(mc, SUPER);
        long u = count(mc, ULTRA);
        for (int[] a : TIER_SEEN.values()) {
            c += a[0];
            sp += a[1];
            u += a[2];
        }
        long avail = c + sp * 32 + u * 1024;
        long cum = 0;
        int reach = 1;
        for (int i = 0; i < TIER_COST.length; i++) {
            cum += TIER_COST[i] * TIER_PIECES;
            if (cum <= avail) reach = i + 2;
            else break;
        }
        String m = "Tier: comprest " + c + ", super " + sp + ", ultra " + u + " | " + reach + "-tier gacha yetadi";
        if (!m.equals(tierLastMsg)) {
            tierLastMsg = m;
            msg(m);
        }
    }

    // ===================== TIER KIT YASASH =====================
    static final int ST_TIER = 9;
    static final int SM_TIER = 4;           // omborlardan comprest/super/ultra olish rejimi
    static final int TIER_ST = 4;           // tier vilegeri "stansiya" raqami
    static boolean tierJob = false;
    static int tierPhase = 0, tierWait = 0, tierPass = 0, tierRetry = 0, tierUnpackTrips = 0, tierLastSig = -1;
    static boolean tierWantUnpack = false;
    static boolean invTierOnly = false;     // Inv mexanizmi faqat tier zirhlarni joylaydi
    static String tierSummary = "";
    static Item unpackFrom = null;          // comprest villagerida teskari savdo: shu itemni bo'laklaymiz
    static int unpackLeft = 0;
    static final List<long[]> unpackQueue = new ArrayList<>();
    static long tierCooldownUntil = 0;
    static final long TIER_TRIGGER_EQ = 20L * 1024L; // jami 20 ultra (comprest hisobida)
    static int tph = 0, tpoll = 0, tIdx = -1;

    static long[] tierTotals(Minecraft mc) {
        long c = count(mc, COMPREST);
        long sp = count(mc, SUPER);
        long u = count(mc, ULTRA);
        for (int[] a : TIER_SEEN.values()) {
            c += a[0];
            sp += a[1];
            u += a[2];
        }
        return new long[]{c, sp, u};
    }

    static int freeSlots(Minecraft mc) {
        int n = 0;
        for (int i = 0; i < 36; i++) {
            if (mc.player.getInventory().getItem(i).isEmpty()) n++;
        }
        return n;
    }

    static boolean tierShouldRun(Minecraft mc) {
        if (!tierOn || tierJob || !tierPosSet() || !echSet()) return false;
        if (System.currentTimeMillis() < tierCooldownUntil) return false;
        long[] t = tierTotals(mc);
        return t[0] + t[1] * 32 + t[2] * 1024 >= TIER_TRIGGER_EQ;
    }

    // "Chestplate | Tier 3" nomli zirhdan 3 ni o'qiydi (ko'krak, shim, botinka); boshqasi uchun -1
    static int tierOf(ItemStack st) {
        if (st.isEmpty()) return -1;
        String path = BuiltInRegistries.ITEM.getKey(st.getItem()).getPath();
        if (!(path.endsWith("_chestplate") || path.endsWith("_leggings") || path.endsWith("_boots"))) return -1;
        String n = st.getHoverName().getString();
        int i = n.indexOf("Tier ");
        if (i < 0) return -1;
        int j = i + 5;
        int v = 0;
        boolean any = false;
        while (j < n.length() && Character.isDigit(n.charAt(j))) {
            v = v * 10 + (n.charAt(j) - '0');
            j++;
            any = true;
        }
        return any ? v : -1;
    }

    static boolean isTierPiece(ItemStack st) {
        return tierOf(st) > 0;
    }

    static boolean tierHasPieces(Minecraft mc) {
        for (int i = 0; i < 36; i++) {
            if (isTierPiece(mc.player.getInventory().getItem(i))) return true;
        }
        for (int s : new int[]{6, 7, 8}) {
            if (isTierPiece(mc.player.inventoryMenu.getSlot(s).getItem())) return true;
        }
        return false;
    }

    static int tierMinLevel(Minecraft mc) {
        int m = 99;
        for (int i = 0; i < 36; i++) {
            int t = tierOf(mc.player.getInventory().getItem(i));
            if (t > 0 && t < m) m = t;
        }
        return m == 99 ? 0 : m;
    }

    static Item prevOf(Item i) {
        if (i == ULTRA) return SUPER;
        if (i == SUPER) return COMPREST;
        if (i == COMPREST) return SHARD;
        return null;
    }

    // Ishni tugatish (muvaffaqiyatli yoki bekor) va oddiy zanjirga qaytish
    static void tierEnd(Minecraft mc, String note, boolean ok) {
        if (screenBlocks(mc)) mc.player.closeContainer();
        tierJob = false;
        tierPhase = 0;
        tierWantUnpack = false;
        invTierOnly = false;
        unpackFrom = null;
        unpackLeft = 0;
        unpackQueue.clear();
        smode = SM_BLOCKS;
        TIER_SEEN.clear();
        tierScanId = -1;
        tierLastMsg = "";
        tierCooldownUntil = System.currentTimeMillis() + (ok ? 120000L : 600000L);
        msg((ok ? "Tier kit tayyor: " : "Tier bekor: ") + note);
        int f = pickNext(mc, -1);
        if (f >= 0) goTo(mc, f);
        else noWork(mc);
    }

    static void beginTierJob(Minecraft mc) {
        tierJob = true;
        tierPhase = 1;
        tierPass = 0;
        tierRetry = 0;
        tierUnpackTrips = 0;
        tierLastSig = -1;
        tierWantUnpack = false;
        unpackFrom = null;
        unpackLeft = 0;
        unpackQueue.clear();
        if (freeSlots(mc) < 4) {
            tierEnd(mc, "inventarda kamida 4 ta bo'sh joy kerak", false);
            return;
        }
        msg("Tier: kit yasash boshlandi");
        tierGather(mc);
    }

    static void tierGather(Minecraft mc) {
        smode = SM_TIER;
        beginStorage(mc, "Tier: ombordan comprest/super/ultra olinmoqda");
    }

    // Ochiq omborni (yoki shulkerni) bo'shatib, comprest/super/ultra ni inventarga oladi
    static int takeAmethyst(Minecraft mc) {
        if (!isContainerScreen(mc)) return 0;
        AbstractContainerMenu menu = curMenu(mc);
        int cs = menu.slots.size() - 36;
        if (cs <= 0) return 0;
        tierScan(mc, menu, cs);
        if (takeWait > 0) {
            takeWait--;
            return -1;
        }
        for (int i = 0; i < cs; i++) {
            ItemStack st = menu.getSlot(i).getItem();
            if (st.isEmpty()) continue;
            Item it = st.getItem();
            if ((it == COMPREST || it == SUPER || it == ULTRA) && room(mc, st) > 0) {
                mc.gameMode.handleInventoryMouseClick(menu.containerId, i, 0, ClickType.QUICK_MOVE, mc.player);
                takenStacks++;
                takeWait = 2;
                return -1;
            }
        }
        return takenStacks > 0 ? 1 : 0;
    }

    static void tierGatherDone(Minecraft mc) {
        smode = SM_BLOCKS;
        long eq = count(mc, COMPREST) + count(mc, SUPER) * 32L + count(mc, ULTRA) * 1024L;
        if (eq < TIER_COST[0] * TIER_PIECES) {
            tierEnd(mc, "resurs yetmadi", false);
            return;
        }
        tierPrepKit(mc);
    }

    static void tierPrepKit(Minecraft mc) {
        stopKeys(mc);
        if (!tierHasPieces(mc)) {
            msg("Tier: /kit starter");
            mc.getConnection().sendCommand("kit starter");
            state = ST_TIER;
            tierPhase = 2;
            tierWait = 80;
            return;
        }
        tierUnequip(mc);
    }

    // Kiyilgan tier zirhlarni (ko'krak, shim, botinka) yechamiz
    static void tierUnequip(Minecraft mc) {
        int cid = mc.player.inventoryMenu.containerId;
        for (int s : new int[]{6, 7, 8}) {
            if (isTierPiece(mc.player.inventoryMenu.getSlot(s).getItem())) {
                mc.gameMode.handleInventoryMouseClick(cid, s, 0, ClickType.QUICK_MOVE, mc.player);
            }
        }
        state = ST_TIER;
        tierPhase = 3;
        tierWait = 12;
    }

    static void tickTierWait(Minecraft mc) {
        stopKeys(mc);
        if (tierWait > 0) {
            tierWait--;
            return;
        }
        if (tierPhase == 2) {
            if (!tierHasPieces(mc)) {
                tierEnd(mc, "/kit starter ishlamadi (kit allaqachon olingan bo'lishi mumkin)", false);
                return;
            }
            tierUnequip(mc);
        } else if (tierPhase == 3) {
            tierPhase = 5;
            tierGoVillager(mc);
        }
    }

    static void tierGoVillager(Minecraft mc) {
        station = TIER_ST;
        sigBefore = signature(mc);
        msg("-> Tier vileger");
        goToPoint(mc, TIER_POS, TIER_ST, OPEN);
    }

    // n dona p itemi kerak: yuqori itemlarni (ultra -> super -> comprest) bo'laklash rejasi
    static boolean planUnpack(Minecraft mc, Item p, long n) {
        unpackQueue.clear();
        if (n <= 0) return true;
        int idx = p == COMPREST ? 0 : (p == SUPER ? 1 : 2);
        if (idx >= 2) return false;
        long[] have = {count(mc, COMPREST), count(mc, SUPER), count(mc, ULTRA)};
        long[] want = new long[3];
        long need = n;
        for (int lvl = idx + 1; lvl <= 2; lvl++) {
            long k = (need + 31) / 32;
            want[lvl] = k;
            need = Math.max(0, k - have[lvl]);
            if (need == 0) break;
        }
        if (need > 0) {
            unpackQueue.clear();
            return false;
        }
        for (int lvl = 2; lvl > idx; lvl--) {
            if (want[lvl] > 0) unpackQueue.add(new long[]{lvl, want[lvl]});
        }
        return true;
    }

    static void tierNextUnpack(Minecraft mc) {
        while (!unpackQueue.isEmpty()) {
            long[] op = unpackQueue.remove(0);
            if (op[1] <= 0) continue;
            unpackFrom = op[0] == 2 ? ULTRA : (op[0] == 1 ? SUPER : COMPREST);
            unpackLeft = (int) op[1];
            station = 2;
            sigBefore = signature(mc);
            msg("Tier: bo'laklash (" + unpackLeft + " ta)");
            goToPoint(mc, STATIONS[2], 2, OPEN);
            return;
        }
        tierGoVillager(mc);
    }

    // Vileger oynasi yopilgandan keyin keyingi qadam
    static void tierAfterVisit(Minecraft mc) {
        if (unpackFrom != null) {
            unpackFrom = null;
            unpackLeft = 0;
            tierNextUnpack(mc);
            return;
        }
        if (tierWantUnpack) {
            tierWantUnpack = false;
            if (++tierUnpackTrips > 6) {
                tierStore(mc);
                return;
            }
            tierNextUnpack(mc);
            return;
        }
        tierStore(mc);
    }

    // Tayyor zirhlarni /spawn orqali enderchest (yoki shulker) ga qo'yish
    static void tierStore(Minecraft mc) {
        if (!tierHasPieces(mc)) {
            tierEnd(mc, "zirh topilmadi", false);
            return;
        }
        tierSummary = tierMinLevel(mc) + "-tier";
        msg("Tier: " + tierSummary + " zirhlar tayyor. /spawn, keyin enderchest");
        stopKeys(mc);
        tierPhase = 4;
        state = ST_MINER;
        mst = MS_SPAWN_WAIT;
        mtick = 0;
        mc.getConnection().sendCommand("spawn");
    }

    // Tier vilegerida: eng past tierdagi zirhni keyingi tierga ko'taramiz
    static void tickTierTrade(Minecraft mc, MerchantMenu menu) {
        if (tph == 0) {
            int bestTier = 99;
            int same = 0;
            ItemStack bestPiece = ItemStack.EMPTY;
            for (int i = 0; i < 36; i++) {
                ItemStack st = mc.player.getInventory().getItem(i);
                int tr = tierOf(st);
                if (tr <= 0) continue;
                if (tr < bestTier) {
                    bestTier = tr;
                    bestPiece = st;
                    same = 1;
                } else if (tr == bestTier) {
                    same++;
                }
            }
            if (bestPiece.isEmpty()) {
                finishVisit(mc);
                return;
            }
            if (bestTier >= 10) {
                msg("Tier: hamma zirh 10-tier");
                finishVisit(mc);
                return;
            }
            int idx = -1;
            for (int i = 0; i < menu.getOffers().size(); i++) {
                MerchantOffer o = menu.getOffers().get(i);
                if (o.isOutOfStock()) continue;
                if (o.getCostA().getItem() == bestPiece.getItem() && tierOf(o.getCostA()) == bestTier
                        && tierOf(o.getResult()) == bestTier + 1) {
                    idx = i;
                    break;
                }
            }
            if (idx < 0) {
                msg("Tier: " + bestTier + "-tierdan keyingi savdo topilmadi");
                finishVisit(mc);
                return;
            }
            ItemStack pay = menu.getOffers().get(idx).getCostB();
            int need = pay.isEmpty() ? 0 : pay.getCount();
            long haveP = pay.isEmpty() ? 0 : count(mc, pay.getItem());
            if (haveP < (long) need * same) { // butun daraja uchun yetmasa, avval bo'laklaymiz
                if (planUnpack(mc, pay.getItem(), (long) need * same - haveP)) {
                    tierWantUnpack = true;
                } else {
                    msg("Tier: resurs yetmadi (" + (bestTier + 1) + "-tier uchun)");
                }
                finishVisit(mc);
                return;
            }
            int sig = bestTier * 1000 + same;
            if (sig == tierLastSig) tierRetry++;
            else {
                tierRetry = 0;
                tierLastSig = sig;
            }
            if (tierRetry > 3) {
                msg("Tier: savdo bajarilmayapti");
                finishVisit(mc);
                return;
            }
            mc.getConnection().send(new ServerboundSelectTradePacket(idx));
            tIdx = idx;
            tph = 1;
            tpoll = 0;
            wait = 2;
            return;
        }
        if (tph == 1) { // server zirh va to'lovni qo'yishini kutamiz
            if (!menu.getSlot(0).getItem().isEmpty() && menu.getSlot(2).hasItem()) {
                mc.gameMode.handleInventoryMouseClick(menu.containerId, 2, 0, ClickType.QUICK_MOVE, mc.player);
                tph = 2;
                wait = 4;
                return;
            }
            tpoll++;
            if (tpoll == 6) {
                menu.setSelectionHint(tIdx);
                menu.tryMoveItems(tIdx);
            }
            if (tpoll > 30) {
                msg("Tier: savdo oynasi to'lmadi");
                finishVisit(mc);
            }
            return;
        }
        if (tph == 2) { // qolgan kirish itemlarini inventarga qaytaramiz
            if (!menu.getSlot(0).getItem().isEmpty()) {
                mc.gameMode.handleInventoryMouseClick(menu.containerId, 0, 0, ClickType.QUICK_MOVE, mc.player);
            }
            if (!menu.getSlot(1).getItem().isEmpty()) {
                mc.gameMode.handleInventoryMouseClick(menu.containerId, 1, 0, ClickType.QUICK_MOVE, mc.player);
            }
            tph = 0;
            wait = 3;
        }
    }

    static boolean mineHere = false;        // "Mine qil": warpga tp qilmasdan, turgan joyida mine qiladi
    static boolean mineHereHop = false;     // "butunlay": odam kelsa boshqa warp mine'ga o'tadi (Odam bilan yoqiq bo'lsa)
    static int customRuns = -1;             // maxsus bloklar bilan nechta mine'ga tushish qoldi (-1 = cheksiz)
    static int mineHereWarp = -1;           // turgan mine qaysi warp ekani (koordinata bo'yicha topiladi), -1 = noma'lum
    static List<Block> customMine = null;   // /chainedmaxa bilan berilgan bloklar (null = standart 4 ta)
    static boolean vipMine = false;         // VIP rejim: emerald/diamond ustuvorligi yo'q, eng yaqin blok qaziladi
    static int smode = SM_BLOCKS, mst = 0, mtick = 0, warpIdx = 0, depKeep = 0, depMenuId = -1, depMoved = 0;
    static int mineTicks = 0, noTargetTicks = 0, fullCooldown = 0, junkMineTick = 0, mineLootTicks = 0, mineStuck = 0;
    static boolean mineDone = false;
    static BlockPos mineTarget = null;
    static Set<Long> mineBad = new HashSet<>();
    static int brokenSinceLoot = 0;              // yerdagi bloklarni olishdan beri nechta nishon qazildi
    static final int LOOT_EVERY = 8;             // har 8 ta blok qazilgach, tushganlarini yig'amiz
    static Set<Long> badObs = new HashSet<>();   // sindirib bo'lmaydigan yoki juda uzoq sinadigan to'siq bloklar
    static boolean lootDig = false;              // yerdagi blok devor ortida qolgan: devorni qazib boramiz
    static int lootDigTicks = 0;
    static BlockPos lootDigPos = null;
    static BlockPos digPos = null;               // hozir sindirilayotgan to'siq blok
    static int digTicks = 0;                     // shu blokni necha tick sindirayapmiz
    static Map<Integer, Integer> depClicks = new HashMap<>();

    static String cleanCmd(String c) {
        String r = c == null ? "" : c.trim();
        while (r.startsWith("/")) r = r.substring(1);
        return r.trim();
    }

    static Path coordsFile() {
        return FabricLoader.getInstance().getConfigDir().resolve("autotrade_coords.txt");
    }

    static void saveCoords() {
        try {
            List<String> l = new ArrayList<>();
            for (int i = 0; i < N; i++) {
                l.add("st" + i + "=" + STATIONS[i][0] + " " + STATIONS[i][1] + " " + STATIONS[i][2]);
            }
            l.add("ech=" + ECH[0] + " " + ECH[1] + " " + ECH[2]);
            l.add("elytra=" + (elytraOn ? "1" : "0"));
            l.add("tier=" + (tierOn ? "1" : "0"));
            l.add("tp=" + TIER_POS[0] + " " + TIER_POS[1] + " " + TIER_POS[2]);
            Files.write(coordsFile(), l, StandardCharsets.UTF_8);
        } catch (IOException e) {
            // saqlab bo'lmadi: xotirada qoladi
        }
    }

    static double[] parse3(String v) {
        String[] p = v.trim().split("\\s+");
        if (p.length != 3) return null;
        try {
            return new double[]{Double.parseDouble(p[0]), Double.parseDouble(p[1]), Double.parseDouble(p[2])};
        } catch (NumberFormatException e) {
            return null;
        }
    }

    static void loadCoords() {
        try {
            Path f = coordsFile();
            if (!Files.exists(f)) return;
            for (String line : Files.readAllLines(f, StandardCharsets.UTF_8)) {
                int eq = line.indexOf('=');
                if (eq < 0) continue;
                String k = line.substring(0, eq).trim();
                String v = line.substring(eq + 1).trim();
                if (k.length() == 3 && k.startsWith("st")) {
                    int i = k.charAt(2) - '0';
                    double[] a = parse3(v);
                    if (i >= 0 && i < N && a != null) System.arraycopy(a, 0, STATIONS[i], 0, 3);
                } else if (k.equals("ech")) {
                    double[] a = parse3(v);
                    if (a != null) System.arraycopy(a, 0, ECH, 0, 3);
                } else if (k.equals("elytra")) {
                    elytraOn = v.equals("1");
                } else if (k.equals("tier")) {
                    tierOn = v.equals("1");
                } else if (k.equals("tp")) {
                    double[] a = parse3(v);
                    if (a != null) System.arraycopy(a, 0, TIER_POS, 0, 3);
                }
            }
        } catch (IOException e) {
            // standart qiymatlar qoladi
        }
    }

    static Path minerFile() {
        return FabricLoader.getInstance().getConfigDir().resolve("autotrade_miner.txt");
    }

    static void saveMiner() {
        try {
            List<String> l = new ArrayList<>();
            for (String c : MINER_CMDS) l.add(c);
            StringBuilder on = new StringBuilder("on=");
            for (boolean b : MINER_ON) on.append(b ? "1" : "0");
            l.add(on.toString());
            for (int i = 0; i < MINER_XYZ.length; i++) l.add("xyz" + i + "=" + MINER_XYZ[i]);
            l.add("odam=" + (minerWithPeople ? "1" : "0"));
            l.add("auto=" + (minerAuto ? "1" : "0"));
            l.add("inv=" + (invOn ? "1" : "0"));
            l.add("vip=" + (vipMine ? "1" : "0"));
            Files.write(minerFile(), l, StandardCharsets.UTF_8);
        } catch (IOException e) {
            // saqlab bo'lmadi: xotirada qoladi
        }
    }

    static void loadMiner() {
        try {
            Path f = minerFile();
            if (!Files.exists(f)) return;
            int ci = 0;
            for (String line : Files.readAllLines(f, StandardCharsets.UTF_8)) {
                if (line.startsWith("on=")) {
                    String v = line.substring(3);
                    for (int i = 0; i < MINER_ON.length && i < v.length(); i++) MINER_ON[i] = v.charAt(i) == '1';
                } else if (line.startsWith("xyz") && line.length() > 4 && line.charAt(4) == '=') {
                    int xi = line.charAt(3) - '0';
                    if (xi >= 0 && xi < MINER_XYZ.length) MINER_XYZ[xi] = line.substring(5);
                } else if (line.startsWith("odam=")) minerWithPeople = line.endsWith("1");
                else if (line.startsWith("auto=")) minerAuto = line.endsWith("1");
                else if (line.startsWith("inv=")) invOn = line.endsWith("1");
                else if (line.startsWith("vip=")) vipMine = line.endsWith("1");
                else if (ci < MINER_CMDS.length) MINER_CMDS[ci++] = line;
            }
        } catch (IOException e) {
            // standart qiymatlar qoladi
        }
    }

    // "x y z" yoki "x z" -> {x, y, z} (noto'g'ri yoki bo'sh bo'lsa null)
    static double[] coordOf(int idx) {
        if (idx < 0 || idx >= MINER_XYZ.length) return null;
        String t = MINER_XYZ[idx] == null ? "" : MINER_XYZ[idx].trim();
        if (t.isEmpty()) return null;
        String[] parts = t.split("[\\s,;]+");
        try {
            if (parts.length == 3) {
                return new double[]{Double.parseDouble(parts[0]), Double.parseDouble(parts[1]), Double.parseDouble(parts[2])};
            }
            if (parts.length == 2) {
                return new double[]{Double.parseDouble(parts[0]), 0.0, Double.parseDouble(parts[1])};
            }
        } catch (NumberFormatException e) {
            return null;
        }
        return null;
    }

    // Mine paytida kutilmagan teleport bo'lsa: o'chadi, chatga yozadi va o'yindan chiqadi
    static void bailOut(Minecraft mc, String why) {
        if (bailTimer > 0) return; // allaqachon chiqish jarayonida
        stop(why);
        if (!bailChat.trim().isEmpty()) mc.getConnection().sendChat(bailChat);
        bailTimer = BAIL_WAIT_TICKS; // 3 soniya joyida jim turadi, keyin serverdan chiqadi
    }

    // Boshqa o'yinchi yonimizga (NEAR_TP_DIST ichiga) birdan teleport bo'lib kelsa true
    static boolean checkNearTeleport(Minecraft mc) {
        Set<java.util.UUID> seen = new HashSet<>();
        boolean hit = false;
        for (net.minecraft.world.entity.player.Player pl : mc.level.players()) {
            if (pl == mc.player) continue;
            java.util.UUID id = pl.getUUID();
            double d = Math.sqrt(pl.distanceToSqr(mc.player));
            Double prev = PREV_DIST.get(id);
            if (d <= NEAR_TP_DIST && (prev == null || prev > NEAR_TP_JUMP)) hit = true;
            PREV_DIST.put(id, d);
            seen.add(id);
        }
        PREV_DIST.keySet().retainAll(seen);
        if (hit) {
            bailOut(mc, "yonimga odam teleport bo'ldi");
            return true;
        }
        return false;
    }

    static boolean checkTeleport(Minecraft mc) {
        double x = mc.player.getX();
        double y = mc.player.getY();
        double z = mc.player.getZ();
        if (lastPosSet) {
            // balandlik ham hisobga olinadi (yiqilish bir tickda ~4 blokdan oshmaydi)
            double dx0 = x - lastX;
            double dy0 = y - lastY;
            double dz0 = z - lastZ;
            double d = Math.sqrt(dx0 * dx0 + dy0 * dy0 + dz0 * dz0);
            // mine yangilanganda server o'yinchini tepaga chiqaradi: joyida turib faqat yuqoriga siljish
            boolean regenLift = Math.sqrt(dx0 * dx0 + dz0 * dz0) <= 3.0 && dy0 > 0 && dy0 <= REGEN_LIFT_MAX;
            if (d > JUMP_DIST && !regenLift) {
                bailOut(mc, "kutilmagan teleport");
                return true;
            }
            if (d > JUMP_DIST) { // regen: eski belgilarni tozalab, yangi bloklarni qaytadan qidiramiz
                msg("Mine yangilandi, tepaga chiqarildi");
                mineBad.clear();
                badObs.clear();
                ignored.clear();
                mineTarget = null;
                mineDone = false;
                noTargetTicks = 0;
                digPos = null;
                digTicks = 0;
            }
        }
        lastX = x;
        lastY = y;
        lastZ = z;
        lastPosSet = true;
        double[] c = mineHere ? null : coordOf(warpIdx);
        if (c != null) {
            double d = Math.sqrt((x - c[0]) * (x - c[0]) + (z - c[2]) * (z - c[2]));
            if (d > MINE_RADIUS) {
                bailOut(mc, "bu joy emas (koordinata mos kelmadi)");
                return true;
            }
        }
        return false;
    }

    static int findPickSlot(Minecraft mc) {
        for (int i = 0; i < 36; i++) {
            ItemStack st = mc.player.getInventory().getItem(i);
            if (!st.isEmpty() && in(st.getItem(), PICKS)) return i;
        }
        return -1;
    }

    // Inventarda bo'sh slot ham, to'lmagan block staki ham qolmagan bo'lsa true
    static boolean invFull(Minecraft mc) {
        for (int i = 0; i < 36; i++) {
            ItemStack st = mc.player.getInventory().getItem(i);
            if (st.isEmpty()) return false;
            if (in(st.getItem(), BLOCKS) && st.getCount() < st.getMaxStackSize()) return false;
        }
        return true;
    }

    static boolean playersWithin(Minecraft mc, double dist) {
        for (net.minecraft.world.entity.player.Player pl : mc.level.players()) {
            if (pl == mc.player) continue;
            if (pl.distanceToSqr(mc.player) < dist * dist) return true;
        }
        return false;
    }

    static boolean playersNear(Minecraft mc) {
        return playersWithin(mc, PEOPLE_WARP_DIST);
    }

    static boolean isMineBlock(Minecraft mc, BlockPos p) {
        var bs = mc.level.getBlockState(p);
        if (customMine != null) return customMine.contains(bs.getBlock());
        return bs.is(Blocks.DIAMOND_BLOCK) || bs.is(Blocks.EMERALD_BLOCK)
                || bs.is(Blocks.GOLD_BLOCK) || bs.is(Blocks.IRON_BLOCK);
    }

    // Mine devori: shisha va barrier. Ular sindirilmaydi va ulardan narida mine emas.
    static boolean isWall(net.minecraft.world.level.block.state.BlockState bs) {
        String path = BuiltInRegistries.BLOCK.getKey(bs.getBlock()).getPath();
        return path.contains("glass") || path.equals("barrier");
    }

    // Nishongacha to'g'ri chiziqda sindirib bo'lmaydigan to'siq yo'qmi?
    static boolean mineReachable(Minecraft mc, Vec3 eye, BlockPos target) {
        BlockHitResult r = mc.level.clip(new net.minecraft.world.level.ClipContext(eye, Vec3.atCenterOf(target),
                net.minecraft.world.level.ClipContext.Block.COLLIDER,
                net.minecraft.world.level.ClipContext.Fluid.NONE, mc.player));
        if (r.getType() != HitResult.Type.BLOCK) return true;
        BlockPos hp = r.getBlockPos();
        if (isWall(mc.level.getBlockState(hp))) return false; // devor ortidagi blok mine'ga kirmaydi
        return hp.equals(target) || !badObs.contains(hp.asLong());
    }

    // Qazish ketma-ketligi: 0 = emerald, 1 = diamond, 2 = gold va iron
    // VIP mine: tugma yoqilgan bo'lsa yoki hozirgi warp komandasida "vip" bo'lsa
    static boolean isVipMine() {
        if (vipMine) return true;
        int wi = mineHere ? mineHereWarp : warpIdx;
        return wi >= 0 && wi < MINER_CMDS.length
                && cleanCmd(MINER_CMDS[wi]).toLowerCase().contains("vip");
    }

    static int blockRank(Minecraft mc, BlockPos p) {
        if (isVipMine()) return 0; // VIP: hammasi teng, eng yaqini qaziladi
        var bs = mc.level.getBlockState(p);
        if (customMine != null) { // komandada birinchi yozilgan blok ustuvor
            int idx = customMine.indexOf(bs.getBlock());
            return idx < 0 ? 2 : Math.min(idx, 2);
        }
        if (bs.is(Blocks.EMERALD_BLOCK)) return 0;
        if (bs.is(Blocks.DIAMOND_BLOCK)) return 1;
        return 2;
    }

    record MineCand(BlockPos p, int rank, int col, double d) {}

    // rankBelow dan past (muhimroq) bloklar ichidan eng yaqinini topadi.
    // strict = true bo'lsa, faqat to'siqsiz yetib boriladigan nishon qaytaradi (yo'q bo'lsa null).
    static BlockPos findMineTarget(Minecraft mc, int rankBelow, boolean strict) {
        BlockPos base = mc.player.blockPosition();
        // 2 balandlikdagi ustunlar: avval to'g'risidagi (oyoq, bosh), keyin uning o'ng tomonidagisi (oyoq, bosh)
        net.minecraft.core.Direction fdir = mc.player.getDirection();
        BlockPos f0 = base.relative(fdir);
        BlockPos r0 = f0.relative(fdir.getClockWise());
        BlockPos[] colOrder = {f0, f0.above(), r0, r0.above()};
        List<MineCand> cand = new ArrayList<>();
        for (int x = -MINE_BOX_X; x <= MINE_BOX_X; x++) {
            for (int y = -MINE_BOX_Y; y <= MINE_BOX_Y; y++) {
                for (int z = -MINE_BOX_Z; z <= MINE_BOX_Z; z++) {
                    BlockPos p = base.offset(x, y, z);
                    if (mineBad.contains(p.asLong()) || !isMineBlock(mc, p)) continue;
                    int rk = blockRank(mc, p);
                    if (rk >= rankBelow) continue;
                    int col = 9;
                    for (int ci = 0; ci < colOrder.length; ci++) {
                        if (colOrder[ci].equals(p)) {
                            col = ci;
                            break;
                        }
                    }
                    cand.add(new MineCand(p, rk, col, p.distSqr(base)));
                }
            }
        }
        if (cand.isEmpty()) return null;
        // avval emerald, keyin diamond, keyin gold/iron; bir xillar ichida eng yaqini
        cand.sort(java.util.Comparator.comparingInt(MineCand::rank).thenComparingInt(MineCand::col).thenComparingDouble(MineCand::d));
        Vec3 eye = mc.player.getEyePosition();
        int tested = 0;
        for (MineCand c : cand) {
            if (mineReachable(mc, eye, c.p())) return c.p();
            if (++tested >= 40) break;
        }
        return strict ? null : cand.get(0).p();
    }

    static void storageFail(Minecraft mc, String why) {
        if (smode == SM_BLOCKS && minerAuto && count(mc, BLOCKS) == 0) {
            beginMiner(mc);
        } else if (smode == SM_PICK) {
            stop("Kirka ham, shulker ham yo'q: hammasi ochildi");
        } else if (smode == SM_DEPOSIT) {
            stop("Joy yo'q: enderchest va shulkerlar to'la");
        } else if (smode == SM_TIER) {
            tierGatherDone(mc); // omborlarda boshqa comprest/super/ultra qolmadi
        } else if (smode == SM_INV && invTierOnly) {
            tierEnd(mc, "ombor to'la, zirhlar inventarda qoldi", true);
        } else if (smode == SM_INV) {
            stop("Inv: joy yo'q, ombor va shulkerlar to'la (hech narsa tashlanmadi)");
        } else if (smode == SM_BLOCKS) {
            stop("Block ham, shulker ham yo'q: hammasi ochildi");
        } else {
            stop(why);
        }
    }

    static void beginMiner(Minecraft mc) {
        if (isContainerScreen(mc)) mc.player.closeContainer();
        stopKeys(mc);
        msg("Blok qolmadi: Auto mine");
        smode = SM_BLOCKS;
        state = ST_MINER;
        mst = MS_PICK;
        mtick = 0;
        mineTarget = null;
        mineDone = false;
        mineBad.clear();
        badObs.clear();
        digPos = null;
        digTicks = 0;
    }

    static void enterMine(Minecraft mc) {
        msg("Auto mine yoqildi");
        lastPosSet = false;
        PREV_DIST.clear();
        mst = MS_MINE;
        mtick = 0;
        mineTarget = null;
        mineDone = false;
        noTargetTicks = 0;
        fullCooldown = 0;
        mineLootTicks = 0;
        lootDig = false;
        lootDigTicks = 0;
        brokenSinceLoot = 0;
        mineBad.clear();
        badObs.clear();
        digPos = null;
        digTicks = 0;
        ignored.clear();
    }

    // "Mine qil": hech qayerga tp qilmaydi, qaysi mine'da turgan bo'lsangiz shu yerda mine qiladi
    static void startMineHere() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        ignored.clear();
        shChestTried.clear();
        curLoc = -1;
        running = true;
        mineHere = true;
        // qaysi mine'da turganimizni warp koordinatalari bo'yicha aniqlaymiz (omborga borib qaytish uchun)
        mineHereWarp = -1;
        double bestD = 1e18;
        for (int i = 0; i < MINER_CMDS.length; i++) {
            double[] c = coordOf(i);
            if (c == null || cleanCmd(MINER_CMDS[i]).isEmpty()) continue;
            double dd = Math.sqrt((mc.player.getX() - c[0]) * (mc.player.getX() - c[0])
                    + (mc.player.getZ() - c[2]) * (mc.player.getZ() - c[2]));
            if (dd <= ARRIVE_TOL && dd < bestD) {
                bestD = dd;
                mineHereWarp = i;
            }
        }
        msg("Mine qil (warpsiz): YONDI" + (isVipMine() ? " [VIP]" : "")
                + (mineHereWarp >= 0 ? " [" + cleanCmd(MINER_CMDS[mineHereWarp]) + "]" : ""));
        beginMiner(mc);
    }

    // /chainedmaxa birmarta|beshmarta ...: mine'ga tushib maxsus bloklarni qazadi, keyin odatdagi zanjir (trade, mine)
    static void startChainMine(int runs) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        ignored.clear();
        shChestTried.clear();
        curLoc = -1;
        running = true;
        mineHere = false;
        mineHereHop = false;
        customRuns = runs;
        msg("Zanjir: " + runs + " marta mine (maxsus bloklar), keyin o'zimiznikidek");
        beginMiner(mc);
    }

    static void startMinerOnly() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        mineHere = false;
        ignored.clear();
        shChestTried.clear();
        curLoc = -1;
        running = true;
        msg("Miner: YONDI");
        beginMiner(mc);
    }

    // idx dan boshlab birinchi yoqilgan va bo'sh bo'lmagan komanda (yo'q bo'lsa -1)
    static int nextWarp(int idx) {
        for (int i = Math.max(0, idx); i < MINER_CMDS.length; i++) {
            if (MINER_ON[i] && !cleanCmd(MINER_CMDS[i]).isEmpty()) return i;
        }
        return -1;
    }

    static void beginWarp(Minecraft mc, int from) {
        int idx = nextWarp(from);
        if (idx < 0) {
            stop("yoqilgan warp komandasi qolmadi");
            return;
        }
        warpIdx = idx;
        if (mineHere) mineHereWarp = idx;
        state = ST_MINER;
        mst = MS_WARP_WAIT;
        mtick = 0;
        String cmd = cleanCmd(MINER_CMDS[idx]);
        msg("/" + cmd + " (7 soniya kutiladi)");
        mc.getConnection().sendCommand(cmd);
    }

    static void spawnTrip(Minecraft mc) {
        stopKeys(mc);
        mst = MS_SPAWN_WAIT;
        mtick = 0;
        msg("/spawn (7 soniya kutiladi)");
        mc.getConnection().sendCommand("spawn");
    }

    static int takePick(Minecraft mc) {
        if (!isContainerScreen(mc)) return 0;
        AbstractContainerMenu menu = curMenu(mc);
        int cs = menu.slots.size() - 36;
        if (cs <= 0) return 0;
        if (takeWait > 0) {
            takeWait--;
            return -1;
        }
        if (takenStacks < 1) {
            for (int i = 0; i < cs; i++) {
                ItemStack st = menu.getSlot(i).getItem();
                if (!st.isEmpty() && in(st.getItem(), PICKS) && room(mc, st) > 0) {
                    mc.gameMode.handleInventoryMouseClick(menu.containerId, i, 0, ClickType.QUICK_MOVE, mc.player);
                    takenStacks++;
                    takeWait = 2;
                    return -1;
                }
            }
        }
        return takenStacks > 0 ? 1 : 0;
    }

    // Inventardagi blocklarni ochiq omborga solish (depKeep stak inventarda qoladi).
    // -1: davom, 0: hammasini sig'dira olmadi, 1: hammasi joylandi
    static int depositBlocks(Minecraft mc) {
        if (!isContainerScreen(mc)) return 0;
        AbstractContainerMenu menu = curMenu(mc);
        int cs = menu.slots.size() - 36;
        if (cs <= 0) return 0;
        if (menu.containerId != depMenuId) {
            depMenuId = menu.containerId;
            depClicks.clear();
        }
        if (takeWait > 0) {
            takeWait--;
            return -1;
        }
        int total = menu.slots.size();
        int keep = depKeep;
        boolean left = false;
        for (int i = cs; i < total; i++) {
            ItemStack st = menu.getSlot(i).getItem();
            if (st.isEmpty()) continue;
            if (smode == SM_INV ? !invDepositable(st, sst == SS_SH_TAKE) : !in(st.getItem(), BLOCKS)) continue;
            if (keep > 0) {
                keep--;
                continue;
            }
            int c = depClicks.getOrDefault(i, 0);
            if (c >= 2) {
                left = true;
                continue;
            }
            depClicks.put(i, c + 1);
            depMoved++;
            mc.gameMode.handleInventoryMouseClick(menu.containerId, i, 0, ClickType.QUICK_MOVE, mc.player);
            takeWait = 3;
            return -1;
        }
        return left ? 0 : 1;
    }

    // ---------- Inv funksiyasi ----------
    static final int[] WORN_SLOTS = {5, 6, 7, 8, 45}; // bosh, ko'krak, oyoq, botinka, ikkinchi qo'l

    // Omborga solinadigan itemmi? (mod ishlatadigan itemlar, elytra (yoqiq bo'lsa) va axlat qoladi)
    static boolean invDepositable(ItemStack st, boolean intoShulker) {
        if (st.isEmpty()) return false;
        if (invTierOnly) return isTierPiece(st); // tier kit: faqat tayyor zirhlar
        Item it = st.getItem();
        if (in(it, ALL)) return false;
        if (elytraOn && (it == Items.ELYTRA || it == Items.FIREWORK_ROCKET)) return false;
        if (isJunk(st)) return false;
        if (intoShulker && isShulker(st)) return false; // shulkerga shulker sig'maydi
        return true;
    }

    static int invLeftover(Minecraft mc) {
        int n = 0;
        for (int i = 0; i < 36; i++) {
            if (invDepositable(mc.player.getInventory().getItem(i), false)) n++;
        }
        for (int s : WORN_SLOTS) {
            if (invDepositable(mc.player.inventoryMenu.getSlot(s).getItem(), false)) n++;
        }
        return n;
    }

    // Kiyilgan zirh va ikkinchi qo'ldagi narsani inventarga olish (joy bo'lsa)
    static void prepInvPass(Minecraft mc) {
        int cid = mc.player.inventoryMenu.containerId;
        for (int s : WORN_SLOTS) {
            ItemStack st = mc.player.inventoryMenu.getSlot(s).getItem();
            if (!invDepositable(st, false)) continue;
            mc.gameMode.handleInventoryMouseClick(cid, s, 0, ClickType.QUICK_MOVE, mc.player);
        }
        invWait = 6;
    }

    static void beginInv(Minecraft mc) {
        stopKeys(mc);
        if (isContainerScreen(mc)) mc.player.closeContainer();
        invPass = 0;
        depKeep = 0;
        state = ST_INV;
        invPhase = 0;
        junkPhase = 0;
        junkTick = 0;
        float yaw = mc.player.getYRot();
        float side = clear(mc, yaw + 90f, 2.0) ? 90f : (clear(mc, yaw - 90f, 2.0) ? -90f : 90f);
        junkYaw = yaw + side;
        msg("Inv: inventar bo'shatilmoqda");
    }

    static void beginInvStore(Minecraft mc) {
        depKeep = 0;
        smode = SM_INV;
        prepInvPass(mc);
        beginStorage(mc, "Inv: /team echest");
    }

    // 1-bosqich: axlat itemlarni yerga tashlaydi (faqat axlat). Keyin omborga o'tadi.
    static void tickInv(Minecraft mc) {
        stopKeys(mc);
        if (screenBlocks(mc)) return;
        if (findJunkSlot(mc) < 0) {
            beginInvStore(mc);
            return;
        }
        junkTick++;
        if (junkPhase == 0) {
            mc.player.setYRot(approach(mc.player.getYRot(), junkYaw, 40f));
            mc.player.setXRot(approach(mc.player.getXRot(), 0f, 20f));
            boolean ok = Math.abs(Mth.wrapDegrees(junkYaw - mc.player.getYRot())) < 3f;
            if (ok || junkTick > 20) {
                junkPhase = 1;
                junkTick = 0;
            }
            return;
        }
        if (junkTick % 3 != 0) return;
        if (junkTick > 150) { // server tashlatmadi: davom etamiz
            beginInvStore(mc);
            return;
        }
        mc.gameMode.handleInventoryMouseClick(mc.player.inventoryMenu.containerId,
                menuSlot(findJunkSlot(mc)), 1, ClickType.THROW, mc.player);
    }

    static int work(Minecraft mc) {
        if (smode == SM_DEPOSIT || smode == SM_INV) return depositBlocks(mc);
        if (smode == SM_PICK) return takePick(mc);
        if (smode == SM_TIER) return takeAmethyst(mc);
        return takeBlocks(mc);
    }

    static void tickMiner(Minecraft mc) {
        mtick++;
        if (mst != MS_MINE && !mineHere) { lastPosSet = false; PREV_DIST.clear(); }
        if (mineHere && (mst == MS_TEAM_CMD || mst == MS_TEAM_DEP)) { // warpsiz rejim: team echest paytida ham teleportni kuzatamiz
            if (checkTeleport(mc) || checkNearTeleport(mc)) return;
        }
        if (mst == MS_PICK) {
            if (findPickSlot(mc) >= 0) {
                if (mineHere) enterMine(mc);
                else beginWarp(mc, 0);
                return;
            }
            smode = SM_PICK;
            beginStorage(mc, "Kirka qidirilmoqda: /team echest");
            return;
        }
        if (mst == MS_WARP_WAIT) {
            stopKeys(mc);
            if (mtick >= WARP_WAIT) mst = MS_CHECK;
            return;
        }
        if (mst == MS_CHECK) {
            double[] wc = coordOf(warpIdx);
            if (wc != null) {
                double wd = Math.sqrt((mc.player.getX() - wc[0]) * (mc.player.getX() - wc[0])
                        + (mc.player.getZ() - wc[2]) * (mc.player.getZ() - wc[2]));
                if (wd > ARRIVE_TOL) {
                    stop("Bu joy emas: " + cleanCmd(MINER_CMDS[warpIdx]) + " koordinatasiga mos kelmadi");
                    return;
                }
            }
            if ((!mineHere || mineHereHop) && minerWithPeople && playersNear(mc)) {
                int nx = nextWarp(warpIdx + 1);
                if (nx < 0) {
                    stop("hamma warpda odam bor");
                } else {
                    msg("Odam bor, keyingi warp");
                    beginWarp(mc, nx);
                }
                return;
            }
            enterMine(mc);
            return;
        }
        if (mst == MS_MINE) {
            if (checkTeleport(mc)) return;
            if (checkNearTeleport(mc)) return;
            if ((!mineHere || mineHereHop) && minerWithPeople && playersWithin(mc, PEOPLE_MINE_DIST)) {
                int nx = nextWarp((mineHere ? mineHereWarp : warpIdx) + 1);
                if (nx < 0) {
                    stop("hamma warpda odam bor");
                } else {
                    stopKeys(mc);
                    msg("Yonimga odam keldi, boshqa mine'ga o'tilmoqda");
                    beginWarp(mc, nx);
                }
                return;
            }
            tickMine(mc);
            return;
        }
        if (mst == MS_TEAM_CMD) {
            if (mtick == 1) {
                depMoved = 0;
                mc.getConnection().sendCommand("team echest");
                return;
            }
            if (isContainerScreen(mc)) {
                mst = MS_TEAM_DEP;
                mtick = 0;
                takeWait = 3;
                depKeep = 0;
                return;
            }
            if (mtick > 100) spawnTrip(mc); // team echest ochilmadi: enderchest yo'liga o'tamiz
            return;
        }
        if (mst == MS_TEAM_DEP) {
            int r = depositBlocks(mc);
            if (r == -1) return;
            mc.player.closeContainer();
            if (r == 1 && depMoved == 0) {
                // joylaydigan block yo'q (inventar boshqa narsaga to'lgan)
                fullCooldown = 300;
                mst = MS_MINE;
                mtick = 0;
            } else if (r == 1 && !mineDone) {
                mst = MS_MINE; // hammasi joylandi: mine davom etadi
                mtick = 0;
                mineTarget = null;
            } else if (mineHere && mineDone) {
                stop("Bu yerda blok qolmadi");
            } else {
                spawnTrip(mc); // team echest to'ldi yoki mine tugadi
            }
            return;
        }
        if (mst == MS_SPAWN_WAIT) {
            stopKeys(mc);
            if (mtick >= SPAWN_WAIT) {
                if (tierJob) { // tier zirhlarni enderchest/shulkerga qo'yamiz (team echest emas)
                    smode = SM_INV;
                    invTierOnly = true;
                    invPass = 0;
                    invWait = 0;
                    depKeep = 0;
                } else {
                    smode = SM_DEPOSIT;
                    depKeep = KEEP_STACKS;
                }
                curLoc = -1;
                gotoEnderchest(mc);
            }
        }
    }

    // Odamga o'xshab silliq qarash: uzoq burchakda tez, yaqinlashganda sekinlashadi
    static double jitX = 0, jitY = 0, jitZ = 0;
    static int jitTick = 0;

    static boolean lookSmooth(Minecraft mc, double x, double y, double z) {
        // odamdek: nishon nuqtasi blok ichida sal siljib turadi (har 1-2 soniyada)
        if (--jitTick <= 0) {
            jitTick = 25 + (int) (Math.random() * 25);
            jitX = (Math.random() - 0.5) * 0.4;
            jitY = (Math.random() - 0.5) * 0.4;
            jitZ = (Math.random() - 0.5) * 0.4;
        }
        x += jitX;
        y += jitY;
        z += jitZ;
        Vec3 eye = mc.player.getEyePosition();
        double dx = x - eye.x;
        double dy = y - eye.y;
        double dz = z - eye.z;
        double hd = Math.sqrt(dx * dx + dz * dz);
        float ty = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);
        float tp = (float) (-Math.toDegrees(Math.atan2(dy, hd)));
        float dyaw = Mth.wrapDegrees(ty - mc.player.getYRot());
        float dp = tp - mc.player.getXRot();
        float sy = Math.max(1.2f, Math.min(20f, Math.abs(dyaw) * 0.36f));
        float sp = Math.max(1.2f, Math.min(13f, Math.abs(dp) * 0.36f));
        mc.player.setYRot(mc.player.getYRot() + Math.signum(dyaw) * Math.min(Math.abs(dyaw), sy));
        mc.player.setXRot(mc.player.getXRot() + Math.signum(dp) * Math.min(Math.abs(dp), sp));
        return Math.abs(dyaw) < 2.5f && Math.abs(dp) < 2.5f;
    }

    // Mine uchun tezroq qarash (jitter yo'q): keyingi blokka tez burilib, vaqt yo'qotmaydi
    static boolean lookFast(Minecraft mc, double x, double y, double z) {
        Vec3 eye = mc.player.getEyePosition();
        double dx = x - eye.x;
        double dy = y - eye.y;
        double dz = z - eye.z;
        double hd = Math.sqrt(dx * dx + dz * dz);
        float ty = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);
        float tp = (float) (-Math.toDegrees(Math.atan2(dy, hd)));
        float dyaw = Mth.wrapDegrees(ty - mc.player.getYRot());
        float dp = tp - mc.player.getXRot();
        float sy = Math.max(2.0f, Math.min(34f, Math.abs(dyaw) * 0.55f));
        float sp = Math.max(2.0f, Math.min(24f, Math.abs(dp) * 0.55f));
        mc.player.setYRot(mc.player.getYRot() + Math.signum(dyaw) * Math.min(Math.abs(dyaw), sy));
        mc.player.setXRot(mc.player.getXRot() + Math.signum(dp) * Math.min(Math.abs(dp), sp));
        return Math.abs(dyaw) < 3.0f && Math.abs(dp) < 3.0f;
    }

    // Oldimizda bir blokli pog'ona bo'lsa true (sakrab chiqsa bo'ladi)
    static boolean needStepUp(Minecraft mc) {
        LocalPlayer p = mc.player;
        double vx = -Math.sin(Math.toRadians(p.getYRot()));
        double vz = Math.cos(Math.toRadians(p.getYRot()));
        BlockPos a = BlockPos.containing(p.getX() + vx * 0.8, p.getY() + 0.1, p.getZ() + vz * 0.8);
        if (mc.level.getBlockState(a).getCollisionShape(mc.level, a).isEmpty()) return false;
        BlockPos b = a.above();
        BlockPos c = a.above(2);
        return mc.level.getBlockState(b).getCollisionShape(mc.level, b).isEmpty()
                && mc.level.getBlockState(c).getCollisionShape(mc.level, c).isEmpty();
    }

    // Yo'lni to'sib turgan, sindirsa bo'ladigan blok (yo'q bo'lsa null)
    static BlockPos obstacleAhead(Minecraft mc) {
        LocalPlayer p = mc.player;
        double vx = -Math.sin(Math.toRadians(p.getYRot()));
        double vz = Math.cos(Math.toRadians(p.getYRot()));
        double[] ds = {0.9, 1.4};
        double[] dys = {1.1, 0.1};
        for (double dd : ds) {
            for (double dy : dys) {
                BlockPos q = BlockPos.containing(p.getX() + vx * dd, p.getY() + dy, p.getZ() + vz * dd);
                var st = mc.level.getBlockState(q);
                if (!st.getCollisionShape(mc.level, q).isEmpty() && st.getDestroySpeed(mc.level, q) >= 0
                        && st.getFluidState().isEmpty() && !isWall(st)) {
                    return q;
                }
            }
        }
        return null;
    }

    static void tickMine(Minecraft mc) {
        if (screenBlocks(mc)) return;
        LocalPlayer p = mc.player;
        int pk = findPickSlot(mc);
        if (pk < 0) {
            stop("kirka yo'q");
            return;
        }
        if (!in(p.getMainHandItem().getItem(), PICKS)) {
            int sel = p.getInventory().getSelectedSlot();
            if (pk < 9) p.getInventory().setSelectedSlot(pk);
            else swapInv(mc, pk, sel);
            return;
        }
        if (fullCooldown > 0) fullCooldown--;
        boolean full = invFull(mc);
        if ((full || mineDone) && fullCooldown == 0) {
            stopKeys(mc);
            mst = MS_TEAM_CMD;
            mtick = 0;
            return;
        }
        if (full) { // block joylanmagan, inventarni axlatdan tozalaymiz
            junkMineTick++;
            if (junkMineTick >= 20) {
                junkMineTick = 0;
                int js = findJunkSlot(mc);
                if (js >= 0) {
                    mc.gameMode.handleInventoryMouseClick(p.inventoryMenu.containerId,
                            menuSlot(js), 1, ClickType.THROW, p);
                }
            }
        }

        // yerdagi block (unga qaramaymiz, faqat yon tomondan yurib olamiz)
        ItemEntity loot = findLoot(mc);
        if (loot == null) {
            mineLootTicks = 0;
            lootDig = false;
            lootDigTicks = 0;
        }

        // keyingi qazish kerak bo'lgan block
        if (mineTarget != null && (mineBad.contains(mineTarget.asLong()) || !isMineBlock(mc, mineTarget))) {
            if (!mineBad.contains(mineTarget.asLong())) brokenSinceLoot++; // nishon qazildi
            mineTarget = null;
        }
        // gold/iron/diamond qazilayotganda emerald (yoki diamond) paydo bo'lsa, o'shanga o'tamiz
        if (mineTarget != null && mineTicks > 0 && mineTicks % 20 == 0) {
            int cur = blockRank(mc, mineTarget);
            if (cur > 0) {
                BlockPos better = findMineTarget(mc, cur, true);
                if (better != null) {
                    mineTarget = better;
                    mineTicks = 0;
                    mineStuck = 0;
                    digPos = null;
                    digTicks = 0;
                }
            }
        }
        if (mineTarget == null) {
            mineTarget = findMineTarget(mc, 3, false);
            mineTicks = 0;
            mineStuck = 0;
        }
        // 4 ta blok qazilmaguncha yerdagini olmaymiz; 4 ta bo'lgach (yoki nishon qolmasa) yig'amiz
        if (brokenSinceLoot >= LOOT_EVERY) {
            if (loot == null) brokenSinceLoot = 0; // hammasi yig'ildi
        } else if (loot != null && mineTarget != null) {
            loot = null;
        }
        if (loot != null) {
            mineLootTicks++;
            if (mineLootTicks > 160) {
                ignored.add(loot.getId());
                mineLootTicks = 0;
                loot = null;
            }
        }
        boolean lootOnly = mineTarget == null && loot != null; // qazish kerak block yo'q, faqat yerdagisi qoldi
        if (mineTarget == null && loot == null) {
            noTargetTicks++;
            stopKeys(mc);
            p.setYRot(p.getYRot() + 6f); // atrofga qarab qidiramiz
            if (noTargetTicks > 120) {
                msg("Mine'da blok qolmadi");
                mineDone = true;
                noTargetTicks = 0;
            }
            return;
        }
        if (mineTarget != null) {
            noTargetTicks = 0;
            mineTicks++;
            if (mineTicks > 900) {
                mineBad.add(mineTarget.asLong());
                mineTarget = null;
                return;
            }
        }
        double gx;
        double gy;
        double gz;
        boolean blindAim = loot != null && mineTarget != null; // yerdagi blok bor: unga qarab boramiz
        if (lootOnly) {
            gx = loot.getX();
            gy = p.getEyeY();
            gz = loot.getZ();
        } else if (blindAim) {
            gx = loot.getX();
            gz = loot.getZ();
            double hdl = Math.sqrt((gx - p.getX()) * (gx - p.getX()) + (gz - p.getZ()) * (gz - p.getZ()));
            if (lootDig || mineStuck > 12) gy = loot.getY() + 0.25; // devor ortida: faqat qazish uchun unga qaraymiz
            else gy = p.getEyeY(); // yurayotgan tomonga to'g'ri qaraymiz, yerga emas
        } else {
            gx = mineTarget.getX() + 0.5;
            gy = mineTarget.getY() + 0.5;
            gz = mineTarget.getZ() + 0.5;
            // uzoqda bo'lsak: yurayotgan tomonga qaraymiz (boshni ko'p egmaymiz), yaqinlashganda blokka aniq qaraymiz
            double hdt = Math.sqrt((gx - p.getX()) * (gx - p.getX()) + (gz - p.getZ()) * (gz - p.getZ()));
            if (p.getEyePosition().distanceTo(new Vec3(gx, gy, gz)) > 5.5) {
                double lim = 0.2 * hdt;
                gy = p.getEyeY() + Math.max(-lim, Math.min(lim, gy - p.getEyeY()));
            }
        }

        boolean aimed = lookFast(mc, gx, gy, gz);
        Vec3 eye = p.getEyePosition();
        double dh = Math.sqrt((gx - eye.x) * (gx - eye.x) + (gz - eye.z) * (gz - eye.z));
        double d3 = Math.sqrt(dh * dh + (gy - eye.y) * (gy - eye.y));
        boolean forward = true;
        boolean breaking = false;
        mc.options.keyLeft.setDown(false);
        mc.options.keyRight.setDown(false);
        mc.options.keyDown.setDown(false);

        if (p.horizontalCollision) mineStuck++;
        else if (mineStuck > 0) mineStuck--;

        // nishon ostidagi blokni qazish (maqsad yoki yo'ldagi to'siq)
        if (!blindAim && mc.hitResult instanceof BlockHitResult bhr && bhr.getType() == HitResult.Type.BLOCK) {
            BlockPos hp = bhr.getBlockPos();
            boolean isTarget = !lootOnly && hp.equals(mineTarget);
            var hs = mc.level.getBlockState(hp);
            float prog = hs.getDestroyProgress(p, mc.level, hp); // bir tickdagi sinish ulushi
            boolean unbreakable = hs.getDestroySpeed(mc.level, hp) < 0 || !hs.getFluidState().isEmpty()
                    || prog <= 0f || badObs.contains(hp.asLong()) || isWall(hs);
            if (!isTarget && unbreakable) {
                badObs.add(hp.asLong());
                if (!lootOnly) {
                    mineBad.add(mineTarget.asLong());
                    mineTarget = null;
                    return;
                }
            } else if (aimed) {
                if (!isTarget) { // to'siq blok: sinish tezligidan kelib chiqib, chegaradan ortiq qotib qolmaymiz
                    if (hp.equals(digPos)) digTicks++;
                    else {
                        digPos = hp;
                        digTicks = 0;
                        mineTicks = 0; // yangi to'siq: oldinga siljiyapmiz, nishon vaqtini qayta boshlaymiz
                    }
                    int limit = (int) Math.min(900, Math.max(60, (1.0f / prog) * 2 + 40));
                    if (digTicks > limit) {
                        badObs.add(hp.asLong());
                        msg("Mine: " + hs.getBlock().getName().getString() + " sinmadi, boshqa yo'l");
                        digPos = null;
                        digTicks = 0;
                        if (!lootOnly) {
                            mineBad.add(mineTarget.asLong());
                            mineTarget = null;
                        }
                        return;
                    }
                } else {
                    digPos = null;
                    digTicks = 0;
                }
                if (mc.gameMode.continueDestroyBlock(hp, bhr.getDirection())) {
                    p.swing(InteractionHand.MAIN_HAND);
                }
                breaking = true;
                // nishon blokni qazib turgan paytda ham oldinga yuramiz (faqat juda yaqin bo'lsa to'xtaymiz)
                if (eye.distanceTo(Vec3.atCenterOf(hp)) <= (isTarget ? 1.4 : 1.9)) forward = false;
            }
        }

        boolean blind = loot != null && !lootOnly;

        // yo'lda tiqilib qolsak, oldimizdagi blokni sindiramiz
        if (!blind && mineStuck > 10 && !breaking && !needStepUp(mc)) {
            BlockPos ob = obstacleAhead(mc);
            if (ob != null) {
                boolean ok = lookSmooth(mc, ob.getX() + 0.5, ob.getY() + 0.5, ob.getZ() + 0.5);
                if (ok && mc.hitResult instanceof BlockHitResult b2 && b2.getType() == HitResult.Type.BLOCK) {
                    if (mc.gameMode.continueDestroyBlock(b2.getBlockPos(), b2.getDirection())) {
                        p.swing(InteractionHand.MAIN_HAND);
                    }
                }
                mc.options.keyUp.setDown(false);
                mc.options.keySprint.setDown(false);
                mc.options.keyJump.setDown(false);
                return;
            } else if (mineStuck > 40) { // baribir o'tolmadik: boshqa maqsad
                if (lootOnly) ignored.add(loot.getId());
                else {
                    mineBad.add(mineTarget.asLong());
                    mineTarget = null;
                }
                mineStuck = 0;
                return;
            }
        }

        // yerdagi blokka qaramasdan, yon/old/orqa tugmalar bilan yurib olamiz
        if (blind) {
            // yerdagi blok devor ortida qolgan bo'lsa: unga qarab, yo'ldagi hamma narsani qazib boramiz
            if (lootDig || mineStuck > 12) {
                lootDig = true;
                Vec3 lp = new Vec3(loot.getX(), loot.getY() + 0.25, loot.getZ());
                double ld = eye.distanceTo(lp);
                boolean okAim = aimed; // yuqorida allaqachon yerdagi blokka qaratilgan
                if (!okAim) {
                    mc.options.keyUp.setDown(false);
                    mc.options.keySprint.setDown(false);
                    mc.options.keyJump.setDown(false);
                    return;
                }
                if (mc.hitResult instanceof BlockHitResult lb && lb.getType() == HitResult.Type.BLOCK
                        && lb.getLocation().distanceTo(eye) < ld - 0.3) {
                    BlockPos q = lb.getBlockPos();
                    var qs = mc.level.getBlockState(q);
                    float qp = qs.getDestroyProgress(p, mc.level, q);
                    if (!q.equals(lootDigPos)) {
                        lootDigPos = q;
                        lootDigTicks = 0;
                    }
                    lootDigTicks++;
                    int lim = (int) Math.min(900, Math.max(60, qp > 0f ? (1.0f / qp) * 2 + 40 : 0));
                    if (qp <= 0f || !qs.getFluidState().isEmpty() || badObs.contains(q.asLong()) || isWall(qs) || lootDigTicks > lim) {
                        badObs.add(q.asLong());
                        ignored.add(loot.getId());
                        lootDig = false;
                        lootDigTicks = 0;
                        mineStuck = 0;
                        return;
                    }
                    if (mc.gameMode.continueDestroyBlock(q, lb.getDirection())) {
                        p.swing(InteractionHand.MAIN_HAND);
                    }
                    mc.options.keyUp.setDown(false);
                    mc.options.keySprint.setDown(false);
                    mc.options.keyJump.setDown(false);
                    return;
                }
                lootDig = false; // yo'l ochiq: yurib borib olamiz
                lootDigTicks = 0;
                mineStuck = 0;
            }
            double ldx = loot.getX() - p.getX();
            double ldz = loot.getZ() - p.getZ();
            if (Math.sqrt(ldx * ldx + ldz * ldz) > 0.6) {
                float rel = Mth.wrapDegrees((float) (Math.toDegrees(Math.atan2(ldz, ldx)) - 90.0) - p.getYRot());
                boolean fw = Math.abs(rel) < 50f; // yurish tomoniga qarab, faqat oldinga boramiz
                mc.options.keyUp.setDown(fw);
                mc.options.keyDown.setDown(false);
                mc.options.keyRight.setDown(false);
                mc.options.keyLeft.setDown(false);
                mc.options.keySprint.setDown(false);
                mc.options.keyJump.setDown(fw && p.horizontalCollision && p.onGround() && needStepUp(mc));
                if (mineStuck > 25) {
                    ignored.add(loot.getId());
                    mineStuck = 0;
                }
                return;
            }
            mineLootTicks += 4;
        }

        // to'xtamasdan yuramiz: faqat blokni qazib turgan paytdagina qadam to'xtaydi
        if (lootOnly && dh < 0.7) {
            forward = false;
            mineLootTicks += 4;
        }
        if (!lootOnly && dh < 0.7) forward = false;
        mc.options.keyUp.setDown(forward);
        mc.options.keySprint.setDown(forward && d3 > 7.0);
        mc.options.keyJump.setDown(forward && p.horizontalCollision && p.onGround() && needStepUp(mc));
    }

    // ---------- ELYTRA ----------
    static boolean elytraOn = false;
    static String elytraMsg = null;
    static int flyPhase = 0, flyTick = 0, flyFails = 0, flyCool = 0, flyTakeoffs = 0;
    static boolean wasGliding = false;
    static final double FLY_MIN_DIST = 14.0; // shundan yaqin bo'lsa uchmaydi, yurib boradi
    static int fireCool = 0;
    static double flyStartY = 0;

    static boolean elytraUsable(ItemStack st) {
        return !st.isEmpty() && st.getItem() == Items.ELYTRA
                && (!st.isDamageableItem() || st.getMaxDamage() - st.getDamageValue() > 1);
    }

    static boolean elytraWorn(Minecraft mc) {
        return elytraUsable(mc.player.getItemBySlot(EquipmentSlot.CHEST));
    }

    static int findElytraSlot(Minecraft mc) {
        for (int i = 0; i < 36; i++) {
            if (elytraUsable(mc.player.getInventory().getItem(i))) return i;
        }
        return -1;
    }

    static boolean hasElytra(Minecraft mc) {
        return elytraWorn(mc) || findElytraSlot(mc) >= 0;
    }

    // Elytra inventarda bo'lsa, ko'krak slotiga kiyib oladi (eski zirh inventarga o'tadi)
    static void wearElytra(Minecraft mc) {
        if (elytraWorn(mc)) return;
        int i = findElytraSlot(mc);
        if (i < 0) return;
        int cid = mc.player.inventoryMenu.containerId;
        mc.gameMode.handleInventoryMouseClick(cid, menuSlot(i), 0, ClickType.PICKUP, mc.player);
        mc.gameMode.handleInventoryMouseClick(cid, 6, 0, ClickType.PICKUP, mc.player);
        mc.gameMode.handleInventoryMouseClick(cid, menuSlot(i), 0, ClickType.PICKUP, mc.player);
    }

    static void elytraOff(String why) {
        elytraOn = false;
        flyPhase = 0;
        msg(why);
    }

    static int rocketSlot(Minecraft mc) {
        for (int i = 0; i < 36; i++) {
            if (mc.player.getInventory().getItem(i).getItem() == Items.FIREWORK_ROCKET) return i;
        }
        return -1;
    }

    // Firework raketani qo'lga olish
    static boolean prepRocket(Minecraft mc) {
        if (mc.player.getMainHandItem().getItem() == Items.FIREWORK_ROCKET) return true;
        int idx = rocketSlot(mc);
        if (idx < 0) return false;
        int sel = mc.player.getInventory().getSelectedSlot();
        if (idx < 9) mc.player.getInventory().setSelectedSlot(idx);
        else swapInv(mc, idx, sel);
        return true;
    }

    static void useRocket(Minecraft mc) {
        if (!prepRocket(mc)) return;
        mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND);
        mc.player.swing(InteractionHand.MAIN_HAND);
    }

    // Yerdan pastga qancha blok bo'sh (maksimum 48)
    static int groundDist(Minecraft mc) {
        for (int d = 1; d <= 48; d++) {
            if (!mc.level.noCollision(mc.player, mc.player.getBoundingBox().move(0, -d, 0))) return d - 1;
        }
        return 48;
    }

    // true qaytarsa, bu tickni elytra boshqardi (yurish kodi o'tkazib yuboriladi)
    static boolean tickFly(Minecraft mc) {
        LocalPlayer p = mc.player;
        double[] tgt = curTarget;
        double dx = tgt[0] - p.getX();
        double dz = tgt[2] - p.getZ();
        double hd = Math.sqrt(dx * dx + dz * dz);
        float yaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);

        if (p.isFallFlying()) {
            if (!wasGliding) {
                flyStartY = p.getY();
                msg("Elytra: uchmoqda");
            }
            wasGliding = true;
            flyPhase = 0;
            stopKeys(mc);
            if (fireCool > 0) fireCool--;
            Vec3 v = p.getDeltaMovement();
            double speed = Math.sqrt(v.x * v.x + v.z * v.z);
            double above = p.getY() - (tgt[1] + 1.0);
            boolean haveRocket = rocketSlot(mc) >= 0;
            boolean near = hd < arriveDist() + 3.0;
            boolean landing = near || (above > 0 && hd < above * 5.0 + 14.0);
            float pitch;
            if (!clear(mc, p.getYRot(), 8.0)) {
                pitch = near ? 65f : -45f; // to'siq: yuqoriga ko'tarilish yoki qo'nish
            } else if (landing) {
                pitch = (float) Math.toDegrees(Math.atan2(Math.max(above, 1.0), hd));
                pitch = near ? 65f : Math.max(10f, Math.min(65f, pitch));
            } else if (haveRocket) {
                double want = Math.max(flyStartY, tgt[1]) + 22.0; // kerakli balandlik
                pitch = p.getY() < want - 3 ? -40f : (p.getY() > want + 6 ? 12f : -4f);
                if (speed < 0.5) pitch = 20f;
            } else if (speed < 0.8) {
                pitch = 25f; // tezlik olish
            } else if (speed > 1.3) {
                pitch = -12f; // tezlikni balandlikka aylantirish
            } else {
                pitch = 6f;
            }
            if (haveRocket && !landing && fireCool == 0 && speed < 1.1) {
                useRocket(mc);
                fireCool = 14;
            }
            p.setYRot(approach(p.getYRot(), yaw, 12f));
            p.setXRot(approach(p.getXRot(), pitch, 8f));
            return true;
        }

        if (wasGliding) { // qo'nib bo'ldi
            wasGliding = false;
            flyPhase = 0;
            flyFails = 0;
            flyCool = 5;
        }

        if (flyPhase == 0) {
            if (flyCool > 0) {
                flyCool--;
                return false;
            }
            boolean direct = route.size() == 1 && avoidDir == 0;
            if (!direct || hd < FLY_MIN_DIST || flyFails >= 4 || flyTakeoffs >= 40
                    || !p.onGround() || p.isInWater() || !elytraWorn(mc) || findLoot(mc) != null) {
                return false;
            }
            // yo'nalishga burilib yugurib, sakraymiz
            prepRocket(mc);
            p.setYRot(approach(p.getYRot(), yaw, 40f));
            p.setXRot(approach(p.getXRot(), 10f, 15f));
            boolean aligned = Math.abs(Mth.wrapDegrees(yaw - p.getYRot())) < 12f;
            mc.options.keyUp.setDown(true);
            mc.options.keySprint.setDown(true);
            if (aligned) {
                mc.options.keyJump.setDown(true); // 1-sakrash
                flyPhase = 1;
                flyTick = 0;
                flyTakeoffs++;
            } else {
                mc.options.keyJump.setDown(false);
            }
            return true;
        }

        mc.options.keyUp.setDown(true);
        mc.options.keySprint.setDown(true);
        p.setYRot(approach(p.getYRot(), yaw, 40f));
        flyTick++;
        if (flyPhase == 1) {
            mc.options.keyJump.setDown(false); // tugmani qo'yib yuboramiz
            if (!p.onGround() && p.getDeltaMovement().y < 0.0) {
                flyPhase = 2; // havoda tushayotganda ikkinchi marta bosamiz
                flyTick = 0;
            } else if (flyTick > 12) {
                flyFails++;
                msg("Elytra: sakrash ishlamadi (" + flyFails + ")");
                flyPhase = 0;
                flyCool = 10;
            }
        } else if (flyPhase == 2) {
            mc.options.keyJump.setDown(true); // 2-sakrash: uchish boshlanadi
            flyPhase = 3;
            flyTick = 0;
        } else {
            mc.options.keyJump.setDown(false);
            if (flyTick > 6) { // uchmadi
                flyFails++;
                msg("Elytra: ochilmadi (" + flyFails + ")");
                flyPhase = 0;
                flyCool = 20;
            }
        }
        return true;
    }

    // ---------- keraksiz itemlarni tashlash ----------
    static final boolean DROP_JUNK = true;
    static final Item[] JUNK_DEFAULT = {
            Items.LEATHER_HELMET, Items.LEATHER_CHESTPLATE, Items.LEATHER_LEGGINGS, Items.LEATHER_BOOTS,
            Items.COBBLESTONE, Items.STONE_AXE, Items.STONE_SWORD, Items.WOODEN_PICKAXE};
    static final List<Item> JUNK = new ArrayList<>();
    static String junkStatus = "Item nomini yozing (masalan: snow_block)";
    static int junkPage = 0;

    static String idOf(Item it) {
        return BuiltInRegistries.ITEM.getKey(it).toString();
    }

    static String shortId(Item it) {
        String id = idOf(it);
        return id.startsWith("minecraft:") ? id.substring(10) : id;
    }

    // "snow_block" yoki "minecraft:snow_block" -> Item (topilmasa null)
    static Item parseItem(String raw) {
        String n = raw.trim().toLowerCase().replace(' ', '_');
        if (n.isEmpty()) return null;
        if (!n.contains(":")) n = "minecraft:" + n;
        for (Item it : BuiltInRegistries.ITEM) {
            if (it != Items.AIR && idOf(it).equals(n)) return it;
        }
        return null;
    }

    // Mod o'zi ishlatadigan itemlar axlatga qo'shilmasin
    static boolean isProtected(Item it) {
        return in(it, ALL) || it == Items.ENDER_CHEST || idOf(it).endsWith("shulker_box");
    }

    static Path junkFile() {
        return FabricLoader.getInstance().getConfigDir().resolve("autotrade_junk.txt");
    }

    static void saveJunk() {
        try {
            List<String> lines = new ArrayList<>();
            for (Item it : JUNK) lines.add(idOf(it));
            Files.write(junkFile(), lines, StandardCharsets.UTF_8);
        } catch (IOException e) {
            // saqlab bo'lmadi: ro'yxat xotirada qoladi
        }
    }

    static void loadJunk() {
        JUNK.clear();
        try {
            Path f = junkFile();
            if (Files.exists(f)) {
                for (String line : Files.readAllLines(f, StandardCharsets.UTF_8)) {
                    Item it = parseItem(line);
                    if (it != null && !JUNK.contains(it) && !isProtected(it)) JUNK.add(it);
                }
                return;
            }
        } catch (IOException e) {
            JUNK.clear();
        }
        for (Item it : JUNK_DEFAULT) JUNK.add(it);
        saveJunk();
    }

    static String addJunk(String raw) {
        Item it = parseItem(raw);
        if (it == null) return "Topilmadi: " + raw.trim();
        if (isProtected(it)) return "Bu item mod uchun kerak: " + shortId(it);
        if (JUNK.contains(it)) return "Allaqachon bor: " + shortId(it);
        JUNK.add(it);
        saveJunk();
        return "Qo'shildi: " + shortId(it);
    }

    static int junkPhase = 0, junkTick = 0, junkCooldown = 0;
    static float junkYaw = 0f;

    static boolean isJunk(ItemStack s) {
        return !s.isEmpty() && JUNK.contains(s.getItem());
    }

    // Asosiy inventar (0..35) ichidan birinchi keraksiz item slotini topadi
    static int findJunkSlot(Minecraft mc) {
        for (int i = 0; i < 36; i++) {
            if (isJunk(mc.player.getInventory().getItem(i))) return i;
        }
        return -1;
    }

    static void beginJunk(Minecraft mc) {
        stopKeys(mc);
        float yaw = mc.player.getYRot();
        // avval o'ng tomon, yo'l yopiq bo'lsa chap tomon
        float side = clear(mc, yaw + 90f, 2.0) ? 90f : (clear(mc, yaw - 90f, 2.0) ? -90f : 90f);
        junkYaw = yaw + side;
        junkPhase = 0;
        junkTick = 0;
        state = ST_JUNK;
        msg("Keraksiz item tashlanmoqda");
    }

    static void tickJunk(Minecraft mc) {
        stopKeys(mc);
        if (screenBlocks(mc)) return;
        junkTick++;
        if (junkPhase == 0) { // yon tomonga burilish
            mc.player.setYRot(approach(mc.player.getYRot(), junkYaw, 40f));
            mc.player.setXRot(approach(mc.player.getXRot(), 0f, 20f));
            boolean ok = Math.abs(Mth.wrapDegrees(junkYaw - mc.player.getYRot())) < 3f;
            if (ok || junkTick > 20) {
                junkPhase = 1;
                junkTick = 0;
            }
            return;
        }
        if (junkTick % 3 != 0) return; // tashlashlar orasida kichik pauza
        int slot = findJunkSlot(mc);
        if (slot < 0 || junkTick > 150) {
            // tugadi (yoki server tashlatmadi): yurishni davom ettirish
            if (slot >= 0) junkCooldown = 200;
            state = WALK;
            return;
        }
        // THROW, button 1 = butun stakni tashlash
        mc.gameMode.handleInventoryMouseClick(mc.player.inventoryMenu.containerId,
                menuSlot(slot), 1, ClickType.THROW, mc.player);
    }

    // ---------- yordamchi ----------
    // Xabarlar chatga emas, ekran o'rtasida, nishonning tagida chiqadi (oxirgi 3 tasi, 4 soniya)
    static final List<String> HUD_TEXT = new ArrayList<>();
    static final List<Long> HUD_UNTIL = new ArrayList<>();
    static final int HUD_MAX = 3;
    static final long HUD_MS = 4000;

    static void msg(String s) {
        long now = System.currentTimeMillis();
        synchronized (HUD_TEXT) {
            HUD_TEXT.add(s);
            HUD_UNTIL.add(now + HUD_MS);
            while (HUD_TEXT.size() > HUD_MAX) {
                HUD_TEXT.remove(0);
                HUD_UNTIL.remove(0);
            }
        }
    }

    static void renderHud(GuiGraphics graphics, DeltaTracker tracker) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.font == null) return;
        long now = System.currentTimeMillis();
        int cx = graphics.guiWidth() / 2;
        int y = graphics.guiHeight() / 2 + 14; // nishonning tagida
        synchronized (HUD_TEXT) {
            while (!HUD_UNTIL.isEmpty() && HUD_UNTIL.get(0) < now) {
                HUD_TEXT.remove(0);
                HUD_UNTIL.remove(0);
            }
            int maxW = graphics.guiWidth() - 16;
            for (int i = 0; i < HUD_TEXT.size(); i++) {
                String t = HUD_TEXT.get(i);
                while (t.length() > 3 && mc.font.width(t) > maxW) t = t.substring(0, t.length() - 1);
                graphics.drawCenteredString(mc.font, t, cx, y + i * 11, 0xFFFFFFFF);
            }
        }
    }

    static void stopKeys(Minecraft mc) {
        mc.options.keyUp.setDown(false);
        mc.options.keyJump.setDown(false);
        mc.options.keySprint.setDown(false);
        mc.options.keyLeft.setDown(false);
        mc.options.keyRight.setDown(false);
        mc.options.keyDown.setDown(false);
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

    // Shu itemdan inventarga nechtasi sig'adi (RESERVE_SLOTS ta bo'sh slot doim qoladi)
    static int room(Minecraft mc, ItemStack proto) {
        int max = proto.getMaxStackSize();
        int r = 0;
        int empty = 0;
        for (int i = 0; i < 36; i++) {
            ItemStack s = mc.player.getInventory().getItem(i);
            if (s.isEmpty()) empty++;
            else if (ItemStack.isSameItemSameComponents(s, proto)) r += Math.max(0, max - s.getCount());
        }
        r += Math.max(0, empty - RESERVE_SLOTS) * max;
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
        if (s == 2 && unpackFrom != null) { // tier uchun: 1 ultra -> 32 super, 1 super -> 32 comprest
            return ai == unpackFrom && a.getCount() == 1 && ri == prevOf(unpackFrom) && res.getCount() == 32;
        }
        if (s == 0) return in(ai, BLOCKS) && !in(ri, BLOCKS);
        if (s == 1) return in(ai, RAWS) && ri == SHARD;
        return a.getCount() == 32 && nextOf(ai) != null && ri == nextOf(ai);
    }

    static boolean hasCost(Minecraft mc, MerchantOffer o) {
        return count(mc, o.getCostA().getItem()) >= o.getCostA().getCount();
    }

    static boolean hasWork(Minecraft mc, int s) {
        if (s == 0) return count(mc, BLOCKS) > 0 && room(mc, new ItemStack(Items.DIAMOND)) >= 9;
        if (s == 1) return count(mc, RAWS) > 0 && room(mc, new ItemStack(SHARD)) >= 6;
        return count(mc, SHARD) >= 32 || count(mc, COMPREST) >= 32 || count(mc, SUPER) >= 32;
    }

    // Keyingi villager: avval oxiriga yaqin (crystal, comprest), keyin block. O'zini ketma-ket tanlamaydi.
    static int pickNext(Minecraft mc, int last) {
        int[] order = {1, 2, 0};
        for (int s : order) {
            if (s != last && hasWork(mc, s)) return s;
        }
        if (last >= 0 && last < N && hasWork(mc, last)) return last;
        return -1;
    }

    static boolean coordsSet() {
        for (int s = 0; s < N; s++) {
            if (STATIONS[s][0] == 0 && STATIONS[s][1] == 0 && STATIONS[s][2] == 0) return false;
        }
        return true;
    }

    static boolean echSet() {
        return ECH[0] != 0 || ECH[1] != 0 || ECH[2] != 0;
    }

    static boolean isShulker(ItemStack s) {
        if (s.isEmpty()) return false;
        if (s.getItem() instanceof BlockItem bi) {
            return bi.getBlock() instanceof ShulkerBoxBlock;
        }
        return false;
    }

    // Faqat ombor/shulker/villager oynalari "band" hisoblanadi. Chat, inventar (E), ESC va sozlamalar
    // oynalari ochiq tursa ham mod ishlashda davom etadi.
    // Ochiq ombor/savdo menyusi bormi (oyna ko'rinib turgan bo'lsa ham, yashirilgan bo'lsa ham)
    static boolean screenBlocks(Minecraft mc) {
        AbstractContainerMenu m = curMenu(mc);
        return m != null && mc.player != null && m != mc.player.inventoryMenu;
    }

    static boolean isContainerScreen(Minecraft mc) {
        return screenBlocks(mc) && !(curMenu(mc) instanceof MerchantMenu);
    }

    // Fon rejimi (MultiAFK fon akkaunti) va ESC/chat ochiq paytida oyna ko'rsatilmaydi:
    // menyu o'yinchining o'zidan (containerMenu) olinadi
    static boolean bg = false;
    static boolean bgRun = false; // fon akkaunt uchun dvigatel ishlayapti (asosiy tick uni o'tkazib yuboradi)

    static AbstractContainerMenu curMenu(Minecraft mc) {
        if (!bg && mc.screen instanceof AbstractContainerScreen<?> s) return s.getMenu();
        if (mc.player != null && mc.player.containerMenu != mc.player.inventoryMenu) {
            return mc.player.containerMenu;
        }
        return null;
    }

    // Dvigatel tick ichidami (foydalanuvchi bosgan tugmalar bu vaqtda ishlamaydi)
    static boolean inEngine = false;

    /**
     * Mixin chaqiradi (Minecraft.setScreen boshida). true = oyna almashtirilmasin.
     * Foydalanuvchi ESC/chat/menyuda bo'lsa: dvigatel ochgan ombor/savdo oynasi ochilmaydi
     * va dvigatel o'z closeContainer() i bilan ularni yopib yubormaydi.
     */
    public static boolean holdScreen(net.minecraft.client.gui.screens.Screen next) {
        if (!running) return false;
        Minecraft mc = Minecraft.getInstance();
        net.minecraft.client.gui.screens.Screen cur = mc.screen;
        if (cur == null || cur instanceof AbstractContainerScreen<?>) return false;
        if (next == null) return inEngine;
        return next instanceof AbstractContainerScreen<?>
                && !(next instanceof net.minecraft.client.gui.screens.inventory.InventoryScreen);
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

    // Nuqtaga silliq qarash. Qarab bo'lsa true
    static boolean lookAtPoint(Minecraft mc, double x, double y, double z, float step) {
        Vec3 eye = mc.player.getEyePosition();
        double dx = x - eye.x;
        double dy = y - eye.y;
        double dz = z - eye.z;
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

    static double arriveDist() {
        return destId == 3 ? 2.5 : 2.0;
    }

    // Yerda yotgan rudalar / itemlar (zanjirga tegishli), yaqin bo'lsa
    static ItemEntity findLoot(Minecraft mc) {
        AABB box = mc.player.getBoundingBox().inflate(9.0, 4.0, 9.0);
        List<ItemEntity> list = mc.level.getEntitiesOfClass(ItemEntity.class, box);
        ItemEntity best = null;
        double bd = 1e9;
        for (ItemEntity e : list) {
            ItemStack st = e.getItem();
            if (st.isEmpty() || !in(st.getItem(), ALL)) continue;
            if (ignored.contains(e.getId())) continue;
            if (room(mc, st) <= 0) continue;
            double d = e.distanceToSqr(mc.player);
            if (d < bd) {
                bd = d;
                best = e;
            }
        }
        return best;
    }

    static BlockPos findEnderChest(Minecraft mc) {
        BlockPos base = mc.player.blockPosition();
        BlockPos best = null;
        double bd = 1e9;
        for (int x = -4; x <= 4; x++) {
            for (int y = -2; y <= 3; y++) {
                for (int z = -4; z <= 4; z++) {
                    BlockPos p = base.offset(x, y, z);
                    if (mc.level.getBlockState(p).is(Blocks.ENDER_CHEST)) {
                        double d = p.distSqr(base);
                        if (d < bd) {
                            bd = d;
                            best = p;
                        }
                    }
                }
            }
        }
        return best;
    }

    // ---------- boshqaruv ----------
    static void goToPoint(Minecraft mc, double[] target, int id, int arrive) {
        destId = id;
        arriveState = arrive;
        curTarget = target;
        walkKey = (curLoc + 1) * 10 + id;
        state = WALK;
        walkTicks = 0;
        blockTicks = 0;
        avoidDir = 0;
        avoidTicks = 0;
        clearCount = 0;
        lootTicks = 0;
        lootDetours = 0;
        flipped = false;
        route = new ArrayList<>();
        List<double[]> l = learned.get(walkKey);
        if (l != null) route.addAll(l);
        route.add(target);
        routeIdx = 0;
        flyTakeoffs = 0;
        flyFails = 0;
        flyPhase = 0;
    }

    static void resumeWalk(Minecraft mc) {
        state = WALK;
        walkTicks = 0;
        blockTicks = 0;
        avoidDir = 0;
        avoidTicks = 0;
        clearCount = 0;
        lootTicks = 0;
        flipped = false;
        route = new ArrayList<>();
        route.add(curTarget);
        routeIdx = 0;
    }

    static void goTo(Minecraft mc, int s) {
        station = s;
        sigBefore = signature(mc);
        msg("-> " + NAMES[s]);
        goToPoint(mc, STATIONS[s], s, OPEN);
    }

    static void start() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        mineHere = false;
        if (!coordsSet()) {
            msg("Avval menyuda 3 ta vileger koordinatasini kiriting");
            return;
        }
        if (elytraOn) {
            if (!hasElytra(mc)) elytraOff("Elytra yo'q ekan, funksiya o'chdi");
            else wearElytra(mc);
        }
        ignored.clear();
        shChestTried.clear();
        curLoc = -1;
        smode = SM_BLOCKS;
        running = true;
        msg("AutoTrade: YONDI");
        if (invOn && invLeftover(mc) > 0) {
            beginInv(mc);
            return;
        }
        int first = pickNext(mc, -1);
        if (first >= 0) goTo(mc, first);
        else noWork(mc);
    }

    static void stop(String why) {
        tierJob = false;
        tierWantUnpack = false;
        invTierOnly = false;
        unpackFrom = null;
        unpackLeft = 0;
        unpackQueue.clear();
        mineHere = false;
        mineHereHop = false;
        customRuns = -1;
        customMine = null;
        smode = SM_BLOCKS;
        mineTarget = null;
        flyPhase = 0;
        wasGliding = false;
        junkCooldown = 0;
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
        if (tierJob && (station == TIER_ST || unpackFrom != null)) {
            tierAfterVisit(mc);
            return;
        }
        if (signature(mc) == sigBefore) {
            stop(spaceFull ? "inventar to'ldi" : "o'zgarish bo'lmadi");
            return;
        }
        int next = pickNext(mc, station);
        if (next >= 0) goTo(mc, next);
        else noWork(mc);
    }

    // ---------- ombor ----------
    static void noWork(Minecraft mc) {
        if (tierShouldRun(mc)) {
            beginTierJob(mc);
            return;
        }
        if (count(mc, BLOCKS) > 0 || count(mc, RAWS) > 0) {
            stop("inventarda joy yo'q");
            return;
        }
        beginStorage(mc);
    }

    static void beginStorage(Minecraft mc) {
        smode = SM_BLOCKS;
        beginStorage(mc, "Block qolmadi: /team echest");
    }

    static void beginStorage(Minecraft mc, String text) {
        state = STORAGE;
        sst = SS_CMD;
        src = 0;
        t = 0;
        takenStacks = 0;
        shChestTried.clear();
        msg(text);
    }

    static void afterStorage(Minecraft mc) {
        if (smode == SM_TIER) {
            boolean more = takenStacks > 0 && tierPass < 8 && freeSlots(mc) >= 3;
            if (more) {
                tierPass++;
                tierGather(mc);
            } else {
                tierGatherDone(mc);
            }
            return;
        }
        if (smode == SM_INV) {
            if (invLeftover(mc) > 0) {
                if (invPass < 3) { // zirh endi inventarga tushgan bo'lishi mumkin: yana bir marta
                    invPass++;
                    prepInvPass(mc);
                    beginStorage(mc, "Inv: yana bir marta /team echest");
                } else {
                    stop("Inv: hammasini joylab bo'lmadi, ombor to'la (hech narsa tashlanmadi)");
                }
                return;
            }
            if (invTierOnly) {
                tierEnd(mc, tierSummary + " zirhlar enderchestga qo'yildi", true);
                return;
            }
            smode = SM_BLOCKS;
            msg("Inv: inventar bo'shadi");
            int f0 = pickNext(mc, -1);
            if (f0 >= 0) goTo(mc, f0);
            else noWork(mc);
            return;
        }
        if (smode == SM_PICK) {
            if (findPickSlot(mc) >= 0) {
                smode = SM_BLOCKS;
                beginWarp(mc, 0);
            } else {
                stop("Kirka ham, shulker ham yo'q: hammasi ochildi");
            }
            return;
        }
        if (smode == SM_DEPOSIT) {
            smode = SM_BLOCKS;
            if (mineHere) { // warpsiz mine: bloklar joylandi, mine'ga qaytamiz
                if (mineHereWarp >= 0) {
                    warpIdx = mineHereWarp;
                    state = ST_MINER;
                    mst = MS_WARP_WAIT;
                    mtick = 0;
                    String wcmd = cleanCmd(MINER_CMDS[mineHereWarp]);
                    msg("Mine'ga qaytilmoqda: /" + wcmd + " (7 soniya kutiladi)");
                    mc.getConnection().sendCommand(wcmd);
                } else {
                    stop("Bloklar omborga joylandi. Mine'ga o'zingiz qayting (warp koordinatasi kiritilmagan)");
                }
                return;
            }
            if (customRuns > 0) { // maxsus bloklar bilan bitta mine'ga tushish tugadi
                customRuns--;
                if (customRuns == 0) {
                    customRuns = -1;
                    customMine = null;
                    msg("Maxsus mine tugadi: endi o'zimiznikidek davom etadi");
                }
            }
            int f = pickNext(mc, -1);
            if (f >= 0) goTo(mc, f);
            else noWork(mc);
            return;
        }
        int first = pickNext(mc, -1);
        if (first < 0) {
            if (count(mc, BLOCKS) == 0) storageFail(mc, "blok topilmadi");
            else stop("blok topilmadi yoki joy yo'q");
            return;
        }
        goTo(mc, first);
    }

    static void gotoEnderchest(Minecraft mc) {
        if (isContainerScreen(mc)) mc.player.closeContainer();
        if (!echSet()) {
            storageFail(mc, "blok yo'q, enderchest koordinatasi kiritilmagan");
            return;
        }
        src = 1;
        takenStacks = 0;
        shChestTried.clear();
        sst = SS_OPEN_EC;
        t = 0;
        msg("-> Enderchest");
        goToPoint(mc, ECH, 3, STORAGE);
    }

    static int menuSlot(int invIndex) {
        return invIndex < 9 ? 36 + invIndex : invIndex;
    }

    // sandiq oynasida inventar slotining indeksi
    static int menuIndexOfInv(int cs, int invIndex) {
        return invIndex >= 9 ? cs + (invIndex - 9) : cs + 27 + invIndex;
    }

    static void swapInv(Minecraft mc, int invIndex, int hotbar) {
        mc.gameMode.handleInventoryMouseClick(mc.player.inventoryMenu.containerId,
                menuSlot(invIndex), hotbar, ClickType.SWAP, mc.player);
    }

    static int findBlockSlot(AbstractContainerMenu menu, int cs) {
        for (int pass = 0; pass < 2; pass++) {
            for (int i = 0; i < cs; i++) {
                ItemStack st = menu.getSlot(i).getItem();
                if (st.isEmpty()) continue;
                Item it = st.getItem();
                if (pass == 0 && (it == Items.DIAMOND_BLOCK || it == Items.EMERALD_BLOCK)) return i;
                if (pass == 1 && in(it, BLOCKS)) return i;
            }
        }
        return -1;
    }

    static int findShulkerSlot(AbstractContainerMenu menu, int cs) {
        for (int i = 0; i < cs; i++) {
            if (shChestTried.contains(i)) continue;
            if (isShulker(menu.getSlot(i).getItem())) return i;
        }
        return -1;
    }

    // Ochiq oynadan blocklarni olish. -1: davom, 0: block yo'q, 1: block olindi
    static int takeBlocks(Minecraft mc) {
        if (!isContainerScreen(mc)) return 0;
        AbstractContainerMenu menu = curMenu(mc);
        int cs = menu.slots.size() - 36;
        if (cs <= 0) return 0;
        tierScan(mc, menu, cs);
        if (takeWait > 0) {
            takeWait--;
            return -1;
        }
        if (takenStacks < TAKE_BLOCK_STACKS) {
            int idx = findBlockSlot(menu, cs);
            if (idx >= 0 && room(mc, menu.getSlot(idx).getItem()) > 0) {
                mc.gameMode.handleInventoryMouseClick(menu.containerId, idx, 0, ClickType.QUICK_MOVE, mc.player);
                takenStacks++;
                takeWait = 2;
                return -1;
            }
        }
        return takenStacks > 0 ? 1 : 0;
    }

    // Enderchest blokiga qarab, haqiqiy nishon (crosshair) orqali o'ng tugma bosish
    static void openEcStep(Minecraft mc) {
        if (screenBlocks(mc)) return;
        stopKeys(mc);
        t++;
        if (t > 260) {
            stop("enderchest ochilmadi");
            return;
        }
        BlockPos bp = findEnderChest(mc);
        if (bp == null) {
            if (t > 40) stop("enderchest topilmadi");
            return;
        }
        Vec3 c = Vec3.atCenterOf(bp);
        boolean aimed = lookAtPoint(mc, c.x, c.y, c.z, 5f);
        if (!aimed || t % 6 != 0) return;
        BlockHitResult hit = null;
        if (mc.hitResult instanceof BlockHitResult bhr && bhr.getType() == HitResult.Type.BLOCK
                && mc.level.getBlockState(bhr.getBlockPos()).is(Blocks.ENDER_CHEST)) {
            hit = bhr;
        } else if (t > 48) {
            hit = new BlockHitResult(new Vec3(c.x, bp.getY() + 0.87, c.z), Direction.UP, bp, false);
        }
        if (hit != null) {
            mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, hit);
            mc.player.swing(InteractionHand.MAIN_HAND);
        }
    }

    static void tickStorage(Minecraft mc) {
        if (sst == SS_CMD) {
            if (smode == SM_INV && invWait > 0) { // zirh yechilishini kutamiz
                invWait--;
                return;
            }
            mc.getConnection().sendCommand("team echest");
            sst = SS_WAIT_TEAM;
            t = 0;
            return;
        }

        if (sst == SS_WAIT_TEAM) {
            t++;
            if (isContainerScreen(mc)) {
                sst = SS_TAKE;
                t = 0;
                takenStacks = 0;
                takeWait = 3;
                return;
            }
            if (t > 80) gotoEnderchest(mc);
            return;
        }

        if (sst == SS_OPEN_EC) {
            if (isContainerScreen(mc)) {
                sst = SS_TAKE;
                t = 0;
                takenStacks = 0;
                takeWait = 3;
                return;
            }
            openEcStep(mc);
            return;
        }

        // ombor ochiq: avval block, bo'lmasa shulker
        if (sst == SS_TAKE) {
            if (!isContainerScreen(mc)) {
                t++;
                if (t > 30) {
                    if (src == 0) gotoEnderchest(mc);
                    else storageFail(mc, "blok topilmadi");
                }
                return;
            }
            int r = work(mc);
            if (r == -1) return;
            AbstractContainerMenu menu = curMenu(mc);
            int cs = menu.slots.size() - 36;
            if (r == 1) {
                mc.player.closeContainer();
                sst = SS_DONE;
                t = 0;
                return;
            }
            int k = findShulkerSlot(menu, cs);
            if (k < 0) {
                mc.player.closeContainer();
                t = 0;
                if (src == 0) gotoEnderchest(mc);
                else storageFail(mc, "blok ham, shulker ham topilmadi");
                return;
            }
            if (smode != SM_DEPOSIT && smode != SM_INV && room(mc, menu.getSlot(k).getItem()) <= 0) {
                mc.player.closeContainer();
                stop("inventarda joy yo'q");
                return;
            }
            shChestSlot = k;
            shPre.clear();
            for (int i = 0; i < 36; i++) {
                if (isShulker(mc.player.getInventory().getItem(i))) shPre.add(i);
            }
            boolean freeSlot = false;
            for (int i = 0; i < 36; i++) {
                if (mc.player.getInventory().getItem(i).isEmpty()) { freeSlot = true; break; }
            }
            shViaSwap = smode == SM_DEPOSIT || (smode == SM_INV && !freeSlot);
            if (shViaSwap) {
                // inventar to'la bo'lishi mumkin: shulkerni hotbar slotiga almashtiramiz
                int hb = 0;
                for (int i = 0; i < 9; i++) {
                    if (!isShulker(mc.player.getInventory().getItem(i))) {
                        hb = i;
                        break;
                    }
                }
                mc.gameMode.handleInventoryMouseClick(menu.containerId, k, hb, ClickType.SWAP, mc.player);
            } else {
                mc.gameMode.handleInventoryMouseClick(menu.containerId, k, 0, ClickType.QUICK_MOVE, mc.player);
            }
            sst = SS_FIND_SH;
            t = 0;
            return;
        }

        // shulker inventarga tushganini topamiz
        if (sst == SS_FIND_SH) {
            t++;
            if (t < 4) return;
            int found = -1;
            for (int i = 0; i < 36; i++) {
                if (!shPre.contains(i) && isShulker(mc.player.getInventory().getItem(i))) {
                    found = i;
                    break;
                }
            }
            if (found >= 0) {
                shInv = found;
                mc.player.closeContainer();
                sst = SS_EQUIP;
                t = 0;
            } else if (t > 14) {
                shChestTried.add(shChestSlot);
                sst = SS_TAKE;
                t = 0;
                takeWait = 1;
            }
            return;
        }

        // shulkerni 1-slotga olib, qo'lga olamiz
        if (sst == SS_EQUIP) {
            if (screenBlocks(mc)) {
                mc.player.closeContainer();
                return;
            }
            t++;
            if (t < 3) return;
            prevSel = mc.player.getInventory().getSelectedSlot();
            mc.player.getInventory().setSelectedSlot(0);
            shSwapped = shInv != 0;
            if (shSwapped) swapInv(mc, shInv, 0);
            gotBlocks = false;
            sst = SS_SH_WAIT;
            t = 0;
            return;
        }

        // boshni 45 gradus tepaga qaratib, o'ng tugma bosgandek ochamiz (yerga qo'ymaymiz)
        if (sst == SS_SH_WAIT) {
            t++;
            if (isContainerScreen(mc)) {
                sst = SS_SH_TAKE;
                t = 0;
                takenStacks = 0;
                takeWait = 3;
                return;
            }
            if (screenBlocks(mc)) return;
            mc.player.setXRot(approach(mc.player.getXRot(), -45f, 6f));
            if (t > 8 && t % 12 == 0 && Math.abs(mc.player.getXRot() + 45f) < 3f) {
                mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND);
                mc.player.swing(InteractionHand.MAIN_HAND);
            }
            if (t > 100) {
                gotBlocks = false;
                sst = SS_UNEQUIP;
                t = 0;
            }
            return;
        }

        if (sst == SS_SH_TAKE) {
            int r = work(mc);
            if (r == -1) return;
            mc.player.closeContainer();
            gotBlocks = r == 1;
            sst = SS_UNEQUIP;
            t = 0;
            return;
        }

        // shulkerni asl slotiga, tanlangan slotni oldingisiga qaytaramiz
        if (sst == SS_UNEQUIP) {
            if (screenBlocks(mc)) {
                mc.player.closeContainer();
                return;
            }
            t++;
            if (t < 4) return;
            if (shSwapped) swapInv(mc, shInv, 0);
            mc.player.getInventory().setSelectedSlot(prevSel);
            sst = SS_REOPEN;
            t = 0;
            return;
        }

        // omborni qayta ochamiz, shulkerni joyiga qo'yish uchun
        if (sst == SS_REOPEN) {
            if (isContainerScreen(mc)) {
                sst = SS_PUT;
                t = 0;
                putState = 0;
                takeWait = 3;
                return;
            }
            if (screenBlocks(mc)) return;
            if (src == 0) {
                t++;
                if (t == 3 || (t > 3 && t % 60 == 0)) mc.getConnection().sendCommand("team echest");
                if (t > 200) stop("team echest ochilmadi");
            } else {
                openEcStep(mc);
            }
            return;
        }

        // shulkerni olingan slotiga qaytarib qo'yamiz
        if (sst == SS_PUT) {
            if (!isContainerScreen(mc)) {
                t++;
                if (t > 30) stop("omborni qayta ochib bo'lmadi");
                return;
            }
            if (takeWait > 0) {
                takeWait--;
                return;
            }
            AbstractContainerMenu menu = curMenu(mc);
            int cs = menu.slots.size() - 36;
            ItemStack carried = menu.getCarried();

            if (shViaSwap) {
                if (shInv >= 0 && shInv < 9 && isShulker(mc.player.getInventory().getItem(shInv))
                        && shChestSlot >= 0 && shChestSlot < cs) {
                    mc.gameMode.handleInventoryMouseClick(menu.containerId, shChestSlot, shInv, ClickType.SWAP, mc.player);
                }
                shChestTried.add(shChestSlot);
                if (gotBlocks) {
                    mc.player.closeContainer();
                    sst = SS_DONE;
                    t = 0;
                } else {
                    sst = SS_TAKE;
                    t = 0;
                    takenStacks = 0;
                    takeWait = 3;
                }
                return;
            }

            if (putState == 0) {
                int ms = -1;
                if (isShulker(mc.player.getInventory().getItem(shInv))) {
                    ms = menuIndexOfInv(cs, shInv);
                } else {
                    for (int i = 0; i < 36; i++) {
                        if (!shPre.contains(i) && isShulker(mc.player.getInventory().getItem(i))) {
                            ms = menuIndexOfInv(cs, i);
                            break;
                        }
                    }
                }
                if (ms < 0) {
                    putState = 2;
                    return;
                }
                mc.gameMode.handleInventoryMouseClick(menu.containerId, ms, 0, ClickType.PICKUP, mc.player);
                putState = 1;
                takeWait = 1;
                return;
            }

            if (putState == 1) {
                if (carried.isEmpty()) {
                    putState = 2;
                    return;
                }
                int target = shChestSlot;
                if (target < 0 || target >= cs || !menu.getSlot(target).getItem().isEmpty()) {
                    target = -1;
                    for (int i = 0; i < cs; i++) {
                        if (menu.getSlot(i).getItem().isEmpty()) {
                            target = i;
                            break;
                        }
                    }
                }
                if (target < 0) target = findTarget(menu, carried);
                if (target >= 0) {
                    mc.gameMode.handleInventoryMouseClick(menu.containerId, target, 0, ClickType.PICKUP, mc.player);
                }
                putState = 2;
                takeWait = 1;
                return;
            }

            // putState == 2: kursorda qolgan narsa bo'lsa joylaymiz, keyin tugatamiz
            if (!carried.isEmpty()) {
                int tg = findTarget(menu, carried);
                if (tg >= 0) {
                    mc.gameMode.handleInventoryMouseClick(menu.containerId, tg, 0, ClickType.PICKUP, mc.player);
                }
                takeWait = 1;
                return;
            }
            shChestTried.add(shChestSlot);
            if (gotBlocks) {
                mc.player.closeContainer();
                sst = SS_DONE;
                t = 0;
            } else {
                sst = SS_TAKE;
                t = 0;
                takenStacks = 0;
                takeWait = 2;
            }
            return;
        }

        if (sst == SS_DONE) {
            t++;
            if (t >= 6) afterStorage(mc);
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
        if (bailTimer > 0) {
            bailTimer--;
            if (bailTimer == 0 && mc.getConnection() != null) {
                mc.getConnection().getConnection().disconnect(Component.literal("AutoTrade: kutilmagan teleport"));
            }
        }
        if (bailTimer > 0) { // chiqishdan oldingi 3 soniya: hech narsa qilmaydi, auto-javob ham yozmaydi
            if (mc.player != null) stopKeys(mc);
            return;
        }
        tickChat(mc);
        if (!bgRun) { // fon rejimi hozir ishlatilmaydi
            inEngine = true;
            try {
                engineTick(mc);
            } finally {
                inEngine = false;
            }
        }
    }

    // Dvigatel bir tickda: asosiy akkaunt ham, fon akkaunt ham shuni chaqiradi
    static void engineTick(Minecraft mc) {
        if (!running || mc.player == null || mc.level == null || mc.gameMode == null) return;
        if (!bg && replyPending && chatPause && !mc.player.isFallFlying()) { // javob yozilayotganda joyida turadi
            stopKeys(mc);
            return;
        }

        if (state == HELP) {
            tickHelp(mc);
        } else if (state == WALK) {
            tickWalk(mc);
        } else if (state == OPEN) {
            tickOpen(mc);
        } else if (state == TRADE) {
            tickTrade(mc);
        } else if (state == STORAGE) {
            tickStorage(mc);
        } else if (state == ST_JUNK) {
            tickJunk(mc);
        } else if (state == ST_INV) {
            tickInv(mc);
        } else if (state == ST_TIER) {
            tickTierWait(mc);
        } else if (state == ST_MINER) {
            tickMiner(mc);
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
        if (horiz(mc, curTarget) < arriveDist() + 0.3) {
            learned.put(walkKey, new ArrayList<>(rec));
            msg("Yo'l eslab qolindi");
            curLoc = destId;
            state = arriveState;
            t = 0;
        }
    }

    // ===== YURISH =====
    static void tickWalk(Minecraft mc) {
        if (screenBlocks(mc)) {
            stopKeys(mc);
            return;
        }
        if (junkCooldown > 0) junkCooldown--;
        if (DROP_JUNK && junkCooldown == 0 && !mc.player.isFallFlying() && findJunkSlot(mc) >= 0) {
            beginJunk(mc);
            return;
        }
        if (elytraOn) {
            if (!hasElytra(mc)) {
                elytraOff("Elytra yo'q ekan, funksiya o'chdi");
            } else if (tickFly(mc)) {
                return;
            }
        }
        ItemEntity loot = findLoot(mc);
        boolean chase = loot != null;
        double[] c;
        boolean last;
        if (chase) {
            lootTicks++;
            if (lootTicks > 160) {
                ignored.add(loot.getId());
                lootTicks = 0;
                return;
            }
            c = new double[]{loot.getX(), loot.getY(), loot.getZ()};
            last = true;
        } else {
            lootTicks = 0;
            c = route.get(routeIdx);
            last = routeIdx == route.size() - 1;
        }
        double dx = c[0] - mc.player.getX();
        double dz = c[2] - mc.player.getZ();
        double dist = Math.sqrt(dx * dx + dz * dz);
        if (chase) {
            if (dist < 0.7) {
                stopKeys(mc);
                lootTicks += 4;
                return;
            }
        } else if (dist < (last ? arriveDist() : 1.5)) {
            if (last) {
                stopKeys(mc);
                curLoc = destId;
                state = arriveState;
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

    // ===== VILLAGERNI OCHISH (silliq qarab, qo'l qimirlab) =====
    static void tickOpen(Minecraft mc) {
        if (curMenu(mc) instanceof MerchantMenu) {
            state = TRADE;
            ti = 0;
            ph = 0;
            wait = 3;
            pending = 0;
            poll = 0;
            budget = BLOCK_BUDGET;
            spaceFull = false;
            did = false;
            passProgress = false;
            tph = 0;
            tpoll = 0;
            t = 0;
            return;
        }
        if (screenBlocks(mc)) return;
        stopKeys(mc);
        t++;
        if (t > 400) {
            stop("villager topilmadi");
            return;
        }
        // yaqinda yerda ruda/item yotgan bo'lsa, avval shuni olamiz
        if (lootDetours < 6 && findLoot(mc) != null) {
            lootDetours++;
            resumeWalk(mc);
            return;
        }
        Entity v = nearestVillager(mc);
        if (v == null) {
            if (t > 80) stop("villager topilmadi");
            return;
        }
        boolean aimed = lookAtPoint(mc, v.getX(), v.getY() + v.getBbHeight() * 0.6, v.getZ(), 9.0f);
        if (aimed && t % 5 == 0) {
            mc.gameMode.interact(mc.player, v, InteractionHand.MAIN_HAND);
            mc.player.swing(InteractionHand.MAIN_HAND);
        }
    }

    // ===== TRADE =====
    static int findTarget(AbstractContainerMenu menu, ItemStack carried) {
        int total = menu.slots.size();
        int from = total - 36;
        for (int i = from; i < total; i++) {
            ItemStack st = menu.getSlot(i).getItem();
            // to'liq bo'lmagan stakni avval to'ldiramiz (yangi slot egallamaslik uchun)
            if (!st.isEmpty() && ItemStack.isSameItemSameComponents(st, carried)
                    && st.getCount() < st.getMaxStackSize()) {
                return i;
            }
        }
        for (int i = from; i < total; i++) {
            if (menu.getSlot(i).getItem().isEmpty()) return i;
        }
        return -1;
    }

    static void tickTrade(Minecraft mc) {
        if (!(curMenu(mc) instanceof MerchantMenu menu)) {
            state = OPEN;
            t = 0;
            return;
        }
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
        boolean fast = station == 2; // comprest villagerida kutish minimal

        // kursorda qolgan narsa bo'lsa, inventarga joylaymiz (yerga tushmasligi uchun)
        if (!menu.getCarried().isEmpty()) {
            int target = findTarget(menu, menu.getCarried());
            if (target < 0) {
                stop("inventar to'ldi");
                return;
            }
            mc.gameMode.handleInventoryMouseClick(menu.containerId, target, 0, ClickType.PICKUP, mc.player);
            wait = 0;
            return;
        }

        if (station == TIER_ST) {
            tickTierTrade(mc, menu);
            return;
        }

        if (ph == 0) { // keyingi mos trade'ni topish
            if (unpackFrom != null && unpackLeft <= 0) {
                finishVisit(mc);
                return;
            }
            while (ti < size && !(accept(menu.getOffers().get(ti), station)
                    && hasCost(mc, menu.getOffers().get(ti)))) {
                ti++;
            }
            if (ti >= size || (station == 0 && budget <= 0)) {
                // comprest villageri: yangi hosil bo'lgan itemlar uchun qayta aylanish
                if (station == 2 && unpackFrom == null && passProgress && hasWork(mc, 2)) {
                    passProgress = false;
                    ti = 0;
                    return;
                }
                finishVisit(mc);
                return;
            }
            if (fast) {
                // oddiy o'yinchidek: itemlarni avval o'zimizda ko'chiramiz, serverni kutmaymiz
                menu.setSelectionHint(ti);
                menu.tryMoveItems(ti);
                mc.getConnection().send(new ServerboundSelectTradePacket(ti));
                ph = 1;
                poll = 0;
                wait = 0;
            } else {
                mc.getConnection().send(new ServerboundSelectTradePacket(ti));
                ph = 1;
                poll = 0;
                wait = 1;
                return;
            }
        }

        if (ph == 1) { // server kirish slotiga item qo'yishini kutamiz, keyin hisoblaymiz
            MerchantOffer o = menu.getOffers().get(ti);
            ItemStack input = menu.getSlot(0).getItem();
            boolean has = !input.isEmpty() && input.is(o.getCostA().getItem());
            if (!has) {
                poll++;
                if (poll < 10) return;
                ti++;
                ph = 0;
                return;
            }
            did = false;
            int c = o.getCostA().getCount();
            int r = o.getResult().getCount();
            int avail = input.getCount() / c;
            if (avail <= 0) {
                ph = 3;
                return;
            }
            int roomTrades = room(mc, o.getResult()) / r;
            int n = Math.min(avail, roomTrades);
            if (unpackFrom != null) n = Math.min(n, unpackLeft);
            if (station == 0) n = Math.min(n, budget);
            if (n <= 0) {
                if (roomTrades <= 0) spaceFull = true;
                ph = 3;
                return;
            }
            if (station == 0) budget -= n;
            if (unpackFrom != null) unpackLeft -= n;
            did = true;
            if (n == avail) {
                mc.gameMode.handleInventoryMouseClick(menu.containerId, 2, 0, ClickType.QUICK_MOVE, mc.player);
                ph = 3;
                wait = fast ? 0 : 2;
            } else {
                pending = n;
                ph = 2;
            }
            return;
        }

        if (ph == 2) { // bittalab trade (joy yoki limit yetmasa)
            if (pending <= 0 || !menu.getSlot(2).hasItem()) {
                pending = 0;
                ph = 3;
                return;
            }
            mc.gameMode.handleInventoryMouseClick(menu.containerId, 2, 0, ClickType.PICKUP, mc.player);
            pending--;
            wait = fast ? 0 : 1;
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
            wait = fast ? 0 : 1;
        }
    }

    // ---------- kirish nuqtasi ----------
    @Override
    public void onInitializeClient() {
        toggleKey = KeyBindingHelper.registerKeyBinding(new KeyMapping(
                "key.autotrade.toggle", GLFW.GLFW_KEY_V, KeyMapping.Category.MISC));
        menuKey = KeyBindingHelper.registerKeyBinding(new KeyMapping(
                "key.autotrade.menu", GLFW.GLFW_KEY_RIGHT_SHIFT, KeyMapping.Category.MISC));

        loadCoords();
        loadJunk();
        loadMiner();
        loadChat();
        ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
            if (!overlay) CHAT_QUEUE.add(message.getString());
        });
        ClientReceiveMessageEvents.CHAT.register((message, signed, sender, params, ts) ->
                CHAT_QUEUE.add(message.getString()));
        ClientTickEvents.END_CLIENT_TICK.register(mc -> tick(mc));
        HudElementRegistry.attachElementBefore(VanillaHudElements.CHAT,
                Identifier.fromNamespaceAndPath("autotrade", "messages"), ExampleModClient::renderHud);
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) ->
                dispatcher.register(ClientCommandManager.literal("chainedmaxa")
                        .executes(ctx -> {
                            customMine = null;
                            startMineHere();
                            return 1;
                        })
                        .then(ClientCommandManager.argument("bloklar", StringArgumentType.greedyString())
                                .suggests((ctx, builder) -> suggestBlocks(builder))
                                .executes(ctx -> {
                                    runMineCommand(StringArgumentType.getString(ctx, "bloklar"));
                                    return 1;
                                }))));
    }

    // Tab bosilganda blok nomlarini ko'rsatadi (oxirgi yozilayotgan so'z bo'yicha)
    static java.util.concurrent.CompletableFuture<Suggestions> suggestBlocks(SuggestionsBuilder builder) {
        String rem = builder.getRemaining();
        int sp = rem.lastIndexOf(' ');
        String prefix = rem.substring(sp + 1).toLowerCase();
        SuggestionsBuilder b = builder.createOffset(builder.getStart() + sp + 1);
        for (String w : new String[]{"butunlay", "birmarta", "beshmarta"}) {
            if (w.startsWith(prefix)) b.suggest(w);
        }
        for (var id : BuiltInRegistries.BLOCK.keySet()) {
            String full = id.toString();
            String shortName = id.getNamespace().equals("minecraft") ? id.getPath() : full;
            if (shortName.startsWith(prefix) || full.startsWith(prefix)) b.suggest(shortName);
        }
        return b.buildFuture();
    }

    // Rejim so'zi: butunlay = cheksiz, birmarta/ikkimarta/.../beshmarta = shuncha marta mine'ga tushish
    static int modeRuns(String w) {
        switch (w) {
            case "butunlay": return 0;
            case "birmarta": return 1;
            case "ikkimarta": return 2;
            case "uchmarta": return 3;
            case "tortmarta": return 4;
            case "beshmarta": return 5;
            default: return -1;
        }
    }

    // /chainedmaxa [butunlay|birmarta|beshmarta] diamond_block emerald_block
    static void runMineCommand(String text) {
        List<Block> list = new ArrayList<>();
        int runs = -1; // -1 = rejim yozilmagan
        for (String t : text.trim().split("\\s+")) {
            if (t.isEmpty()) continue;
            int mr = modeRuns(t.toLowerCase());
            if (mr >= 0) {
                runs = mr;
                continue;
            }
            String want = t.toLowerCase().contains(":") ? t.toLowerCase() : "minecraft:" + t.toLowerCase();
            Block found = null;
            for (var id : BuiltInRegistries.BLOCK.keySet()) {
                if (id.toString().equals(want)) {
                    found = BuiltInRegistries.BLOCK.getValue(id);
                    break;
                }
            }
            if (found == null) {
                msg("Noma'lum blok: " + t);
                return;
            }
            if (!list.contains(found)) list.add(found);
        }
        if (list.isEmpty() && runs < 0) {
            msg("Blok nomini yozing: /chainedmaxa [butunlay|birmarta|beshmarta] diamond_block emerald_block");
            return;
        }
        customMine = list.isEmpty() ? null : list;
        if (runs >= 1) { // birmarta, beshmarta...: zanjir, keyin o'zimiznikidek
            if (!coordsSet()) {
                customMine = null;
                msg("Avval menyuda 3 ta vileger koordinatasini kiriting");
                return;
            }
            startChainMine(runs);
            return;
        }
        mineHereHop = runs == 0; // butunlay: odam kelsa boshqa mine'ga o'tadi
        customRuns = -1;
        startMineHere();
    }

    // ---------- Menyu ----------
    static int menuTab = 0; // 0 = vileger, 1 = enderchest, 2 = axlatlar, 3 = miner, 4 = chat

    static String fmt(double v) {
        return String.valueOf(Math.round(v * 10.0) / 10.0);
    }

    static void parseInto(EditBox b, double[] arr, int i) {
        if (b == null) return;
        String v = b.getValue().trim().replace(',', '.');
        if (v.isEmpty()) return;
        try {
            arr[i] = Double.parseDouble(v);
        } catch (Exception e) {
            // noto'g'ri qiymat e'tiborsiz qoldiriladi
        }
    }

    static class AutoTradeScreen extends Screen {
        private final EditBox[][] boxes = new EditBox[N][3];
        private final EditBox[] eb = new EditBox[3];
        private final EditBox[] cmdBox = new EditBox[5];
        private final EditBox[] xyzBox = new EditBox[5];
        private EditBox bailBox;
        private final EditBox[] ruleKw = new EditBox[4];
        private final EditBox[] ruleRep = new EditBox[4];
        private EditBox addBox;
        private Button statusBtn;
        private final EditBox[] tierBox = new EditBox[3];
        static final int JROWS = 5;

        AutoTradeScreen() {
            super(Component.literal("AutoTrade"));
        }

        @Override
        public void removed() {
            saveBoxes();
            saveCoords();
            super.removed();
        }

        @Override
        public boolean isPauseScreen() {
            return false;
        }

        private void saveBoxes() {
            if (menuTab == 0) {
                for (int s = 0; s < N; s++) {
                    for (int i = 0; i < 3; i++) {
                        parseInto(boxes[s][i], STATIONS[s], i);
                    }
                }
                for (int i = 0; i < 3; i++) {
                    if (tierBox[i] != null) parseInto(tierBox[i], TIER_POS, i);
                }
                saveCoords();
            } else if (menuTab == 1) {
                for (int i = 0; i < 3; i++) {
                    parseInto(eb[i], ECH, i);
                }
                saveCoords();
            } else if (menuTab == 3) {
                for (int i = 0; i < 5; i++) {
                    if (cmdBox[i] != null) MINER_CMDS[i] = cmdBox[i].getValue().trim();
                    if (xyzBox[i] != null) MINER_XYZ[i] = xyzBox[i].getValue().trim();
                }
                saveMiner();
            } else if (menuTab == 4) {
                if (bailBox != null) bailChat = bailBox.getValue().trim();
                for (int r = 0; r < RULE_PAGE; r++) {
                    int idx = chatPage * RULE_PAGE + r;
                    if (idx < RULES.size() && ruleKw[r] != null && ruleRep[r] != null) {
                        RULES.get(idx)[0] = ruleKw[r].getValue().trim();
                        RULES.get(idx)[1] = ruleRep[r].getValue().trim();
                    }
                }
                saveChat();
            }
        }

        @Override
        protected void init() {
            int cx = this.width / 2;
            String[] hints = {"X", "Y", "Z"};

            String elLabel = elytraMsg != null ? elytraMsg : (elytraOn ? "Elytra: ON" : "Elytra: OFF");
            elytraMsg = null;
            this.addRenderableWidget(Button.builder(Component.literal(elLabel), btn -> {
                Minecraft m = Minecraft.getInstance();
                if (elytraOn) {
                    elytraOn = false;
                } else if (m.player != null && hasElytra(m)) {
                    elytraOn = true;
                } else {
                    elytraMsg = "Elytra yo'q!";
                    msg("Elytra yo'q ekan");
                }
                saveCoords();
                this.rebuildWidgets();
            }).bounds(4, 6, 80, 18).build());

            this.addRenderableWidget(Button.builder(Component.literal(invOn ? "Inv: ON" : "Inv: OFF"), btn -> {
                invOn = !invOn;
                saveMiner();
                this.rebuildWidgets();
            }).bounds(4, 28, 74, 18).build());
            // Muallif: bosilganda Telegram havolasi nusxalanadi (o'zi ochilib ketmaydi)
            this.addRenderableWidget(Button.builder(Component.literal("Telegram"), btn -> {
                Minecraft.getInstance().keyboardHandler.setClipboard("https://t.me/ZXC_MAXA");
                msg("Telegram havolasi nusxalandi: t.me/ZXC_MAXA");
            }).bounds(this.width - 84, 4, 80, 18).build());

            int tabW = Math.max(40, Math.min(62, (this.width - 94) / 5));
            int tx = Math.max(90, cx - (5 * (tabW + 2)) / 2);
            String[] tabNames = {"Vileger", "Ender", "Axlatlar", "Miner", "Chat"};
            for (int ti2 = 0; ti2 < 5; ti2++) {
                final int tabId = ti2;
                this.addRenderableWidget(Button.builder(
                        Component.literal(menuTab == tabId ? "[" + tabNames[tabId] + "]" : tabNames[tabId]), btn -> {
                            saveBoxes();
                            menuTab = tabId;
                            this.rebuildWidgets();
                        }).bounds(tx + tabId * (tabW + 2), 6, tabW, 18).build());
            }

            int by;
            if (menuTab == 0) {
                for (int s = 0; s < N; s++) {
                    int y = 32 + s * 26;
                    for (int i = 0; i < 3; i++) {
                        EditBox b = new EditBox(this.font, cx - 130 + i * 62, y, 58, 20, Component.literal(hints[i]));
                        b.setHint(Component.literal(NAMES[s].substring(0, 1) + hints[i]));
                        b.setMaxLength(12);
                        if (STATIONS[s][0] != 0 || STATIONS[s][1] != 0 || STATIONS[s][2] != 0) {
                            b.setValue(fmt(STATIONS[s][i]));
                        }
                        boxes[s][i] = b;
                        this.addRenderableWidget(b);
                    }
                    final int row = s;
                    this.addRenderableWidget(Button.builder(Component.literal("Joyim"), btn -> {
                        Minecraft mc = Minecraft.getInstance();
                        if (mc.player == null) return;
                        boxes[row][0].setValue(fmt(mc.player.getX()));
                        boxes[row][1].setValue(fmt(mc.player.getY()));
                        boxes[row][2].setValue(fmt(mc.player.getZ()));
                    }).bounds(cx + 60, y, 50, 20).build());
                }
                int ty0 = 32 + N * 26 + 2;
                Button tlabel = Button.builder(Component.literal("Tier uchun vileger:"), btn -> { })
                        .bounds(cx - 130, ty0, 120, 14).build();
                tlabel.active = false;
                this.addRenderableWidget(tlabel);
                int ty1 = ty0 + 16;
                for (int i = 0; i < 3; i++) {
                    EditBox b = new EditBox(this.font, cx - 130 + i * 62, ty1, 58, 20, Component.literal(hints[i]));
                    b.setHint(Component.literal("T" + hints[i]));
                    b.setMaxLength(12);
                    if (tierPosSet()) b.setValue(fmt(TIER_POS[i]));
                    tierBox[i] = b;
                    this.addRenderableWidget(b);
                }
                this.addRenderableWidget(Button.builder(Component.literal("Joyim"), btn -> {
                    Minecraft mc = Minecraft.getInstance();
                    if (mc.player == null) return;
                    tierBox[0].setValue(fmt(mc.player.getX()));
                    tierBox[1].setValue(fmt(mc.player.getY()));
                    tierBox[2].setValue(fmt(mc.player.getZ()));
                }).bounds(cx + 60, ty1, 50, 20).build());
                this.addRenderableWidget(Button.builder(Component.literal(tierOn ? "Tier: ON" : "Tier: OFF"), btn -> {
                    saveBoxes();
                    tierOn = !tierOn;
                    TIER_SEEN.clear();
                    tierScanId = -1;
                    tierLastMsg = "";
                    saveCoords();
                    this.rebuildWidgets();
                }).bounds(cx - 130, ty1 + 24, 120, 18).build());
                by = ty1 + 24 + 22;
            } else if (menuTab == 1) {
                int y = 40;
                for (int i = 0; i < 3; i++) {
                    EditBox b = new EditBox(this.font, cx - 130 + i * 62, y, 58, 20, Component.literal(hints[i]));
                    b.setHint(Component.literal("E" + hints[i]));
                    b.setMaxLength(12);
                    if (echSet()) b.setValue(fmt(ECH[i]));
                    eb[i] = b;
                    this.addRenderableWidget(b);
                }
                this.addRenderableWidget(Button.builder(Component.literal("Joyim"), btn -> {
                    Minecraft mc = Minecraft.getInstance();
                    if (mc.player == null) return;
                    eb[0].setValue(fmt(mc.player.getX()));
                    eb[1].setValue(fmt(mc.player.getY()));
                    eb[2].setValue(fmt(mc.player.getZ()));
                }).bounds(cx + 60, y, 50, 20).build());
                by = 72;
            } else if (menuTab == 2) {
                int pages = Math.max(1, (JUNK.size() + JROWS - 1) / JROWS);
                if (junkPage >= pages) junkPage = pages - 1;
                if (junkPage < 0) junkPage = 0;
                for (int r = 0; r < JROWS; r++) {
                    int idx = junkPage * JROWS + r;
                    if (idx >= JUNK.size()) break;
                    int y = 32 + r * 22;
                    Button lbl = Button.builder(Component.literal(shortId(JUNK.get(idx))), btn -> { })
                            .bounds(cx - 130, y, 200, 20).build();
                    lbl.active = false;
                    this.addRenderableWidget(lbl);
                    final int di = idx;
                    this.addRenderableWidget(Button.builder(Component.literal("X"), btn -> {
                        if (di < JUNK.size()) {
                            junkStatus = "O'chirildi: " + shortId(JUNK.get(di));
                            JUNK.remove(di);
                            saveJunk();
                        }
                        this.rebuildWidgets();
                    }).bounds(cx + 76, y, 54, 20).build());
                }
                int py = 32 + JROWS * 22 + 2;
                this.addRenderableWidget(Button.builder(Component.literal("<"), btn -> {
                    if (junkPage > 0) junkPage--;
                    this.rebuildWidgets();
                }).bounds(cx - 130, py, 40, 18).build());
                Button pg = Button.builder(Component.literal((junkPage + 1) + " / " + pages + "  (" + JUNK.size() + ")"), btn -> { })
                        .bounds(cx - 86, py, 172, 18).build();
                pg.active = false;
                this.addRenderableWidget(pg);
                this.addRenderableWidget(Button.builder(Component.literal(">"), btn -> {
                    if (junkPage < pages - 1) junkPage++;
                    this.rebuildWidgets();
                }).bounds(cx + 90, py, 40, 18).build());

                int ay = py + 24;
                addBox = new EditBox(this.font, cx - 130, ay, 200, 20, Component.literal("item"));
                addBox.setHint(Component.literal("item nomi: snow_block"));
                addBox.setMaxLength(64);
                this.addRenderableWidget(addBox);
                this.addRenderableWidget(Button.builder(Component.literal("Qo'shish"), btn -> {
                    junkStatus = addJunk(addBox.getValue());
                    junkPage = Math.max(0, (JUNK.size() - 1) / JROWS);
                    this.rebuildWidgets();
                }).bounds(cx + 76, ay, 54, 20).build());

                statusBtn = Button.builder(Component.literal(junkStatus), btn -> { })
                        .bounds(cx - 130, ay + 24, 260, 18).build();
                statusBtn.active = false;
                this.addRenderableWidget(statusBtn);
                by = ay + 48;
            } else if (menuTab == 3) {
                for (int i = 0; i < 5; i++) {
                    EditBox cb = new EditBox(this.font, cx - 136, 32 + i * 24, 118, 20, Component.literal("cmd" + (i + 1)));
                    cb.setHint(Component.literal((i + 1) + "-komanda: /warp ..."));
                    cb.setMaxLength(60);
                    cb.setValue(MINER_CMDS[i]);
                    cmdBox[i] = cb;
                    this.addRenderableWidget(cb);
                    EditBox xb = new EditBox(this.font, cx - 14, 32 + i * 24, 104, 20, Component.literal("xyz" + (i + 1)));
                    xb.setHint(Component.literal("x y z"));
                    xb.setMaxLength(40);
                    xb.setValue(MINER_XYZ[i]);
                    xyzBox[i] = xb;
                    this.addRenderableWidget(xb);
                    final int ci = i;
                    this.addRenderableWidget(Button.builder(
                            Component.literal(MINER_ON[i] ? "ON" : "OFF"), btn -> {
                                saveBoxes();
                                MINER_ON[ci] = !MINER_ON[ci];
                                saveMiner();
                                this.rebuildWidgets();
                            }).bounds(cx + 94, 32 + i * 24, 42, 20).build());
                }
                int ty = 32 + 5 * 24 + 2;
                this.addRenderableWidget(Button.builder(
                        Component.literal("Odam: " + (minerWithPeople ? "ON" : "OFF")), btn -> {
                            saveBoxes();
                            minerWithPeople = !minerWithPeople;
                            saveMiner();
                            this.rebuildWidgets();
                        }).bounds(cx - 130, ty, 84, 20).build());
                this.addRenderableWidget(Button.builder(
                        Component.literal("Auto: " + (minerAuto ? "ON" : "OFF")), btn -> {
                            saveBoxes();
                            minerAuto = !minerAuto;
                            saveMiner();
                            this.rebuildWidgets();
                        }).bounds(cx - 42, ty, 84, 20).build());
                this.addRenderableWidget(Button.builder(
                        Component.literal("VIP: " + (vipMine ? "ON" : "OFF")), btn -> {
                            saveBoxes();
                            vipMine = !vipMine;
                            saveMiner();
                            this.rebuildWidgets();
                        }).bounds(cx + 46, ty, 84, 20).build());
                this.addRenderableWidget(Button.builder(Component.literal("Faqat mine (sinash)"), btn -> {
                    saveBoxes();
                    Minecraft.getInstance().setScreen(null);
                    startMinerOnly();
                }).bounds(cx - 130, ty + 24, 128, 20).build());
                this.addRenderableWidget(Button.builder(Component.literal("Mine qil (warpsiz)"), btn -> {
                    saveBoxes();
                    Minecraft.getInstance().setScreen(null);
                    customMine = null;
                    mineHereHop = false;
                    customRuns = -1;
                    startMineHere();
                }).bounds(cx + 2, ty + 24, 128, 20).build());
                by = ty + 50;
            } else {
                bailBox = new EditBox(this.font, cx - 130, 30, 260, 20, Component.literal("bail"));
                bailBox.setHint(Component.literal("Chiqishdan oldin chatga yoziladigan xabar"));
                bailBox.setMaxLength(100);
                bailBox.setValue(bailChat);
                this.addRenderableWidget(bailBox);
                this.addRenderableWidget(Button.builder(
                        Component.literal("Auto javob: " + (chatAuto ? "ON" : "OFF")), btn -> {
                            saveBoxes();
                            chatAuto = !chatAuto;
                            saveChat();
                            this.rebuildWidgets();
                        }).bounds(cx - 130, 52, 128, 20).build());
                this.addRenderableWidget(Button.builder(
                        Component.literal("Yozish pauzasi: " + (chatPause ? "ON" : "OFF")), btn -> {
                            saveBoxes();
                            chatPause = !chatPause;
                            saveChat();
                            this.rebuildWidgets();
                        }).bounds(cx + 2, 52, 128, 20).build());
                int cpages = Math.max(1, (RULES.size() + RULE_PAGE - 1) / RULE_PAGE);
                if (chatPage >= cpages) chatPage = cpages - 1;
                if (chatPage < 0) chatPage = 0;
                for (int r = 0; r < RULE_PAGE; r++) {
                    ruleKw[r] = null;
                    ruleRep[r] = null;
                }
                for (int r = 0; r < RULE_PAGE; r++) {
                    int idx = chatPage * RULE_PAGE + r;
                    if (idx >= RULES.size()) break;
                    int ry = 76 + r * 22;
                    EditBox kb = new EditBox(this.font, cx - 130, ry, 100, 20, Component.literal("kw" + idx));
                    kb.setHint(Component.literal("o'yinchi gapi"));
                    kb.setMaxLength(200);
                    kb.setValue(RULES.get(idx)[0]);
                    ruleKw[r] = kb;
                    this.addRenderableWidget(kb);
                    EditBox rb = new EditBox(this.font, cx - 26, ry, 126, 20, Component.literal("rep" + idx));
                    rb.setHint(Component.literal("sizning gapingiz"));
                    rb.setMaxLength(100);
                    rb.setValue(RULES.get(idx)[1]);
                    ruleRep[r] = rb;
                    this.addRenderableWidget(rb);
                    final int di = idx;
                    this.addRenderableWidget(Button.builder(Component.literal("X"), btn -> {
                        saveBoxes();
                        if (di < RULES.size()) RULES.remove(di);
                        saveChat();
                        this.rebuildWidgets();
                    }).bounds(cx + 104, ry, 26, 20).build());
                }
                int ny = 76 + RULE_PAGE * 22 + 2;
                this.addRenderableWidget(Button.builder(Component.literal("<"), btn -> {
                    saveBoxes();
                    if (chatPage > 0) chatPage--;
                    this.rebuildWidgets();
                }).bounds(cx - 130, ny, 40, 18).build());
                Button cpg = Button.builder(Component.literal("Varoq " + (chatPage + 1) + " / " + cpages), btn -> { })
                        .bounds(cx - 86, ny, 172, 18).build();
                cpg.active = false;
                this.addRenderableWidget(cpg);
                this.addRenderableWidget(Button.builder(Component.literal(">"), btn -> {
                    saveBoxes();
                    if (chatPage < cpages - 1) chatPage++;
                    this.rebuildWidgets();
                }).bounds(cx + 90, ny, 40, 18).build());
                this.addRenderableWidget(Button.builder(Component.literal("Yangi so'z"), btn -> {
                    saveBoxes();
                    RULES.add(new String[]{"", ""});
                    chatPage = (RULES.size() - 1) / RULE_PAGE;
                    this.rebuildWidgets();
                }).bounds(cx - 130, ny + 20, 128, 18).build());
                this.addRenderableWidget(Button.builder(Component.literal("Yangi varoq"), btn -> {
                    saveBoxes();
                    while (RULES.size() % RULE_PAGE != 0) RULES.add(new String[]{"", ""});
                    for (int k = 0; k < RULE_PAGE; k++) RULES.add(new String[]{"", ""});
                    chatPage = (RULES.size() - 1) / RULE_PAGE;
                    this.rebuildWidgets();
                }).bounds(cx + 2, ny + 20, 128, 18).build());
                by = ny + 44;
            }

            this.addRenderableWidget(Button.builder(Component.literal("START"), btn -> {
                saveBoxes();
                Minecraft.getInstance().setScreen(null);
                start();
            }).bounds(cx - 60, by, 55, 20).build());
            this.addRenderableWidget(Button.builder(Component.literal("STOP"), btn -> {
                saveBoxes();
                Minecraft.getInstance().setScreen(null);
                stop("menyudan");
            }).bounds(cx + 5, by, 55, 20).build());
        }
    }
}
