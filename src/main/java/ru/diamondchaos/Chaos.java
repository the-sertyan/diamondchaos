package ru.diamondchaos;

import net.minecraft.ChatFormatting;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.*;
import net.minecraft.sounds.*;
import net.minecraft.stats.Stats;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.BossEvent;
import net.minecraft.world.effect.*;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.event.*;
import net.minecraftforge.event.entity.living.*;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;

import java.util.*;

public class Chaos {
    enum Type { JUMP, SNEAK, STILL, EAT, KILL, BREAK, PLACE, SPRINT, SKY, COBBLE }

    // тип, сколько нужно, секунд, сложность (1-3), текст
    record Task(Type type, int goal, int seconds, int level, String text) {}

    static final List<Task> TASKS = List.of(
        new Task(Type.JUMP, 10, 20, 1, "Прыгни 10 раз"),
        new Task(Type.SNEAK, 5, 15, 1, "Крадись 5 секунд"),
        new Task(Type.EAT, 1, 45, 1, "Съешь что-нибудь"),
        new Task(Type.BREAK, 10, 30, 1, "Сломай 10 блоков"),
        new Task(Type.SKY, 5, 20, 1, "Смотри в небо 5 секунд"),
        new Task(Type.PLACE, 8, 30, 1, "Поставь 8 блоков"),
        new Task(Type.JUMP, 30, 30, 2, "Прыгни 30 раз"),
        new Task(Type.STILL, 10, 18, 2, "Замри на 10 секунд"),
        new Task(Type.BREAK, 30, 45, 2, "Сломай 30 блоков"),
        new Task(Type.SPRINT, 10, 25, 2, "Бегай 10 секунд"),
        new Task(Type.KILL, 2, 60, 2, "Убей 2 монстров"),
        new Task(Type.COBBLE, 16, 60, 2, "Собери 16 булыжника в жертву"),
        new Task(Type.KILL, 5, 90, 3, "Убей 5 монстров"),
        new Task(Type.COBBLE, 48, 90, 3, "Собери 48 булыжника в жертву"),
        new Task(Type.PLACE, 40, 45, 3, "Поставь 40 блоков"),
        new Task(Type.STILL, 25, 35, 3, "Замри на 25 секунд"));

    static final String[] STAGES = {
        "Добудь 8 брёвен", "Скрафти верстак", "Скрафти деревянную кирку",
        "Скрафти каменную кирку", "Скрафти печь", "Переплавь железо",
        "Скрафти железную кирку", "Скрафти щит", "Скрафти весь железный комплект брони",
        "Убей 15 монстров", "Выполни 12 заданий", "Спустись ниже высоты -40",
        "САМ добудь алмазную руду!"};
    static final int FINAL = STAGES.length - 1;

    static class State {
        Task task;
        int progress, ticks, wait = 3600; // первые 3 минуты спокойные
        BlockPos pos;
        final ServerBossEvent bar = new ServerBossEvent(Component.empty(),
            BossEvent.BossBarColor.GREEN, BossEvent.BossBarOverlay.PROGRESS);
    }

    static final Map<UUID, State> STATES = new HashMap<>();
    static final Random R = new Random();

    static CompoundTag data(Player p) {
        CompoundTag root = p.getPersistentData();
        CompoundTag saved = root.getCompound(Player.PERSISTED_NBT_TAG);
        root.put(Player.PERSISTED_NBT_TAG, saved);
        if (!saved.contains("chaos")) saved.put("chaos", new CompoundTag());
        return saved.getCompound("chaos");
    }

    static State state(Player p) { return STATES.computeIfAbsent(p.getUUID(), k -> new State()); }

    static void clear(Player p) {
        State s = STATES.remove(p.getUUID());
        if (s != null) s.bar.removeAllPlayers();
    }

    static void say(ServerPlayer p, String text, ChatFormatting color) {
        p.sendSystemMessage(Component.literal(text).withStyle(color));
    }

    static final Item[] CRAFTS = {Items.CRAFTING_TABLE, Items.WOODEN_PICKAXE, Items.STONE_PICKAXE,
        Items.FURNACE, Items.IRON_INGOT, Items.IRON_PICKAXE, Items.SHIELD,
        Items.IRON_HELMET, Items.IRON_CHESTPLATE, Items.IRON_LEGGINGS, Items.IRON_BOOTS};

    static int crafted(ServerPlayer p, Item i) { return p.getStats().getValue(Stats.ITEM_CRAFTED.get(i)); }
    static boolean made(ServerPlayer p, Item i) { return crafted(p, i) > data(p).getInt(i.getDescriptionId()); }

    static boolean stageDone(ServerPlayer p, int stage) {
        CompoundTag d = data(p);
        return switch (stage) {
            case 0 -> p.getInventory().items.stream().filter(i -> i.is(ItemTags.LOGS)).mapToInt(ItemStack::getCount).sum() >= 8;
            case 1, 2, 3, 4, 5, 6, 7 -> made(p, CRAFTS[stage - 1]);
            case 8 -> made(p, CRAFTS[7]) && made(p, CRAFTS[8]) && made(p, CRAFTS[9]) && made(p, CRAFTS[10]);
            case 9 -> d.getInt("kills") >= 15;
            case 10 -> d.getInt("tasks") >= 12;
            case 11 -> p.getY() < -40;
            default -> false;
        };
    }

    @SubscribeEvent
    public static void tick(TickEvent.PlayerTickEvent e) {
        if (e.phase != TickEvent.Phase.END || !(e.player instanceof ServerPlayer p)) return;
        CompoundTag d = data(p);
        if (!d.getBoolean("on") || !p.isAlive() || p.isCreative() || p.isSpectator()) return;
        State s = state(p);

        if (p.tickCount % 20 == 0) {
            int stage = d.getInt("stage");
            if (stageDone(p, stage)) {
                d.putInt("stage", ++stage);
                say(p, "Этап пройден! Дальше: " + STAGES[stage], ChatFormatting.AQUA);
                p.playNotifySound(SoundEvents.PLAYER_LEVELUP, SoundSource.PLAYERS, 1, 1);
            }
            p.displayClientMessage(Component.literal("Этап " + (stage + 1) + "/" + STAGES.length + ": " + STAGES[stage]), true);
        }

        if (s.task == null) {
            if (--s.wait <= 0) {
                if (R.nextInt(3) == 0) randomEvent(p); else newTask(p);
                s.wait = (p.getY() < 0 ? 600 : 1000) + R.nextInt(600);
            }
            return;
        }

        Task t = s.task;
        switch (t.type) {
            case SNEAK -> { if (p.isShiftKeyDown()) s.progress++; }
            case SPRINT -> { if (p.isSprinting()) s.progress++; }
            case SKY -> { if (p.getXRot() < -70) s.progress++; }
            case STILL -> {
                if (p.blockPosition().equals(s.pos)) s.progress++;
                else { s.progress = 0; s.pos = p.blockPosition(); }
            }
            case COBBLE -> s.progress = p.getInventory().countItem(Items.COBBLESTONE);
            default -> {}
        }
        boolean timed = t.type == Type.SNEAK || t.type == Type.SPRINT || t.type == Type.SKY || t.type == Type.STILL;
        int need = timed ? t.goal * 20 : t.goal;

        if (s.progress >= need) {
            if (t.type == Type.COBBLE)
                p.getInventory().clearOrCountMatchingItems(i -> i.is(Items.COBBLESTONE), t.goal, p.inventoryMenu.getCraftSlots());
            d.putInt("tasks", d.getInt("tasks") + 1);
            say(p, "Задание выполнено! Всего: " + d.getInt("tasks"), ChatFormatting.GREEN);
            endTask(s);
        } else if (--s.ticks <= 0) {
            endTask(s);
            punish(p, t.level);
        } else {
            s.bar.setProgress(s.ticks / (t.seconds * 20f));
            int shown = timed ? s.progress / 20 : s.progress;
            s.bar.setName(Component.literal(t.text + " [" + shown + "/" + t.goal + "] " + (s.ticks / 20) + " с"));
        }
    }

    static void endTask(State s) {
        s.task = null;
        s.bar.removeAllPlayers();
    }

    static void newTask(ServerPlayer p) {
        State s = state(p);
        endTask(s);
        int stage = data(p).getInt("stage");
        int max = stage < 3 ? 1 : stage < 7 ? 2 : 3;
        List<Task> pool = TASKS.stream().filter(t -> t.level <= max).toList();
        Task t = pool.get(R.nextInt(pool.size()));
        s.task = t;
        s.progress = 0;
        s.ticks = t.seconds * 20;
        s.pos = p.blockPosition();
        s.bar.setColor(t.level == 1 ? BossEvent.BossBarColor.GREEN : t.level == 2 ? BossEvent.BossBarColor.YELLOW : BossEvent.BossBarColor.RED);
        s.bar.addPlayer(p);
        say(p, "Задание: " + t.text + (t.level == 3 ? " (провал = СМЕРТЬ!)" : ""), t.level == 3 ? ChatFormatting.RED : ChatFormatting.YELLOW);
        p.playNotifySound(SoundEvents.NOTE_BLOCK_BELL.value(), SoundSource.PLAYERS, 1, 1);
        if (t.type == Type.KILL) for (int i = 0; i < t.goal; i++) spawn(p, EntityType.ZOMBIE);
    }

    static void effect(ServerPlayer p, MobEffect effect, int seconds, int power) {
        p.addEffect(new MobEffectInstance(effect, seconds * 20, power));
    }

    static void punish(ServerPlayer p, int level) {
        say(p, "Задание провалено!", ChatFormatting.RED);
        if (level == 3) p.kill();
        else if (level == 2) {
            effect(p, MobEffects.BLINDNESS, 10, 0);
            effect(p, MobEffects.MOVEMENT_SLOWDOWN, 30, 1);
            spawn(p, EntityType.CREEPER);
        } else {
            effect(p, MobEffects.HUNGER, 20, 1);
            effect(p, MobEffects.WEAKNESS, 30, 0);
        }
    }

    static <T extends Entity> T spawn(ServerPlayer p, EntityType<T> type) {
        ServerLevel level = p.serverLevel();
        BlockPos where = p.blockPosition();
        for (int i = 0; i < 40; i++) {
            BlockPos at = p.blockPosition().offset(R.nextInt(11) - 5, R.nextInt(5) - 2, R.nextInt(11) - 5);
            if (at.distSqr(p.blockPosition()) > 9 && level.isEmptyBlock(at) && level.isEmptyBlock(at.above())
                    && !level.isEmptyBlock(at.below())) { where = at; break; }
        }
        return type.spawn(level, where, MobSpawnType.EVENT);
    }

    static void randomEvent(ServerPlayer p) {
        String name;
        switch (R.nextInt(8)) {
            case 0 -> { name = "Куриный дождь!"; for (int i = 0; i < 15; i++) {
                Entity c = spawn(p, EntityType.CHICKEN);
                if (c != null) c.setPos(c.getX(), c.getY() + 1, c.getZ()); } }
            case 1 -> { name = "К тебе пришёл Геннадий."; Entity c = spawn(p, EntityType.CREEPER);
                if (c != null) c.setCustomName(Component.literal("Геннадий")); }
            case 2 -> { name = "Скользкие руки!"; p.drop(false); }
            case 3 -> { name = "Голова кружится..."; effect(p, MobEffects.CONFUSION, 15, 0); }
            case 4 -> { name = "Засада!"; for (int i = 0; i < 3; i++) spawn(p, EntityType.ZOMBIE); }
            case 5 -> { name = "Гравитация сломалась!"; effect(p, MobEffects.LEVITATION, 3, 0); effect(p, MobEffects.SLOW_FALLING, 10, 0); }
            case 6 -> { name = "Кирка устала."; effect(p, MobEffects.DIG_SLOWDOWN, 30, 0); }
            default -> { name = "Удача! Быстрая копка."; effect(p, MobEffects.DIG_SPEED, 30, 1); }
        }
        say(p, name, ChatFormatting.LIGHT_PURPLE);
    }

    static void count(Object who, Type type) {
        if (who instanceof ServerPlayer p) {
            State s = STATES.get(p.getUUID());
            if (s != null && s.task != null && s.task.type == type) s.progress++;
        }
    }

    @SubscribeEvent public static void jump(LivingEvent.LivingJumpEvent e) { count(e.getEntity(), Type.JUMP); }
    @SubscribeEvent public static void place(BlockEvent.EntityPlaceEvent e) { count(e.getEntity(), Type.PLACE); }

    @SubscribeEvent
    public static void eat(LivingEntityUseItemEvent.Finish e) {
        if (e.getItem().isEdible()) count(e.getEntity(), Type.EAT);
    }

    @SubscribeEvent
    public static void death(LivingDeathEvent e) {
        if (e.getEntity() instanceof ServerPlayer p) clear(p);
        else if (e.getEntity() instanceof Enemy && e.getSource().getEntity() instanceof ServerPlayer p) {
            count(p, Type.KILL);
            CompoundTag d = data(p);
            if (d.getBoolean("on")) d.putInt("kills", d.getInt("kills") + 1);
        }
    }

    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent e) { clear(e.getEntity()); }

    @SubscribeEvent
    public static void mine(BlockEvent.BreakEvent e) {
        if (!(e.getPlayer() instanceof ServerPlayer p)) return;
        count(p, Type.BREAK);
        CompoundTag d = data(p);
        BlockState b = e.getState();
        if (!d.getBoolean("on") || p.isCreative() || !(b.is(Blocks.DIAMOND_ORE) || b.is(Blocks.DEEPSLATE_DIAMOND_ORE))) return;
        if (d.getInt("stage") < FINAL) {
            e.setCanceled(true);
            say(p, "Рано! Сначала пройди все этапы.", ChatFormatting.RED);
        } else if (p.hasCorrectToolForDrops(b)) {
            d.putBoolean("on", false);
            clear(p);
            long sec = (p.level().getGameTime() - d.getLong("start")) / 20;
            say(p, "ПОБЕДА! Алмаз добыт за " + sec / 60 + " мин " + sec % 60 + " с", ChatFormatting.GOLD);
            p.playNotifySound(SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, SoundSource.PLAYERS, 1, 1);
        }
    }

    static int run(ServerPlayer p, String cmd) {
        CompoundTag d = data(p);
        switch (cmd) {
            case "start" -> {
                clear(p);
                for (String key : new ArrayList<>(d.getAllKeys())) d.remove(key);
                for (Item i : CRAFTS) d.putInt(i.getDescriptionId(), crafted(p, i));
                d.putBoolean("on", true);
                d.putLong("start", p.level().getGameTime());
                say(p, "Хаос начался! " + STAGES[0], ChatFormatting.GOLD);
            }
            case "stop" -> { d.putBoolean("on", false); clear(p); say(p, "Хаос на паузе. /chaos resume", ChatFormatting.GRAY); }
            case "resume" -> { d.putBoolean("on", true); say(p, "Хаос продолжается!", ChatFormatting.GOLD); }
            case "status" -> say(p, "Этап: " + STAGES[d.getInt("stage")] + " | заданий: " + d.getInt("tasks") + " | монстров: " + d.getInt("kills"), ChatFormatting.AQUA);
            case "task" -> newTask(p);
            case "event" -> randomEvent(p);
            case "skip" -> d.putInt("stage", Math.min(FINAL, d.getInt("stage") + 1));
        }
        return 1;
    }

    @SubscribeEvent
    public static void commands(RegisterCommandsEvent e) {
        var root = Commands.literal("chaos");
        for (String c : new String[]{"start", "stop", "resume", "status", "task", "event", "skip"}) {
            boolean admin = c.equals("task") || c.equals("event") || c.equals("skip");
            root.then(Commands.literal(c)
                .requires(s -> !admin || s.hasPermission(2))
                .executes(x -> run(x.getSource().getPlayerOrException(), c)));
        }
        e.getDispatcher().register(root);
    }
}
