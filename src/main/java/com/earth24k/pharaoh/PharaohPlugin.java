package com.earth24k.pharaoh;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.RegistryAccess;
import org.bukkit.RegistryKey;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Chest;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.boss.BossBar;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ArmorMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.trim.ArmorTrim;
import org.bukkit.inventory.meta.trim.TrimMaterial;
import org.bukkit.inventory.meta.trim.TrimPattern;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;

import java.time.DayOfWeek;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

/**
 * Pharaoh Ascension — ивент-ивент "Восхождение Фараона".
 * Еженедельный ивент: 6 волн кадавров с медной бронёй,
 * скример между первыми пятью волнами, финальный босс-Фараон
 * и сундуки с наградами: сет слуги Фараона и золото Фараона.
 */
public class PharaohPlugin extends JavaPlugin implements Listener {

    private final Random random = new Random();
    private final List<BukkitTask> tasks = new ArrayList<>();
    private final Set<UUID> activeMobs = new HashSet<>();

    private NamespacedKey eventKey;
    private BossBar bossBar;
    private UUID bossUuid;
    private Location center;
    private boolean running = false;
    private boolean transitioning = false;
    private int wave = 0;
    private long waveDeadline = 0;
    private int reinforcements = 0;
    private boolean eventFailed = false;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        eventKey = new NamespacedKey(this, "pharaoh_event");
        getServer().getPluginManager().registerEvents(this, this);
        loadCenter();
        scheduleNext();
        getLogger().info("Pharaoh Ascension включён. Ивент запланирован: " + getConfig().getString("start-day", "MONDAY") + " в " + getConfig().getInt("start-hour", 20) + ":00 МСК");
    }

    @Override
    public void onDisable() {
        stopEverything(false);
    }

    private void loadCenter() {
        World world = Bukkit.getWorld(getConfig().getString("world", "world"));
        if (world == null) {
            getLogger().warning("Мир '" + getConfig().getString("world", "world") + "' не найден, ивент не сможет стартовать!");
            return;
        }
        center = new Location(world,
                getConfig().getDouble("zone-x", 0.0),
                getConfig().getDouble("zone-y", 64.0),
                getConfig().getDouble("zone-z", 0.0));
    }

    // ==================== ПЛАНИРОВАНИЕ ====================

    private void scheduleNext() {
        try {
            DayOfWeek day = DayOfWeek.valueOf(getConfig().getString("start-day", "MONDAY").toUpperCase(Locale.ROOT));
            int hour = getConfig().getInt("start-hour", 20);
            ZoneId zone = ZoneId.of("Europe/Moscow");
            ZonedDateTime now = ZonedDateTime.now(zone);
            ZonedDateTime next = now.with(TemporalAdjusters.next(day)).withHour(hour).withMinute(0).withSecond(0).withNano(0);
            if (!next.isAfter(now)) {
                next = next.plusWeeks(1);
            }
            long delayTicks = Math.max(20L, ChronoUnit.SECONDS.between(now, next) * 20L);
            tasks.add(new BukkitRunnable() {
                @Override
                public void run() {
                    startEvent();
                }
            }.runTaskLater(this, delayTicks));
            getLogger().info("Следующий запуск ивента: " + next);
        } catch (Exception ex) {
            getLogger().warning("Не удалось запланировать ивент: " + ex.getMessage());
        }
    }

    // ==================== КОМАНДА ====================

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!command.getName().equalsIgnoreCase("pharaoh")) return false;
        if (args.length == 0) {
            sender.sendMessage(ChatColor.GOLD + "Фараон" + ChatColor.GRAY + ": /pharaoh start | /pharaoh stop");
            return true;
        }
        if (args[0].equalsIgnoreCase("start")) {
            if (!sender.hasPermission("pharaoh.admin")) {
                sender.sendMessage(ChatColor.RED + "Нет прав.");
                return true;
            }
            if (running) {
                sender.sendMessage(ChatColor.RED + "Ивент уже идёт!");
                return true;
            }
            startEvent();
            sender.sendMessage(ChatColor.GOLD + "Ивент запущен вручную.");
            return true;
        }
        if (args[0].equalsIgnoreCase("stop")) {
            if (!sender.hasPermission("pharaoh.admin")) {
                sender.sendMessage(ChatColor.RED + "Нет прав.");
                return true;
            }
            stopEverything(true);
            return true;
        }
        return false;
    }

    // ==================== СТАРТ / ФИНАЛ ИВЕНТА ====================

    private void startEvent() {
        if (center == null) loadCenter();
        if (center == null) {
            getLogger().warning("Ивент не запущен: не найден мир из config.yml");
            return;
        }
        running = true;
        eventFailed = false;
        transitioning = false;
        wave = 0;
        reinforcements = 0;
        activeMobs.clear();
        broadcast(ChatColor.DARK_RED + "➤ " + ChatColor.GOLD + "" + ChatColor.BOLD + "Пески дрогнули... Древний Фараон зовёт своих стражей!");
        broadcast(ChatColor.YELLOW + "Место сбора: координаты " + center.getBlockX() + ", " + center.getBlockY() + ", " + center.getBlockZ());
        tasks.add(new BukkitRunnable() {
            @Override
            public void run() {
                nextWave();
            }
        }.runTaskLater(this, 100L));
    }

    private void finishEvent() {
        running = false;
        bossBar = null;
        bossUuid = null;
        broadcast(ChatColor.GOLD + "" + ChatColor.BOLD + "Фараон повержен! Древнее зло усмирено... до следующего раза.");
    }

    private void stopEverything(boolean announce) {
        for (BukkitTask t : tasks) {
            try { t.cancel(); } catch (Exception ignored) {}
        }
        tasks.clear();
        activeMobs.clear();
        running = false;
        transitioning = false;
        wave = 0;
        if (bossBar != null) {
            bossBar.removeAll();
            bossBar = null;
        }
        bossUuid = null;
        if (announce) {
            broadcast(ChatColor.RED + "Ивент 'Восхождение Фараона' остановлен администратором.");
        }
    }

    private void broadcast(String msg) {
        Bukkit.getServer().broadcastMessage(msg);
    }

    // ==================== ВОЛНЫ ====================

    private void nextWave() {
        if (!running) return;
        wave++;
        transitioning = false;
        if (wave > 6) {
            broadcast(ChatColor.GOLD + "Восхождение Фараона завершено.");
            running = false;
            return;
        }
        waveDeadline = System.currentTimeMillis() + (getConfig().getLong("wave-time-seconds", 600) * 1000L);
        if (wave == 6) {
            startBoss();
        } else {
            spawnWaveMobs(wave);
            broadcast(ChatColor.GOLD + "«Волна " + wave + "» — из песков поднимаются стражи Фараона!");
        }
        startChecker();
    }

    private void startChecker() {
        tasks.add(new BukkitRunnable() {
            @Override
            public void run() {
                if (!running) {
                    cancel();
                    return;
                }
                // босс обрабатывается отдельно
                if (wave == 6) {
                    LivingEntity boss = findBoss();
                    if (boss == null) {
                        cancel();
                        return;
                    }
                    AttributeInstance hp = boss.getAttribute(Attribute.MAX_HEALTH);
                    if (bossBar != null && hp != null) {
                        bossBar.setProgress(Math.max(0.0, Math.min(1.0, boss.getHealth() / hp.getValue())));
                    }
                    return;
                }
                if (activeMobs.isEmpty()) {
                    if (!transitioning) {
                        transitioning = true;
                        onWaveCleared();
                    }
                } else if (System.currentTimeMillis() > waveDeadline) {
                    eventFailed = true;
                    onEventFailed();
                    cancel();
                }
            }
        }.runTaskTimer(this, 100L, 100L));
    }

    private void onWaveCleared() {
        broadcast(ChatColor.GOLD + "«Волна " + wave + " пройдена...»");
        if (wave <= 5) {
            if (getConfig().getBoolean("jumpscare-enabled", true)) {
                jumpscare();
            }
            spawnWaveChest();
        }
        if (wave == 5) {
            broadcast(ChatColor.DARK_RED + "Пески трясутся... ОН близко.");
            tasks.add(new BukkitRunnable() {
                @Override
                public void run() {
                    if (running) nextWave();
                }
            }.runTaskLater(this, 20L * 15L));
        } else {
            long rest = getConfig().getLong("wave-rest-seconds", 20) * 20L;
            tasks.add(new BukkitRunnable() {
                @Override
                public void run() {
                    if (running) nextWave();
                }
            }.runTaskLater(this, Math.max(20L, rest)));
        }
    }

    private void onEventFailed() {
        broadcast(ChatColor.DARK_RED + "" + ChatColor.BOLD + "Фараон не пробудится... Стражи растащили ивент по времени.");
        World world = center.getWorld();
        if (world != null) {
            for (int i = 0; i < 8; i++) {
                world.strikeLightningEffect(offset(center, 5));
            }
        }
        stopEverything(false);
    }

    private void spawnWaveMobs(int n) {
        World world = center.getWorld();
        if (world == null) return;
        int count;
        switch (n) {
            case 1: count = 10; break;
            case 2: count = 14; break;
            case 3: count = 18; break;
            case 4: count = 24; break;
            case 5: count = 6; break;
            default: count = 6; break;
        }
        boolean giants = (n == 5);
        for (int i = 0; i < count; i++) {
            Location loc = offset(center, giants ? 4 : 8);
            loc = world.getHighestBlockAt(loc).getLocation().add(0, 1, 0);
            EntityType type;
            if (giants) {
                type = EntityType.GIANT;
            } else if (n == 2) {
                type = (i % 2 == 0) ? EntityType.HUSK : EntityType.SKELETON;
            } else if (n == 3) {
                type = (i % 3 == 0) ? EntityType.DROWNED : EntityType.ZOMBIE;
            } else {
                type = EntityType.HUSK;
            }
            LivingEntity mob = (LivingEntity) world.spawnEntity(loc, type);
            dressMob(mob, n, giants);
        }
    }

    private void dressMob(LivingEntity mob, int waveNum, boolean giant) {
        mob.setCustomName(giant ? ChatColor.RED + "Исполин Фараона" : ChatColor.RED + "Страж Фараона");
        mob.setCustomNameVisible(true);
        mob.setRemoveWhenFarAway(false);
        mob.getPersistentDataContainer().set(eventKey, PersistentDataType.BYTE, (byte) 1);
        activeMobs.add(mob.getUniqueId());

        AttributeInstance scale = mob.getAttribute(Attribute.SCALE);
        if (scale != null) scale.setBaseValue(giant ? 1.0 : 1.2);

        EntityEquipment eq = mob.getEquipment();
        if (eq == null) return;

        ItemStack helmet = copperPiece(Material.COPPER_HELMET);
        ItemStack chest = copperPiece(Material.COPPER_CHESTPLATE);
        ItemStack legs = copperPiece(Material.COPPER_LEGGINGS);
        ItemStack boots = copperPiece(Material.COPPER_BOOTS);
        eq.setHelmet(helmet);
        eq.setChestplate(chest);
        eq.setLeggings(legs);
        eq.setBoots(boots);
        if (waveNum >= 3) {
            eq.setItemInMainHand(ench(new ItemStack(Material.COPPER_SWORD),
                    new Object[]{Enchantment.SHARPNESS, 3, Enchantment.UNBREAKING, 3}));
        }
        if (waveNum >= 4) {
            // усиливаем броню к 4-й волне
            eq.setHelmet(ench(helmet, new Object[]{Enchantment.PROTECTION, 4, Enchantment.UNBREAKING, 4}));
            eq.setChestplate(ench(chest, new Object[]{Enchantment.PROTECTION, 4, Enchantment.UNBREAKING, 4}));
            eq.setLeggings(ench(legs, new Object[]{Enchantment.PROTECTION, 4, Enchantment.UNBREAKING, 4}));
            eq.setBoots(ench(boots, new Object[]{Enchantment.PROTECTION, 4, Enchantment.UNBREAKING, 4, Enchantment.FEATHER_FALLING, 4}));
        }
    }

    private ItemStack copperPiece(Material mat) {
        String name;
        if (mat == Material.COPPER_HELMET) name = ChatColor.ITALIC + "Медный наголовник стража";
        else if (mat == Material.COPPER_CHESTPLATE) name = ChatColor.ITALIC + "Медный панцирь стража";
        else if (mat == Material.COPPER_LEGGINGS) name = ChatColor.ITALIC + "Медные поножи стража";
        else name = ChatColor.ITALIC + "Медные сандалии стража";
        return ench(new ItemStack(mat), new Object[]{Enchantment.PROTECTION, 3, Enchantment.UNBREAKING, 3, Enchantment.THORNS, 2}, name,
                Arrays.asList(ChatColor.GRAY + "Броня стража Фараона, отлитая из медных песков Египта."));
    }

    // ==================== БОСС ====================

    private void startBoss() {
        World world = center.getWorld();
        if (world == null) return;
        Location loc = world.getHighestBlockAt(center).getLocation().add(0, 1, 0);
        LivingEntity boss = (LivingEntity) world.spawnEntity(loc, EntityType.WITHER_SKELETON);
        boss.setCustomName(ChatColor.GOLD + "" + ChatColor.BOLD + "ФАРАОН");
        boss.setCustomNameVisible(true);
        boss.setRemoveWhenFarAway(false);
        boss.getPersistentDataContainer().set(eventKey, PersistentDataType.BYTE, (byte) 1);
        AttributeInstance scale = boss.getAttribute(Attribute.SCALE);
        if (scale != null) scale.setBaseValue(1.6);
        AttributeInstance hp = boss.getAttribute(Attribute.MAX_HEALTH);
        if (hp != null) {
            hp.setBaseValue(300.0);
            boss.setHealth(300.0);
        }
        bossBar = Bukkit.createBossBar(ChatColor.GOLD + "" + ChatColor.BOLD + "Фараон", BarColor.RED, BarStyle.SEGMENTED_10);
        for (Player p : world.getPlayers()) {
            if (p.getLocation().distance(center) < 100) bossBar.addPlayer(p);
        }
        bossUuid = boss.getUniqueId();
        activeMobs.add(bossUuid);

        EntityEquipment eq = boss.getEquipment();
        if (eq != null) {
            eq.setItemInMainHand(ench(new ItemStack(Material.GOLDEN_SWORD),
                    new Object[]{Enchantment.SHARPNESS, 8, Enchantment.FIRE_ASPECT, 2, Enchantment.UNBREAKING, 10, Enchantment.MENDING, 1},
                    ChatColor.GOLD + "" + ChatColor.BOLD + "Скипетр Фараона",
                    Arrays.asList(ChatColor.YELLOW + "Оружие, которым Фараон правил живыми и мёртвыми.")));
        }

        // подкрепления раз в 30 секунд, максимум 12
        tasks.add(new BukkitRunnable() {
            @Override
            public void run() {
                if (!running || findBoss() == null) {
                    cancel();
                    return;
                }
                if (reinforcements >= 12) return;
                LivingEntity b = findBoss();
                if (b == null) return;
                World w = b.getWorld();
                for (int i = 0; i < 4; i++) {
                    Location spawnLoc = offset(b.getLocation(), 6);
                    LivingEntity m = (LivingEntity) w.spawnEntity(spawnLoc, EntityType.HUSK);
                    dressMob(m, 4, false);
                }
                reinforcements += 4;
                b.getWorld().playSound(b.getLocation(), Sound.ENTITY_WITHER_SPAWN, 0.7f, 0.5f);
            }
        }.runTaskTimer(this, 20L * 15L, 20L * 30L));
    }

    private LivingEntity findBoss() {
        if (bossUuid == null) return null;
        Entity e = Bukkit.getEntity(bossUuid);
        if (e instanceof LivingEntity && !e.isDead()) return (LivingEntity) e;
        return null;
    }

    private void onBossDeath() {
        if (bossBar != null) {
            bossBar.removeAll();
            bossBar = null;
        }
        bossUuid = null;
        World world = center.getWorld();
        if (world == null) return;

        Location chestLoc = world.getHighestBlockAt(center).getLocation().add(0, 1, 0);
        chestLoc.getBlock().setType(Material.CHEST);
        Chest chest = (Chest) chestLoc.getBlock().getState();
        fillFinalChest(chest.getInventory());

        broadcast(ChatColor.GOLD + "" + ChatColor.BOLD + "Фараон повержен! Его сокровища погребены в сундуке у арены.");
        goldBeam(chestLoc);
        finishEvent();
    }

    private void fillFinalChest(org.bukkit.inventory.Inventory inv) {
        Random rnd = random;
        // Обычные богатства
        inv.setItem(0, new ItemStack(Material.GOLD_INGOT, 16 + rnd.nextInt(17)));
        inv.setItem(1, new ItemStack(Material.EMERALD, 4 + rnd.nextInt(9)));
        inv.setItem(2, new ItemStack(Material.NETHERITE_SCRAP, 1 + rnd.nextInt(3)));
        inv.setItem(3, new ItemStack(Material.LAPIS_LAZULI, 16 + rnd.nextInt(17)));

        // Сет слуги Фараона: 75% шанс на от 1 до ВСЕХ предметов
        int servantChance = getConfig().getInt("final-servant-chance", 75);
        if (rnd.nextInt(100) < servantChance) {
            List<ItemStack> set = new ArrayList<>();
            set.add(servantPiece(0));
            set.add(servantPiece(1));
            set.add(servantPiece(2));
            set.add(servantPiece(3));
            int howMany = 1 + rnd.nextInt(4); // от 1 до всех 4
            for (int i = 0; i < howMany; i++) {
                inv.setItem(4 + i, set.get(i));
            }
        }

        // Золото Фараона — редкий дроп, 30%
        int pharaohChance = getConfig().getInt("final-pharaoh-chance", 30);
        if (rnd.nextInt(100) < pharaohChance) {
            int slot = 8 + rnd.nextInt(3);
            inv.setItem(slot, pharaohPiece(rnd.nextInt(4)));
        }
    }

    // ==================== СУНДУКИ ====================

    private void spawnWaveChest() {
        World world = center.getWorld();
        if (world == null) return;
        Location loc = world.getHighestBlockAt(offset(center, 5)).getLocation().add(0, 1, 0);
        loc.getBlock().setType(Material.CHEST);
        Chest chest = (Chest) loc.getBlock().getState();
        Random rnd = random;
        chest.getInventory().setItem(0, new ItemStack(Material.GOLD_NUGGET, 8 + rnd.nextInt(16)));
        chest.getInventory().setItem(1, new ItemStack(Material.GOLD_INGOT, 1 + rnd.nextInt(4)));
        chest.getInventory().setItem(2, new ItemStack(Material.EMERALD, 1 + rnd.nextInt(3)));
        if (rnd.nextInt(100) < 3) {
            chest.getInventory().setItem(3, servantPiece(rnd.nextInt(4)));
        }
        if (rnd.nextInt(100) < getConfig().getInt("wave-chest-pharaoh-chance", 1)) {
            chest.getInventory().setItem(4, pharaohPiece(rnd.nextInt(4)));
        }
        world.playSound(loc, Sound.BLOCK_CHEST_OPEN, 1.0f, 1.0f);
    }

    // ==================== ПРЕДМЕТЫ ====================

    private ItemStack ench(ItemStack item, Object[] pairs) {
        return ench(item, pairs, null, null);
    }

    private ItemStack ench(ItemStack item, Object[] pairs, String name, List<String> lore) {
        ItemMeta meta = item.getItemMeta();
        if (meta == null) return item;
        if (name != null) meta.setDisplayName(name);
        if (lore != null) meta.setLore(lore);
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            meta.addEnchant((Enchantment) pairs[i], (Integer) pairs[i + 1], true);
        }
        item.setItemMeta(meta);
        return item;
    }

    /** Золотой трим на броню (материал: золото, узор: snout). */
    private void applyTrim(ItemStack item) {
        ItemMeta meta = item.getItemMeta();
        if (!(meta instanceof ArmorMeta)) return;
        RegistryAccess ra = Bukkit.getRegistryAccess();
        TrimMaterial tm = ra.getRegistry(RegistryKey.TRIM_MATERIAL).get(NamespacedKey.minecraft("gold"));
        TrimPattern tp = ra.getRegistry(RegistryKey.TRIM_PATTERN).get(NamespacedKey.minecraft("snout"));
        if (tm != null && tp != null) {
            ((ArmorMeta) meta).setTrim(new ArmorTrim(ra, tm, tp));
        }
        item.setItemMeta(meta);
    }

    /** Предмет из сета "Одеяние слуги Фараона". part: 0 шлем, 1 нагрудник, 2 штаны, 3 ботинки. */
    private ItemStack servantPiece(int part) {
        String name;
        Material mat;
        Object[] extra = new Object[0];
        switch (part) {
            case 0:
                mat = Material.IRON_HELMET;
                name = ChatColor.GOLD + "Одеяние слуги Фараона" + ChatColor.GRAY + " (шлем)";
                extra = new Object[]{Enchantment.RESPIRATION, 3};
                break;
            case 1:
                mat = Material.IRON_CHESTPLATE;
                name = ChatColor.GOLD + "Одеяние слуги Фараона" + ChatColor.GRAY + " (нагрудник)";
                break;
            case 2:
                mat = Material.IRON_LEGGINGS;
                name = ChatColor.GOLD + "Одеяние слуги Фараона" + ChatColor.GRAY + " (штаны)";
                break;
            default:
                mat = Material.IRON_BOOTS;
                name = ChatColor.GOLD + "Одеяние слуги Фараона" + ChatColor.GRAY + " (ботинки)";
                extra = new Object[]{Enchantment.FEATHER_FALLING, 8};
                break;
        }
        List<String> lore = Arrays.asList(
                ChatColor.GRAY + "Когда-то это было одеянием самого слуги Фараона",
                ChatColor.GRAY + "Египта который ныне погребен со своим господином");
        ItemStack item = new ItemStack(mat);
        ItemMeta meta = item.getItemMeta();
        meta.setDisplayName(name);
        meta.setLore(lore);
        meta.addEnchant(Enchantment.PROTECTION, 8, true);
        meta.addEnchant(Enchantment.UNBREAKING, 8, true);
        meta.addEnchant(Enchantment.THORNS, 3, true);
        meta.addEnchant(Enchantment.MENDING, 1, true);
        for (int i = 0; i + 1 < extra.length; i += 2) {
            meta.addEnchant((Enchantment) extra[i], (Integer) extra[i + 1], true);
        }
        if (meta instanceof ArmorMeta) {
            RegistryAccess ra = Bukkit.getRegistryAccess();
            TrimMaterial tm = ra.getRegistry(RegistryKey.TRIM_MATERIAL).get(NamespacedKey.minecraft("gold"));
            TrimPattern tp = ra.getRegistry(RegistryKey.TRIM_PATTERN).get(NamespacedKey.minecraft("snout"));
            if (tm != null && tp != null) ((ArmorMeta) meta).setTrim(new ArmorTrim(ra, tm, tp));
        }
        item.setItemMeta(meta);
        return item;
    }

    /** Золотая броня Фараона — редкий дроп. part: 0 шлем, 1 нагрудник, 2 штаны, 3 ботинки. */
    private ItemStack pharaohPiece(int part) {
        String name;
        Material mat;
        switch (part) {
            case 0:
                mat = Material.GOLDEN_HELMET;
                name = ChatColor.GOLD + "" + ChatColor.BOLD + "Корона Фараона";
                break;
            case 1:
                mat = Material.GOLDEN_CHESTPLATE;
                name = ChatColor.GOLD + "" + ChatColor.BOLD + "Нагрудник Фараона";
                break;
            case 2:
                mat = Material.GOLDEN_LEGGINGS;
                name = ChatColor.GOLD + "" + ChatColor.BOLD + "Поножи Фараона";
                break;
            default:
                mat = Material.GOLDEN_BOOTS;
                name = ChatColor.GOLD + "" + ChatColor.BOLD + "Сандалии Фараона";
                break;
        }
        ItemStack item = new ItemStack(mat);
        ItemMeta meta = item.getItemMeta();
        meta.setDisplayName(name);
        meta.setLore(Arrays.asList(
                ChatColor.YELLOW + "Золото самого Фараона Египта.",
                ChatColor.DARK_RED + "Его обладатель имеет право смотреть Фараону в глаза."));
        meta.addEnchant(Enchantment.PROTECTION, 10, true);
        meta.addEnchant(Enchantment.UNBREAKING, 10, true);
        meta.addEnchant(Enchantment.THORNS, 5, true);
        meta.addEnchant(Enchantment.MENDING, 1, true);
        if (meta instanceof ArmorMeta) {
            RegistryAccess ra = Bukkit.getRegistryAccess();
            TrimMaterial tm = ra.getRegistry(RegistryKey.TRIM_MATERIAL).get(NamespacedKey.minecraft("gold"));
            TrimPattern tp = ra.getRegistry(RegistryKey.TRIM_PATTERN).get(NamespacedKey.minecraft("snout"));
            if (tm != null && tp != null) ((ArmorMeta) meta).setTrim(new ArmorTrim(ra, tm, tp));
        }
        item.setItemMeta(meta);
        return item;
    }

    // ==================== СКРИМЕР ====================

    private void jumpscare() {
        World world = center.getWorld();
        if (world == null) return;
        Sound[] sounds = {
                Sound.ENTITY_WARDEN_ROAR,
                Sound.ENTITY_GHAST_SCREAM,
                Sound.ENTITY_ELDER_GUARDIAN_CURSE,
                Sound.ENTITY_WITHER_SPAWN
        };
        Sound sound = sounds[random.nextInt(sounds.length)];
        for (Player p : world.getPlayers()) {
            if (p.getLocation().distance(center) > 80) continue;
            p.playSound(p.getLocation(), sound, 1.5f, 0.4f);
            p.addPotionEffect(new PotionEffect(PotionEffectType.DARKNESS, 60, 0, false, false, false));
            Location around = p.getLocation().add(0, 1.5, 0);
            world.spawnParticle(Particle.LARGE_SMOKE, around, 40, 1.2, 1.2, 1.2, 0.05);
            world.spawnParticle(Particle.SOUL_FIRE_FLAME, around, 20, 1.0, 1.0, 1.0, 0.05);
            world.strikeLightningEffect(p.getLocation().add(2, 0, 2));
        }
        world.playSound(center, sound, 2.0f, 0.35f);
    }

    // ==================== ЛУЧ НАД СУНДУКОМ ====================

    private void goldBeam(Location chestLoc) {
        World world = chestLoc.getWorld();
        if (world == null) return;
        final long[] ticks = {0};
        tasks.add(new BukkitRunnable() {
            @Override
            public void run() {
                ticks[0] += 10L;
                if (ticks[0] > 20L * 600L) { // 10 минут и луч гаснет
                    cancel();
                    return;
                }
                if (chestLoc.getBlock().getType() != Material.CHEST) {
                    cancel();
                    return;
                }
                Location top = chestLoc.clone().add(0.5, 1.0, 0.5);
                for (double y = 0; y < 12; y += 0.5) {
                    world.spawnParticle(Particle.GLOW, top.clone().add(0, y, 0), 1, 0.0, 0.0, 0.0, 0.0);
                }
                world.spawnParticle(Particle.ELECTRIC_SPARK, top, 4, 0.3, 0.1, 0.3, 0.0);
            }
        }.runTaskTimer(this, 0L, 10L));
    }

    // ==================== ДРОПЫ ====================

    @EventHandler
    public void onMobDeath(EntityDeathEvent event) {
        LivingEntity dead = event.getEntity();
        if (dead.getPersistentDataContainer().has(eventKey, PersistentDataType.BYTE)) {
            activeMobs.remove(dead.getUniqueId());

            boolean wasBoss = dead.getUniqueId().equals(bossUuid);
            if (wasBoss) {
                // у босса весь лут — в сундуке, ванильные дропы чистим
                event.getDrops().clear();
                onBossDeath();
                return;
            }

            // утешительный приз: шанс 5% выронить один случайный предмет экипировки
            int chance = getConfig().getInt("consolation-chance", 5);
            if (random.nextInt(100) < chance) {
                EntityEquipment eq = dead.getEquipment();
                if (eq != null) {
                    List<ItemStack> gear = new ArrayList<>();
                    if (eq.getHelmet() != null) gear.add(eq.getHelmet());
                    if (eq.getChestplate() != null) gear.add(eq.getChestplate());
                    if (eq.getLeggings() != null) gear.add(eq.getLeggings());
                    if (eq.getBoots() != null) gear.add(eq.getBoots());
                    if (eq.getItemInMainHand() != null && eq.getItemInMainHand().getType() != Material.AIR) gear.add(eq.getItemInMainHand());
                    if (!gear.isEmpty()) {
                        ItemStack consolation = gear.get(random.nextInt(gear.size()));
                        event.getEntity().getWorld().dropItemNaturally(dead.getLocation(), consolation);
                    }
                }
            }
            // ванильные дропы убираем — всё решает наш шанс
            event.getDrops().clear();
        }
    }

    // ==================== ВСПОМОГАТЕЛЬНОЕ ====================

    private Location offset(Location base, int radius) {
        int dx = random.nextInt(radius * 2 + 1) - radius;
        int dz = random.nextInt(radius * 2 + 1) - radius;
        return base.clone().add(dx, 0, dz);
    }
}
