package com.earth24k.pharaoh;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.boss.BossBar;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.AreaEffectCloud;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Evoker;
import org.bukkit.entity.Husk;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ArmorMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.inventory.meta.trim.ArmorTrim;
import org.bukkit.inventory.meta.trim.TrimMaterial;
import org.bukkit.inventory.meta.trim.TrimPattern;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.potion.PotionType;
import org.bukkit.scheduler.BukkitTask;

import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

public final class PharaohPlugin extends JavaPlugin implements Listener {

    private final Random random = new Random();
    private NamespacedKey mobKey;
    private NamespacedKey bossKey;

    private int x1, z1, x2, z2;

    private boolean eventActive = false;
    private boolean waveActive = false;
    private int currentWave = 0;
    private final List<LivingEntity> aliveMobs = new ArrayList<>();
    private BossBar bossBar;
    private boolean bossAlive = false;
    private LivingEntity boss;
    private BukkitTask masterTask;
    private BukkitTask tickTask;
    private BukkitTask cloudTask;
    private BukkitTask reinforceTask;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        mobKey = new NamespacedKey(this, "pharaoh_mob");
        bossKey = new NamespacedKey(this, "pharaoh_boss");

        x1 = getConfig().getInt("zone.x1");
        z1 = getConfig().getInt("zone.z1");
        x2 = getConfig().getInt("zone.x2");
        z2 = getConfig().getInt("zone.z2");

        getServer().getPluginManager().registerEvents(this, this);
        if (getCommand("pharaoh") != null) {
            getCommand("pharaoh").setExecutor(this);
        }

        masterTask = getServer().getScheduler().runTaskTimer(this, this::checkStart, 200L, 600L);

        int day = getConfig().getInt("event.day-of-week", -1);
        if (day < 1) {
            day = 1 + random.nextInt(7);
            getConfig().set("event.day-of-week", day);
            saveConfig();
        }
        getLogger().info("Pharaoh Ascension включён. Ивент выпал на: " + dayName(day) + ", старт в 20:00 МСК.");
    }

    @Override
    public void onDisable() {
        if (masterTask != null) masterTask.cancel();
        if (tickTask != null) tickTask.cancel();
        if (cloudTask != null) cloudTask.cancel();
        if (reinforceTask != null) reinforceTask.cancel();
        despawnAll();
        if (bossBar != null) bossBar.removeAll();
    }

    private String dayName(int day) {
        switch (day) {
            case 1: return "Понедельник";
            case 2: return "Вторник";
            case 3: return "Среда";
            case 4: return "Четверг";
            case 5: return "Пятница";
            case 6: return "Суббота";
            default: return "Воскресенье";
        }
    }

    // ---------------------------------------------------------------------
    // Расписание: раз в неделю, 20:00 МСК, случайный день
    // ---------------------------------------------------------------------

    private void checkStart() {
        if (eventActive) return;
        ZonedDateTime now = ZonedDateTime.now(ZoneId.of("Europe/Moscow"));
        int day = getConfig().getInt("event.day-of-week", -1);
        if (day < 1 || day > 7) return;
        if (now.getDayOfWeek().getValue() != day) return;
        if (now.getHour() != 20 || now.getMinute() != 0) return;
        startEvent();
    }

    private void startEvent() {
        eventActive = true;
        waveActive = false;
        currentWave = 0;
        getServer().broadcastMessage(ChatColor.GOLD + "Ивент «Восхождение Фараона» начинается! Фараон пробуждается у пирамид Гизы!");
        tickTask = getServer().getScheduler().runTaskTimer(this, this::tick, 20L, 20L);
        runWave(1);

        // Волны стартуют строго каждые 10 минут от начала ивента.
        // Если предыдущая волна к этому моменту не зачищена — ивент отменяется.
        for (int w = 2; w <= 6; w++) {
            final int wave = w;
            getServer().getScheduler().runTaskLater(this, () -> runWave(wave), (long) (w - 1) * 12000L);
        }
    }

    private void runWave(int wave) {
        if (!eventActive) return;
        if (!aliveMobs.isEmpty()) {
            announceZone(ChatColor.DARK_RED + "Фараон не пробудится..");
            for (Player p : zonePlayers()) {
                p.getWorld().strikeLightning(p.getLocation());
            }
            endEvent(false);
            return;
        }

        currentWave = wave;
        waveActive = true;

        switch (wave) {
            case 1:
                announceZone(ChatColor.RED + "Вы вторглись во владения Фараона!");
                spawnHusks(4, 1);
                break;
            case 2:
                announceZone(ChatColor.RED + "Покайтесь за свои грехи!");
                spawnHusks(8, 2);
                break;
            case 3:
                announceZone(ChatColor.RED + "Вы еще живы!?");
                spawnHusks(12, 3);
                break;
            case 4:
                announceZone(ChatColor.RED + "Не смейте тревожить господина!");
                spawnHusks(24, 4);
                break;
            case 5:
                announceZone(ChatColor.RED + "Очнулись слуги Фараона...");
                spawnWave5();
                break;
            case 6:
                announceZone(ChatColor.RED + "Вы разозлили Фараона Египта...");
                spawnBoss();
                break;
            default:
                endEvent(false);
        }
    }

    private void waveCompleted(int wave) {
        waveActive = false;
        aliveMobs.clear();

        String msg;
        switch (wave) {
            case 1: msg = "Первая волна пройдена..."; break;
            case 2: msg = "Вторая волна пройдена..."; break;
            case 3: msg = "Третья волна пройдена..."; break;
            case 4: msg = "Четвертая волна пройдена..."; break;
            case 5: msg = "Пятая волна пройдена..."; break;
            default: msg = "Волна пройдена...";
        }
        announceZone(ChatColor.GREEN + msg);

        if (wave <= 5) {
            Location chestLoc = randomZoneLocation();
            dropChest(chestLoc, waveLoot(wave));
            startBeam(chestLoc, false);
            if (getConfig().getBoolean("jumpscare-enabled", true)) {
                jumpscare();
            }
        }
    }

    private void endEvent(boolean victory) {
        eventActive = false;
        waveActive = false;
        currentWave = 0;
        if (tickTask != null) { tickTask.cancel(); tickTask = null; }
        if (cloudTask != null) { cloudTask.cancel(); cloudTask = null; }
        if (reinforceTask != null) { reinforceTask.cancel(); reinforceTask = null; }
        if (bossBar != null) { bossBar.removeAll(); bossBar = null; }
        bossAlive = false;
        boss = null;
        despawnAll();
    }

    private void despawnAll() {
        for (LivingEntity e : new ArrayList<>(aliveMobs)) {
            if (e.isValid()) e.remove();
        }
        aliveMobs.clear();
    }

    private void tick() {
        if (!eventActive || !waveActive) return;

        if (!bossAlive) {
            aliveMobs.removeIf(e -> !e.isValid() || e.isDead());
            if (aliveMobs.isEmpty()) {
                waveCompleted(currentWave);
            }
        }

        if (bossAlive && boss != null && boss.isValid() && bossBar != null) {
            if (boss.getAttribute(Attribute.MAX_HEALTH) != null) {
                double max = boss.getAttribute(Attribute.MAX_HEALTH).getValue();
                double now = boss.getHealth();
                bossBar.setProgress(Math.max(0.0, Math.min(1.0, now / max)));
            }
        }
    }

    // ---------------------------------------------------------------------
    // Спавн мобов
    // ---------------------------------------------------------------------

    private void spawnHusks(int count, int tier) {
        World world = getWorld();
        for (int i = 0; i < count; i++) {
            Location loc = pickSpawnLocation();
            Husk husk = (Husk) world.spawnEntity(loc, EntityType.HUSK);
            tag(husk, false);
            aliveMobs.add(husk);
            equipHusk(husk, tier);
        }
    }

    private void equipHusk(Husk husk, int tier) {
        var eq = husk.getEquipment();
        eq.setHelmetChance(0f);
        eq.setChestplateChance(0f);
        eq.setLeggingsChance(0f);
        eq.setBootsChance(0f);
        eq.setItemInMainHandDropChance(0f);
        eq.setItemInOffHandDropChance(0f);

        if (tier == 1) {
            eq.setHelmet(plain(Material.COPPER_HELMET));
            eq.setChestplate(plain(Material.COPPER_CHESTPLATE));
            eq.setLeggings(plain(Material.COPPER_LEGGINGS));
            eq.setBoots(plain(Material.COPPER_BOOTS));
            eq.setItemInMainHand(plain(random.nextBoolean() ? Material.COPPER_AXE : Material.COPPER_SWORD));
        } else if (tier == 2) {
            eq.setHelmet(ench(Material.GOLDEN_HELMET, Enchantment.PROTECTION, 2, Enchantment.UNBREAKING, 2));
            eq.setChestplate(ench(Material.COPPER_CHESTPLATE, Enchantment.PROTECTION, 3, Enchantment.UNBREAKING, 3));
            eq.setLeggings(ench(Material.COPPER_LEGGINGS, Enchantment.PROTECTION, 3, Enchantment.UNBREAKING, 3));
            eq.setBoots(ench(Material.COPPER_BOOTS, Enchantment.PROTECTION, 3, Enchantment.UNBREAKING, 3));
            eq.setItemInMainHand(ench(random.nextBoolean() ? Material.COPPER_AXE : Material.COPPER_SWORD, Enchantment.SHARPNESS, 2));
        } else if (tier == 3) {
            eq.setHelmet(ench(Material.GOLDEN_HELMET, Enchantment.PROTECTION, 3, Enchantment.UNBREAKING, 3));
            eq.setChestplate(ench(Material.GOLDEN_CHESTPLATE, Enchantment.PROTECTION, 3, Enchantment.UNBREAKING, 3, Enchantment.THORNS, 2));
            eq.setLeggings(ench(Material.GOLDEN_LEGGINGS, Enchantment.PROTECTION, 3, Enchantment.UNBREAKING, 3, Enchantment.THORNS, 2));
            eq.setBoots(ench(Material.GOLDEN_BOOTS, Enchantment.PROTECTION, 3, Enchantment.UNBREAKING, 3));
            eq.setItemInMainHand(ench(random.nextBoolean() ? Material.COPPER_AXE : Material.COPPER_SWORD, Enchantment.SHARPNESS, 3, Enchantment.UNBREAKING, 3));
        } else if (tier == 4) {
            eq.setHelmet(ench(Material.GOLDEN_HELMET, Enchantment.PROTECTION, 4, Enchantment.UNBREAKING, 3));
            eq.setChestplate(ench(Material.GOLDEN_CHESTPLATE, Enchantment.PROTECTION, 4, Enchantment.UNBREAKING, 3, Enchantment.THORNS, 3));
            eq.setLeggings(ench(Material.GOLDEN_LEGGINGS, Enchantment.PROTECTION, 4, Enchantment.UNBREAKING, 3, Enchantment.THORNS, 3));
            eq.setBoots(ench(Material.GOLDEN_BOOTS, Enchantment.PROTECTION, 4, Enchantment.UNBREAKING, 3, Enchantment.FEATHER_FALLING, 4));
            eq.setItemInMainHand(ench(random.nextBoolean() ? Material.GOLDEN_AXE : Material.GOLDEN_SWORD, Enchantment.SHARPNESS, 4, Enchantment.UNBREAKING, 3, Enchantment.FIRE_ASPECT, 2));
        } else {
            eq.setHelmet(ench(Material.GOLDEN_HELMET, Enchantment.PROTECTION, 4, Enchantment.UNBREAKING, 3, Enchantment.THORNS, 3));
            eq.setChestplate(ench(Material.GOLDEN_CHESTPLATE, Enchantment.PROTECTION, 4, Enchantment.UNBREAKING, 3, Enchantment.THORNS, 3));
            eq.setLeggings(ench(Material.GOLDEN_LEGGINGS, Enchantment.PROTECTION, 4, Enchantment.UNBREAKING, 3, Enchantment.THORNS, 3));
            eq.setBoots(ench(Material.GOLDEN_BOOTS, Enchantment.PROTECTION, 4, Enchantment.UNBREAKING, 3, Enchantment.FEATHER_FALLING, 4));
            eq.setItemInMainHand(ench(Material.GOLDEN_AXE, Enchantment.SHARPNESS, 5, Enchantment.UNBREAKING, 3));
            eq.setItemInOffHand(ench(Material.SHIELD, Enchantment.UNBREAKING, 3));
            if (husk.getAttribute(Attribute.SCALE) != null) {
                husk.getAttribute(Attribute.SCALE).setBaseValue(2.0);
            }
            husk.setCustomName("Слуга Фараона");
            husk.setCustomNameVisible(true);
        }
    }

    private void spawnWave5() {
        spawnHusks(4, 5);
        World world = getWorld();
        Location loc = pickSpawnLocation();
        Evoker evoker = (Evoker) world.spawnEntity(loc, EntityType.EVOKER);
        tag(evoker, false);
        aliveMobs.add(evoker);
        evoker.setCustomName("Жрец Фараона");
        evoker.setCustomNameVisible(true);
    }

    private void spawnBoss() {
        World world = getWorld();
        Location loc = pickSpawnLocation();
        Husk husk = (Husk) world.spawnEntity(loc, EntityType.HUSK);
        tag(husk, true);

        if (husk.getAttribute(Attribute.SCALE) != null) {
            husk.getAttribute(Attribute.SCALE).setBaseValue(3.0);
        }
        if (husk.getAttribute(Attribute.MAX_HEALTH) != null) {
            husk.getAttribute(Attribute.MAX_HEALTH).setBaseValue(300.0);
        }
        husk.setHealth(300.0);
        husk.setCustomName(ChatColor.GOLD + "Фараон Египта");
        husk.setCustomNameVisible(true);
        husk.setRemoveWhenFarAway(false);
        husk.setPersistent(true);

        var eq = husk.getEquipment();
        eq.setHelmetChance(0f);
        eq.setChestplateChance(0f);
        eq.setLeggingsChance(0f);
        eq.setBootsChance(0f);
        eq.setItemInMainHandDropChance(0f);
        eq.setItemInOffHandDropChance(0f);
        eq.setHelmet(ench(Material.GOLDEN_HELMET, Enchantment.PROTECTION, 4, Enchantment.UNBREAKING, 3, Enchantment.THORNS, 3, Enchantment.RESPIRATION, 3));
        eq.setChestplate(ench(Material.GOLDEN_CHESTPLATE, Enchantment.PROTECTION, 4, Enchantment.UNBREAKING, 3, Enchantment.THORNS, 3));
        eq.setLeggings(ench(Material.GOLDEN_LEGGINGS, Enchantment.PROTECTION, 4, Enchantment.UNBREAKING, 3, Enchantment.THORNS, 3));
        eq.setBoots(ench(Material.GOLDEN_BOOTS, Enchantment.PROTECTION, 4, Enchantment.UNBREAKING, 3, Enchantment.FEATHER_FALLING, 4));
        eq.setItemInMainHand(ench(Material.GOLDEN_HOE, Enchantment.SHARPNESS, 7, Enchantment.UNBREAKING, 3, Enchantment.KNOCKBACK, 2));
        eq.setItemInOffHand(new ItemStack(Material.TOTEM_OF_UNDYING));

        boss = husk;
        bossAlive = true;
        bossBar = Bukkit.createBossBar(ChatColor.GOLD + "Фараон Египта", BarColor.RED, BarStyle.SOLID);
        for (Player p : zonePlayers()) {
            bossBar.addPlayer(p);
        }

        cloudTask = getServer().getScheduler().runTaskTimer(this, () -> {
            if (!bossAlive) return;
            for (Player p : zonePlayers()) {
                spawnBadCloud(p.getLocation());
            }
        }, 200L, 200L);

        reinforceTask = getServer().getScheduler().runTaskTimer(this, () -> {
            if (!bossAlive) return;
            for (int i = 0; i < 4; i++) {
                Location l = pickSpawnLocation();
                Husk h = (Husk) getWorld().spawnEntity(l, EntityType.HUSK);
                tag(h, false);
                aliveMobs.add(h);
                equipHusk(h, 5);
            }
        }, 600L, 600L);
    }

    private void spawnBadCloud(Location loc) {
        World world = getWorld();
        AreaEffectCloud cloud = (AreaEffectCloud) world.spawn(loc, AreaEffectCloud.class);
        cloud.setBasePotionType(PotionType.POISON);
        cloud.setRadius(3.0f);
        cloud.setDuration(120);
        cloud.setWaitTime(0);
        cloud.setRadiusPerTick(-0.005f);
        int roll = random.nextInt(4);
        if (roll == 1) {
            cloud.addCustomEffect(new PotionEffect(PotionEffectType.WEAKNESS, 200, 1), true);
        } else if (roll == 2) {
            cloud.addCustomEffect(new PotionEffect(PotionEffectType.WITHER, 100, 1), true);
        } else if (roll == 3) {
            cloud.addCustomEffect(new PotionEffect(PotionEffectType.HUNGER, 200, 1), true);
        }
    }

    // ---------------------------------------------------------------------
    // Лут
    // ---------------------------------------------------------------------

    private List<ItemStack> waveLoot(int wave) {
        List<ItemStack> loot = new ArrayList<>();
        if (wave <= 2) {
            loot.add(new ItemStack(Material.BREAD, rnd(10, 64)));
            loot.add(splashPotion(PotionType.STRONG_HEALING, rnd(1, 6)));
            loot.add(splashPotion(PotionType.STRONG_HARMING, rnd(1, 4)));
            if (random.nextInt(100) < 1) loot.add(pharaohPiece());
        } else if (wave == 3) {
            loot.add(new ItemStack(Material.BREAD, rnd(10, 64)));
            loot.add(splashPotion(PotionType.STRONG_HEALING, rnd(1, 24)));
            loot.add(splashPotion(PotionType.STRONG_HARMING, rnd(4, 12)));
            int apples = rnd(4, 24);
            for (int i = 0; i < apples; i++) loot.add(new ItemStack(Material.ENCHANTED_GOLDEN_APPLE));
            if (random.nextInt(100) < 1) loot.add(pharaohPiece());
        } else if (wave == 4) {
            loot.add(splashPotion(PotionType.STRONG_HEALING, rnd(1, 24)));
            loot.add(splashPotion(PotionType.STRONG_HARMING, rnd(4, 12)));
            int apples = rnd(8, 48);
            for (int i = 0; i < apples; i++) loot.add(new ItemStack(Material.ENCHANTED_GOLDEN_APPLE));
            loot.add(new ItemStack(Material.DIAMOND, rnd(12, 64)));
            if (random.nextInt(100) < 1) loot.add(pharaohPiece());
        } else if (wave == 5) {
            int apples = rnd(12, 64);
            for (int i = 0; i < apples; i++) loot.add(new ItemStack(Material.ENCHANTED_GOLDEN_APPLE));
            loot.add(new ItemStack(Material.DIAMOND, rnd(12, 64)));
            int totems = rnd(1, 3);
            for (int i = 0; i < totems; i++) loot.add(new ItemStack(Material.TOTEM_OF_UNDYING));
            loot.add(new ItemStack(Material.GOLD_BLOCK, rnd(4, 8)));
            if (random.nextInt(100) < 1) loot.add(pharaohPiece());
        }
        return loot;
    }

    private List<ItemStack> bossLoot() {
        List<ItemStack> loot = new ArrayList<>();
        loot.add(new ItemStack(Material.DIAMOND, rnd(24, 64)));
        int totems = rnd(2, 4);
        for (int i = 0; i < totems; i++) loot.add(new ItemStack(Material.TOTEM_OF_UNDYING));
        loot.add(new ItemStack(Material.GOLD_BLOCK, rnd(12, 26)));
        loot.add(new ItemStack(Material.DIAMOND_BLOCK, rnd(1, 3)));

        if (random.nextInt(100) < 75) {
            int pieces = rnd(1, 4);
            for (int i = 0; i < pieces; i++) loot.add(servantPiece());
        }
        if (random.nextInt(100) < 30) {
            loot.add(pharaohPiece());
        }
        return loot;
    }

    private ItemStack splashPotion(PotionType type, int amount) {
        ItemStack item = new ItemStack(Material.SPLASH_POTION, amount);
        PotionMeta meta = (PotionMeta) item.getItemMeta();
        meta.setBasePotionType(type);
        item.setItemMeta(meta);
        return item;
    }

    private ItemStack pharaohPiece() {
        Material[] mats = {Material.GOLDEN_HELMET, Material.GOLDEN_CHESTPLATE, Material.GOLDEN_LEGGINGS, Material.GOLDEN_BOOTS};
        Material m = mats[random.nextInt(mats.length)];
        ItemStack item = new ItemStack(m);
        ItemMeta meta = item.getItemMeta();
        meta.addEnchant(Enchantment.PROTECTION, 10, true);
        meta.addEnchant(Enchantment.UNBREAKING, 10, true);
        meta.addEnchant(Enchantment.THORNS, 5, true);
        meta.addEnchant(Enchantment.MENDING, 1, true);
        meta.setDisplayName(ChatColor.GOLD + "Наряд Фараона");
        List<String> lore = new ArrayList<>();
        lore.add(ChatColor.GRAY + "Когда-то это было одеянием самого Фараона Египта");
        meta.setLore(lore);
        if (meta instanceof ArmorMeta am) {
            am.setTrim(new ArmorTrim(TrimMaterial.GOLD, TrimPattern.SNOUT));
        }
        item.setItemMeta(meta);
        return item;
    }

    private ItemStack servantPiece() {
        Material[] mats = {Material.IRON_HELMET, Material.IRON_CHESTPLATE, Material.IRON_LEGGINGS, Material.IRON_BOOTS};
        Material m = mats[random.nextInt(mats.length)];
        ItemStack item = new ItemStack(m);
        ItemMeta meta = item.getItemMeta();
        meta.addEnchant(Enchantment.PROTECTION, 8, true);
        meta.addEnchant(Enchantment.UNBREAKING, 8, true);
        meta.addEnchant(Enchantment.THORNS, 3, true);
        meta.addEnchant(Enchantment.MENDING, 1, true);
        if (m == Material.IRON_HELMET) {
            meta.addEnchant(Enchantment.RESPIRATION, 3, true);
        }
        if (m == Material.IRON_BOOTS) {
            meta.addEnchant(Enchantment.FEATHER_FALLING, 8, true);
        }
        meta.setDisplayName(ChatColor.AQUA + "Одеяние слуги Фараона");
        List<String> lore = new ArrayList<>();
        lore.add(ChatColor.GRAY + "Когда-то это было одеянием самого слуги Фараона Египта который ныне погребен со своим господином");
        meta.setLore(lore);
        if (meta instanceof ArmorMeta am) {
            am.setTrim(new ArmorTrim(TrimMaterial.GOLD, TrimPattern.SNOUT));
        }
        item.setItemMeta(meta);
        return item;
    }

    // ---------------------------------------------------------------------
    // Сундук и луч
    // ---------------------------------------------------------------------

    private void dropChest(Location loc, List<ItemStack> loot) {
        World world = getWorld();
        loc.getBlock().setType(Material.CHEST);
        org.bukkit.block.BlockState state = world.getBlockAt(loc).getState();
        if (state instanceof org.bukkit.block.Chest chest) {
            for (ItemStack item : loot) {
                chest.getBlockInventory().addItem(item);
            }
            chest.update();
        }
    }

    private void startBeam(Location loc, boolean golden) {
        final Particle particle = golden ? Particle.WAX_ON : Particle.END_ROD;
        final World world = getWorld();
        final Location anchor = loc.clone().add(0.5, 0.0, 0.5);
        final int[] counter = {0};
        BukkitTask task = getServer().getScheduler().runTaskTimer(this, () -> {
            counter[0]++;
            if (counter[0] > 600) return;
            for (double y = 0; y < 30; y += 0.5) {
                world.spawnParticle(particle, anchor.clone().add(0, y, 0), 2, 0, 0, 0, 0);
            }
        }, 0L, 20L);
        getServer().getScheduler().runTaskLater(this, task::cancel, 12600L);
    }

    // ---------------------------------------------------------------------
    // Скример между волнами
    // ---------------------------------------------------------------------

    private void jumpscare() {
        Sound[] sounds = {
            Sound.ENTITY_WARDEN_ROAR,
            Sound.ENTITY_GHAST_SCREAM,
            Sound.ENTITY_ELDER_GUARDIAN_CURSE,
            Sound.ENTITY_WITHER_SPAWN
        };
        for (Player p : zonePlayers()) {
            Sound s = sounds[random.nextInt(sounds.length)];
            p.playSound(p.getLocation(), s, 1.0f, 0.5f);
            p.addPotionEffect(new PotionEffect(PotionEffectType.DARKNESS, 60, 0, false, false));
            p.getWorld().spawnParticle(Particle.SMOKE, p.getLocation().add(0, 1, 0), 60, 1, 1, 1, 0.05);
            p.getWorld().spawnParticle(Particle.SOUL_FIRE_FLAME, p.getLocation().add(0, 1, 0), 30, 0.5, 1, 0.5, 0.02);
            Location strike = p.getLocation().add(random.nextInt(5) - 2, 0, random.nextInt(5) - 2);
            p.getWorld().strikeLightningEffect(strike);
        }
    }

    // ---------------------------------------------------------------------
    // Слушатели
    // ---------------------------------------------------------------------

    @EventHandler
    public void onMobDeath(EntityDeathEvent event) {
        LivingEntity entity = event.getEntity();
        if (!isEventMob(entity)) return;

        event.getDrops().clear();
        event.setDroppedExp(0);

        if (isBoss(entity)) {
            waveActive = false;
            bossAlive = false;
            if (bossBar != null) bossBar.removeAll();
            announceZone(ChatColor.GREEN + "Вы победили Фараона Египта...");
            Location chestLoc = randomZoneLocation();
            dropChest(chestLoc, bossLoot());
            startBeam(chestLoc, true);
            getServer().broadcastMessage(ChatColor.GOLD + "Фараон погиб...");

            for (Player p : zonePlayers()) {
                Location strike = p.getLocation().add(random.nextInt(4) - 2, 0, random.nextInt(4) - 2);
                p.getWorld().strikeLightningEffect(strike);
                p.playSound(p.getLocation(), Sound.ENTITY_WITHER_SPAWN, 1.0f, 0.6f);
            }
            getServer().getScheduler().runTaskLater(this, () -> endEvent(true), 100L);
            return;
        }

        int chance = getConfig().getInt("consolation-chance", 5);
        if (random.nextInt(100) < chance) {
            ItemStack drop = randomEquipment(entity);
            if (drop != null) {
                entity.getWorld().dropItemNaturally(entity.getLocation(), drop);
            }
        }
    }

    private ItemStack randomEquipment(LivingEntity entity) {
        var eq = entity.getEquipment();
        if (eq == null) return null;
        List<ItemStack> options = new ArrayList<>();
        if (eq.getHelmet() != null) options.add(eq.getHelmet());
        if (eq.getChestplate() != null) options.add(eq.getChestplate());
        if (eq.getLeggings() != null) options.add(eq.getLeggings());
        if (eq.getBoots() != null) options.add(eq.getBoots());
        ItemStack main = eq.getItemInMainHand();
        if (main != null && main.getType() != Material.AIR) options.add(main);
        ItemStack off = eq.getItemInOffHand();
        if (off != null && off.getType() != Material.AIR && off.getType() != Material.TOTEM_OF_UNDYING) options.add(off);
        if (options.isEmpty()) return null;
        return options.get(random.nextInt(options.size())).clone();
    }

    @EventHandler
    public void onPlayerDeath(PlayerDeathEvent event) {
        if (!getConfig().getBoolean("boss-helmet-consumes-totem", true)) return;
        Player player = event.getEntity();
        ItemStack helmet = player.getInventory().getHelmet();
        if (helmet == null || helmet.getType() != Material.GOLDEN_HELMET || !helmet.hasItemMeta()) return;
        ItemMeta meta = helmet.getItemMeta();
        if (meta.getDisplayName() == null || !meta.getDisplayName().contains("Наряд Фараона")) return;

        event.setCancelled(true);
        double max = 20.0;
        if (player.getAttribute(Attribute.MAX_HEALTH) != null) {
            max = player.getAttribute(Attribute.MAX_HEALTH).getValue();
        }
        player.setHealth(Math.max(6.0, max * 0.5));
        player.addPotionEffect(new PotionEffect(PotionEffectType.REGENERATION, 900, 1));
        player.addPotionEffect(new PotionEffect(PotionEffectType.ABSORPTION, 2400, 2));
        player.addPotionEffect(new PotionEffect(PotionEffectType.FIRE_RESISTANCE, 4800, 0));
        player.playSound(player.getLocation(), Sound.ITEM_TOTEM_USE, 1.0f, 1.0f);
        helmet.setAmount(helmet.getAmount() - 1);
        player.sendMessage(ChatColor.GOLD + "Шлем Фараона спас вас от гибели!");
    }

    // ---------------------------------------------------------------------
    // Утилиты
    // ---------------------------------------------------------------------

    private World getWorld() {
        return Bukkit.getWorlds().get(0);
    }

    private int rnd(int min, int max) {
        return min + random.nextInt(max - min + 1);
    }

    private boolean inZone(Location loc) {
        double x = loc.getX();
        double z = loc.getZ();
        return x >= Math.min(x1, x2) && x <= Math.max(x1, x2)
                && z >= Math.min(z1, z2) && z <= Math.max(z1, z2);
    }

    private List<Player> zonePlayers() {
        List<Player> list = new ArrayList<>();
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (inZone(p.getLocation())) list.add(p);
        }
        return list;
    }

    private void announceZone(String message) {
        for (Player p : zonePlayers()) {
            p.sendMessage(message);
        }
    }

    private Location randomZoneLocation() {
        World world = getWorld();
        double x = Math.min(x1, x2) + random.nextDouble() * Math.abs(x2 - x1);
        double z = Math.min(z1, z2) + random.nextDouble() * Math.abs(z2 - z1);
        return new Location(world, x, world.getHighestBlockYAt((int) x, (int) z) + 1, z);
    }

    private Location pickSpawnLocation() {
        World world = getWorld();
        List<Player> players = zonePlayers();
        if (!players.isEmpty()) {
            Player anchor = players.get(random.nextInt(players.size()));
            Location base = anchor.getLocation();
            double x = base.getX() + random.nextInt(13) - 6;
            double z = base.getZ() + random.nextInt(13) - 6;
            if (inZone(new Location(world, x, 0, z))) {
                return new Location(world, x, world.getHighestBlockYAt((int) x, (int) z) + 1, z);
            }
        }
        return randomZoneLocation();
    }

    private void tag(LivingEntity entity, boolean isBoss) {
        entity.getPersistentDataContainer().set(mobKey, PersistentDataType.BYTE, (byte) 1);
        if (isBoss) {
            entity.getPersistentDataContainer().set(bossKey, PersistentDataType.BYTE, (byte) 1);
        }
    }

    private boolean isEventMob(org.bukkit.entity.Entity entity) {
        return entity.getPersistentDataContainer().has(mobKey, PersistentDataType.BYTE);
    }

    private boolean isBoss(org.bukkit.entity.Entity entity) {
        return entity.getPersistentDataContainer().has(bossKey, PersistentDataType.BYTE);
    }

    private ItemStack plain(Material m) {
        return new ItemStack(m);
    }

    private ItemStack ench(Material m, Enchantment e1, int l1, Enchantment... rest) {
        ItemStack item = new ItemStack(m);
        ItemMeta meta = item.getItemMeta();
        meta.addEnchant(e1, l1, true);
        for (int i = 0; i + 1 < rest.length; i += 2) {
            meta.addEnchant(rest[i], rest[i + 1], true);
        }
        item.setItemMeta(meta);
        return item;
    }

    // ---------------------------------------------------------------------
    // Команды
    // ---------------------------------------------------------------------

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0) {
            sender.sendMessage(ChatColor.GOLD + "Фараон: /pharaoh start | stop | status");
            return true;
        }
        if (args[0].equalsIgnoreCase("start") && !eventActive) {
            startEvent();
            sender.sendMessage(ChatColor.GREEN + "Ивент запущен вручную.");
        } else if (args[0].equalsIgnoreCase("stop") && eventActive) {
            endEvent(false);
            sender.sendMessage(ChatColor.RED + "Ивент остановлен.");
        } else if (args[0].equalsIgnoreCase("status")) {
            sender.sendMessage(ChatColor.YELLOW + "Ивент активен: " + eventActive + ", волна: " + currentWave);
        }
        return true;
    }
}
