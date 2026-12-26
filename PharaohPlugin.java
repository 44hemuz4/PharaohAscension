package com.earth24k.pharaoh;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.Chest;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.boss.BossBar;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.inventory.meta.trim.ArmorTrim;
import org.bukkit.inventory.meta.trim.TrimMaterial;
import org.bukkit.inventory.meta.trim.TrimPattern;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.potion.PotionType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;

import java.util.*;

public final class PharaohPlugin extends JavaPlugin implements Listener {

    private static final String META_MOB = "pharaoh_event";
    private static final String META_BOSS = "pharaoh_boss";

    private final Random random = new Random();
    private final ZoneId MSK = ZoneId.of("Europe/Moscow");

    private boolean eventActive = false;
    private int currentWave = 0;
    private long eventStartMillis;
    private final List<LivingEntity> waveMobs = new ArrayList<>();
    private BossBar bossBar;
    private BukkitTask waveChecker, cloudTask, reinforcementTask, beamTask;

    private NamespacedKey totemHelmetKey;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        totemHelmetKey = new NamespacedKey(this, "pharaoh_totem_helmet");
        getServer().getPluginManager().registerEvents(this, this);

        // День недели события выбирается один раз случайно и запоминается в конфиге
        if (getConfig().getInt("event-day", -1) < 1) {
            getConfig().set("event-day", random.nextInt(7) + 1); // 1 = понедельник ... 7 = воскресенье
            saveConfig();
        }
        Bukkit.getScheduler().runTaskTimer(this, this::tickSchedule, 200L, 600L);
        getLogger().info("PharaohAscension включен. Зона: " + zoneWorld().getName());
    }

    @Override
    public void onDisable() {
        stopTasks();
    }

    // ==================== РАСПИСАНИЕ ====================

    private void tickSchedule() {
        if (eventActive) return;
        ZonedDateTime now = ZonedDateTime.now(MSK);
        if (now.getDayOfWeek().getValue() != getConfig().getInt("event-day", 1)) return;
        if (now.getHour() != 20 || now.getMinute() > 1) return; // старт строго в 20:00 МСК
        long weekKey = now.toLocalDate().toEpochDay() / 7;
        if (getConfig().getLong("last-fired-week", -1L) == weekKey) return;
        getConfig().set("last-fired-week", weekKey);
        saveConfig();
        startEvent();
    }

    // ==================== ЗОНА ====================

    private World zoneWorld() { return Bukkit.getWorld(getConfig().getString("world", "world")); }
    private int minX() { return getConfig().getInt("zone.min-x", 2080); }
    private int minZ() { return getConfig().getInt("zone.min-z", -1560); }
    private int maxX() { return getConfig().getInt("zone.max-x", 2140); }
    private int maxZ() { return getConfig().getInt("zone.max-z", -1500); }

    private boolean inZone(Location l) {
        return l.getWorld().equals(zoneWorld())
                && l.getBlockX() >= minX() && l.getBlockX() <= maxX()
                && l.getBlockZ() >= minZ() && l.getBlockZ() <= maxZ();
    }

    private List<Player> playersInZone() {
        List<Player> list = new ArrayList<>();
        for (Player p : Bukkit.getOnlinePlayers()) if (inZone(p.getLocation())) list.add(p);
        return list;
    }

    private Location zoneCenter() {
        return new Location(zoneWorld(), (minX() + maxX()) / 2.0 + 0.5, 70.0, (minZ() + maxZ()) / 2.0 + 0.5);
    }

    private Location randomZoneLocation() {
        World w = zoneWorld();
        for (int i = 0; i < 30; i++) {
            int x = minX() + random.nextInt(maxX() - minX() + 1);
            int z = minZ() + random.nextInt(maxZ() - minZ() + 1);
            int y = w.getHighestBlockYAt(x, z);
            if (y > 60) return new Location(w, x + 0.5, y + 1, z + 0.5);
        }
        return zoneCenter();
    }

    // ==================== СТАРТ / ЗАВЕРШЕНИЕ ИВЕНТА ====================

    private void startEvent() {
        eventActive = true;
        currentWave = 1;
        eventStartMillis = System.currentTimeMillis();
        waveMobs.clear();
        broadcastZone(msg("wave-1-start"));
        spawnWaveMobs(1);

        // Контроллер: каждые 5 секунд проверяем зачистку и границы волны
        waveChecker = Bukkit.getScheduler().runTaskTimer(this, () -> {
            if (!eventActive) return;
            if (bossBar != null) updateBossBar();
            long elapsedMin = (System.currentTimeMillis() - eventStartMillis) / 60000L;
            int dueWave = (int) (elapsedMin / 10) + 1;
            if (dueWave <= currentWave) return;

            if (!aliveMobs().isEmpty()) { failEvent(); return; }

            completeWave(currentWave);
            if (currentWave < 6) {
                currentWave = dueWave;
                broadcastZone(msg("wave-" + currentWave + "-start"));
                if (currentWave == 6) spawnBoss(); else spawnWaveMobs(currentWave);
            }
        }, 100L, 100L);
    }

    private void updateBossBar() {
        waveMobs.removeIf(e -> !e.isValid() || e.isDead());
        for (LivingEntity e : waveMobs) {
            if (e.hasMetadata(META_BOSS)) {
                double max = e.getAttribute(Attribute.MAX_HEALTH).getValue();
                bossBar.setProgress(Math.max(0.0, Math.min(1.0, e.getHealth() / max)));
            }
        }
    }

    private List<LivingEntity> aliveMobs() {
        waveMobs.removeIf(e -> !e.isValid() || e.isDead());
        return waveMobs;
    }

    private void failEvent() {
        stopTasks();
        broadcastZone(msg("fail-message")); // "Фараон не пробудится.."
        for (Player p : playersInZone()) p.getWorld().strikeLightning(p.getLocation());
        if (bossBar != null) { bossBar.removeAll(); bossBar = null; }
        cleanup();
    }

    private void bossDefeated() {
        stopTasks();
        if (bossBar != null) { bossBar.removeAll(); bossBar = null; }
        Bukkit.broadcastMessage(msg("victory-server")); // "Фараон погиб..." — на весь сервер
        Location chestLoc = randomZoneLocation();
        spawnChest(chestLoc, true);
        spawnBeam(chestLoc, Particle.DUST, new Particle.DustOptions(Color.ORANGE, 1.2f));
        for (Player p : playersInZone()) {
            for (int i = 0; i < 3; i++) {
                p.getWorld().strikeLightning(p.getLocation().clone().add(random.nextInt(6) - 3, 0, random.nextInt(6) - 3));
            }
            p.playSound(p.getLocation(), Sound.ENTITY_WITHER_DEATH, 2.0f, 0.5f);
            p.playSound(p.getLocation(), Sound.ENTITY_GHAST_SCREAM, 2.0f, 0.7f);
        }
        cleanup();
    }

    private void cleanup() {
        eventActive = false;
        currentWave = 0;
        waveMobs.clear();
    }

    private void stopTasks() {
        if (waveChecker != null) { waveChecker.cancel(); waveChecker = null; }
        if (cloudTask != null) { cloudTask.cancel(); cloudTask = null; }
        if (reinforcementTask != null) { reinforcementTask.cancel(); reinforcementTask = null; }
        if (beamTask != null) { beamTask.cancel(); beamTask = null; }
    }

    private String msg(String key) { return getConfig().getString("messages." + key, key); }
    private void broadcastZone(String text) { for (Player p : playersInZone()) p.sendMessage(text); }

    // ==================== ВОЛНЫ ====================

    private void completeWave(int wave) {
        broadcastZone(msg("wave-" + wave + "-done")); // "N волна пройдена..."
        Location chestLoc = randomZoneLocation();
        spawnChest(chestLoc, false);
        spawnBeam(chestLoc, Particle.DUST, new Particle.DustOptions(Color.WHITE, 0.8f));
        if (wave <= 5) jumpscare();
    }

    private void spawnWaveMobs(int wave) {
        List<Player> targets = playersInZone();
        int count = switch (wave) { case 1 -> 4; case 2 -> 8; case 3 -> 12; case 4 -> 24; case 5 -> 4; default -> 4; };
        for (int i = 0; i < count; i++) {
            Zombie z = (Zombie) zoneWorld().spawn(spawnLocationAround(targets), Zombie.class);
            if (wave == 5) applyScale(z, 2.0);
            equipZombie(z, wave);
            tagMob(z, wave, false);
            waveMobs.add(z);
        }
        if (wave == 5) {
            Evoker evoker = (Evoker) zoneWorld().spawn(spawnLocationAround(targets), Evoker.class);
            tagMob(evoker, wave, false);
            waveMobs.add(evoker);
        }
    }

    private void tagMob(LivingEntity e, int wave, boolean boss) {
        e.setMetadata(META_MOB, new FixedMetadataValue(this, wave));
        if (boss) e.setMetadata(META_BOSS, new FixedMetadataValue(this, true));
    }

    private Location spawnLocationAround(List<Player> targets) {
        if (!targets.isEmpty()) {
            Player anchor = targets.get(random.nextInt(targets.size()));
            return anchor.getLocation().clone().add(random.nextInt(15) - 7, 0, random.nextInt(15) - 7);
        }
        return randomZoneLocation();
    }

    private void equipZombie(Zombie z, int wave) {
        EntityEquipment eq = z.getEquipment();
        Enchantment prot = Enchantment.PROTECTION, unb = Enchantment.UNBREAKING, th = Enchantment.THORNS;

        switch (wave) {
            case 1 -> {
                eq.setHelmet(item(Material.COPPER_HELMET));
                eq.setChestplate(item(Material.COPPER_CHESTPLATE));
                eq.setLeggings(item(Material.COPPER_LEGGINGS));
                eq.setBoots(item(Material.COPPER_BOOTS));
                eq.setItemInMainHand(item(random.nextBoolean() ? Material.COPPER_AXE : Material.COPPER_SWORD));
            }
            case 2 -> {
                eq.setHelmet(item(Material.GOLDEN_HELMET));
                eq.setChestplate(ench(item(Material.COPPER_CHESTPLATE), prot, 3));
                eq.setLeggings(ench(item(Material.COPPER_LEGGINGS), prot, 3));
                eq.setBoots(ench(item(Material.COPPER_BOOTS), prot, 3));
                eq.setItemInMainHand(ench(item(random.nextBoolean() ? Material.COPPER_AXE : Material.COPPER_SWORD), Enchantment.SHARPNESS, 3));
            }
            case 3 -> {
                eq.setHelmet(ench(item(Material.GOLDEN_HELMET), prot, 3));
                eq.setChestplate(ench(item(Material.GOLDEN_CHESTPLATE), prot, 3));
                eq.setLeggings(ench(item(Material.GOLDEN_LEGGINGS), prot, 3));
                eq.setBoots(ench(item(Material.GOLDEN_BOOTS), prot, 3));
                eq.setItemInMainHand(ench(item(random.nextBoolean() ? Material.COPPER_AXE : Material.COPPER_SWORD), Enchantment.SHARPNESS, 4));
            }
            case 4 -> {
                eq.setHelmet(ench(item(Material.GOLDEN_HELMET), prot, 4));
                eq.setChestplate(ench(item(Material.GOLDEN_CHESTPLATE), prot, 4));
                eq.setLeggings(ench(item(Material.GOLDEN_LEGGINGS), prot, 4));
                eq.setBoots(ench(item(Material.GOLDEN_BOOTS), prot, 4));
                eq.setItemInMainHand(ench(item(random.nextBoolean() ? Material.GOLDEN_AXE : Material.GOLDEN_SWORD), Enchantment.SHARPNESS, 5));
            }
            default -> {
                eq.setHelmet(ench(item(Material.GOLDEN_HELMET), prot, 10, unb, 10));
                eq.setChestplate(ench(item(Material.GOLDEN_CHESTPLATE), prot, 10, unb, 10, th, 5));
                eq.setLeggings(ench(item(Material.GOLDEN_LEGGINGS), prot, 10, unb, 10));
                eq.setBoots(ench(item(Material.GOLDEN_BOOTS), prot, 10, unb, 10));
                eq.setItemInMainHand(ench(item(Material.GOLDEN_AXE), Enchantment.SHARPNESS, 5, unb, 10));
                ItemStack shield = item(Material.SHIELD);
                ench(shield, unb, 10);
                eq.setItemInOffHand(shield);
            }
        }
        // Ванильное выпадение экипировки отключено — работает только наш шанс 5%
        if (eq != null) {
            eq.setHelmetDropChance(0.0f); eq.setChestplateDropChance(0.0f);
            eq.setLeggingsDropChance(0.0f); eq.setBootsDropChance(0.0f);
            eq.setItemInMainHandDropChance(0.0f); eq.setItemInOffHandDropChance(0.0f);
        }
    }

    // ==================== БОСС ====================

    private void spawnBoss() {
        Location loc = spawnLocationAround(playersInZone());
        Zombie boss = (Zombie) zoneWorld().spawn(loc, Zombie.class, spawned -> {
            applyScale(spawned, 3.0);
            double hp = getConfig().getDouble("boss-health", 300.0);
            spawned.getAttribute(Attribute.MAX_HEALTH).setBaseValue(hp);
            spawned.setHealth(hp);
            try { spawned.getAttribute(Attribute.MOVEMENT_SPEED).setBaseValue(0.4); } catch (Exception ignored) {}
            spawned.setCustomNameVisible(true);
            spawned.setCustomName("Фараон Египта");
            spawned.setRemoveWhenFarAway(false);

            EntityEquipment eq = spawned.getEquipment();
            eq.setHelmet(pharaohPiece(Material.GOLDEN_HELMET));
            eq.setChestplate(pharaohPiece(Material.GOLDEN_CHESTPLATE));
            eq.setLeggings(pharaohPiece(Material.GOLDEN_LEGGINGS));
            eq.setBoots(pharaohPiece(Material.GOLDEN_BOOTS));
            ItemStack hoe = item(Material.GOLDEN_HOE);
            ench(hoe, Enchantment.SHARPNESS, 7, Enchantment.UNBREAKING, 10, Enchantment.KNOCKBACK, 10);
            eq.setItemInMainHand(hoe);
            eq.setItemInOffHand(item(Material.TOTEM_OF_UNDYING));
            eq.setHelmetDropChance(0.0f); eq.setChestplateDropChance(0.0f);
            eq.setLeggingsDropChance(0.0f); eq.setBootsDropChance(0.0f);
            eq.setItemInMainHandDropChance(0.0f); eq.setItemInOffHandDropChance(0.0f);
        });

        bossBar = Bukkit.createBossBar("Фараон Египта", BarColor.RED, BarStyle.SEGMENTED_10);
        for (Player p : playersInZone()) bossBar.addPlayer(p);
        tagMob(boss, 6, true);
        waveMobs.add(boss);

        // Негативные зелья падают на игроков раз в 10 секунд — как во дворце испытания
        cloudTask = Bukkit.getScheduler().runTaskTimer(this, () -> {
            List<Player> targets = playersInZone();
            if (targets.isEmpty() || !boss.isValid()) return;
            Player victim = targets.get(random.nextInt(targets.size()));
            zoneWorld().spawn(victim.getLocation().clone().add(0, 10, 0), ThrownPotion.class, potion -> {
                ItemStack stack = new ItemStack(Material.SPLASH_POTION);
                PotionMeta meta = (PotionMeta) stack.getItemMeta();
                PotionType[] bad = { PotionType.STRONG_POISON, PotionType.STRONG_SLOWNESS, PotionType.STRONG_WITHER, PotionType.HARMING };
                meta.setBasePotionType(bad[random.nextInt(bad.length)]);
                stack.setItemMeta(meta);
                potion.setItem(stack);
            });
        }, 200L, 200L);

        // Подкрепления раз в 30 секунд — 4 кадавра из пятой волны
        reinforcementTask = Bukkit.getScheduler().runTaskTimer(this, () -> {
            if (!boss.isValid()) return;
            for (int i = 0; i < 4; i++) {
                Zombie z = (Zombie) zoneWorld().spawn(boss.getLocation().clone().add(random.nextInt(8) - 4, 0, random.nextInt(8) - 4), Zombie.class);
                applyScale(z, 2.0);
                equipZombie(z, 5);
                tagMob(z, 5, false);
                waveMobs.add(z);
            }
        }, 600L, 600L);
    }

    private void applyScale(LivingEntity e, double scale) {
        try {
            if (e.getAttribute(Attribute.SCALE) != null) e.getAttribute(Attribute.SCALE).setBaseValue(scale);
        } catch (Exception ignored) {}
    }

    // ==================== СУНДУКИ И ЛУТ ====================

    private void spawnChest(Location loc, boolean golden) {
        loc.getBlock().setType(Material.CHEST);
        Chest chest = (Chest) loc.getBlock().getState();
        fillChest(chest.getBlockInventory(), golden);
        chest.update();
    }

    private void fillChest(org.bukkit.inventory.Inventory inv, boolean golden) {
        int wave = golden ? 6 : currentWave;
        switch (wave) {
            case 1, 2 -> {
                put(inv, new ItemStack(Material.BREAD, 10 + random.nextInt(55)));
                putPotions(inv, PotionType.STRONG_HEALING, 1, 6);
                putPotions(inv, PotionType.STRONG_HARMING, 1, 4);
            }
            case 3 -> {
                put(inv, new ItemStack(Material.BREAD, 10 + random.nextInt(55)));
                putPotions(inv, PotionType.STRONG_HEALING, 1, 24);
                putPotions(inv, PotionType.STRONG_HARMING, 4, 12);
                put(inv, new ItemStack(Material.ENCHANTED_GOLDEN_APPLE, 4 + random.nextInt(21)));
            }
            case 4 -> {
                putPotions(inv, PotionType.STRONG_HEALING, 1, 24);
                putPotions(inv, PotionType.STRONG_HARMING, 4, 12);
                put(inv, new ItemStack(Material.ENCHANTED_GOLDEN_APPLE, 8 + random.nextInt(41)));
                put(inv, new ItemStack(Material.DIAMOND, 12 + random.nextInt(53)));
            }
            case 5 -> {
                put(inv, new ItemStack(Material.ENCHANTED_GOLDEN_APPLE, 12 + random.nextInt(53)));
                put(inv, new ItemStack(Material.DIAMOND, 12 + random.nextInt(53)));
                put(inv, new ItemStack(Material.TOTEM_OF_UNDYING, 1 + random.nextInt(3)));
                put(inv, new ItemStack(Material.GOLD_BLOCK, 4 + random.nextInt(5)));
            }
            default -> { // финальный сундук с золотым лучом
                put(inv, new ItemStack(Material.DIAMOND, 24 + random.nextInt(41)));
                put(inv, new ItemStack(Material.TOTEM_OF_UNDYING, 2 + random.nextInt(3)));
                put(inv, new ItemStack(Material.GOLD_BLOCK, 12 + random.nextInt(15)));
                put(inv, new ItemStack(Material.DIAMOND_BLOCK, 1 + random.nextInt(3)));
                // Сет слуги Фараона — базовая награда финала: 75% шанс, от 1 до всех 4 предметов
                if (random.nextInt(100) < 75) {
                    List<Material> servant = new ArrayList<>(Arrays.asList(
                            Material.IRON_HELMET, Material.IRON_CHESTPLATE, Material.IRON_LEGGINGS, Material.IRON_BOOTS));
                    Collections.shuffle(servant, random);
                    int pieces = 1 + random.nextInt(4);
                    for (int i = 0; i < pieces; i++) put(inv, servantPiece(servant.get(i)));
                }
                // Наряд Фараона: 30% шанс на один предмет
                if (random.nextInt(100) < 30) {
                    List<Material> pharaoh = Arrays.asList(
                            Material.GOLDEN_HELMET, Material.GOLDEN_CHESTPLATE, Material.GOLDEN_LEGGINGS, Material.GOLDEN_BOOTS);
                    put(inv, pharaohPiece(pharaoh.get(random.nextInt(pharaoh.size()))));
                }
            }
        }
        // Волны 1-5: общий шанс 1% на один предмет золота Фараона
        if (wave < 6 && random.nextInt(100) < 1) {
            List<Material> pharaoh = Arrays.asList(
                    Material.GOLDEN_HELMET, Material.GOLDEN_CHESTPLATE, Material.GOLDEN_LEGGINGS, Material.GOLDEN_BOOTS);
            put(inv, pharaohPiece(pharaoh.get(random.nextInt(pharaoh.size()))));
        }
    }

    private void put(org.bukkit.inventory.Inventory inv, ItemStack stack) {
        HashMap<Integer, ItemStack> left = inv.addItem(stack);
        if (!left.isEmpty()) zoneWorld().dropItemNaturally(zoneCenter(), left.values().iterator().next());
    }

    private void putPotions(org.bukkit.inventory.Inventory inv, PotionType type, int min, int max) {
        int amount = min + random.nextInt(max - min + 1);
        while (amount > 0) {
            int stackSize = Math.min(amount, 16);
            ItemStack potion = new ItemStack(Material.SPLASH_POTION, stackSize);
            PotionMeta meta = (PotionMeta) potion.getItemMeta();
            meta.setBasePotionType(type);
            potion.setItemMeta(meta);
            put(inv, potion);
            amount -= stackSize;
        }
    }

    // ==================== СЕТЫ ====================

    private ItemStack pharaohPiece(Material mat) {
        ItemStack stack = item(mat);
        ItemMeta meta = stack.getItemMeta();
        meta.displayName(Component.text("Наряд Фараона", NamedTextColor.GOLD).decoration(TextDecoration.ITALIC, false));
        meta.lore(List.of(Component.text("Когда-то это было одеянием самого Фараона Египта", NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false)));
        meta.setTrim(new ArmorTrim(TrimMaterial.GOLD, TrimPattern.SNOUT));
        if (mat == Material.GOLDEN_HELMET) {
            // Шлем Фараона работает как тотем бессмертия
            meta.getPersistentDataContainer().set(totemHelmetKey, PersistentDataType.BYTE, (byte) 1);
            ench(stack, Enchantment.RESPIRATION, 5);
        }
        if (mat == Material.GOLDEN_BOOTS) ench(stack, Enchantment.FEATHER_FALLING, 10);
        stack.setItemMeta(meta);
        ench(stack, Enchantment.PROTECTION, 10, Enchantment.UNBREAKING, 10, Enchantment.THORNS, 5, Enchantment.MENDING, 1);
        return stack;
    }

    private ItemStack servantPiece(Material mat) {
        ItemStack stack = item(mat);
        ItemMeta meta = stack.getItemMeta();
        meta.displayName(Component.text("Одеяние слуги Фараона", NamedTextColor.YELLOW).decoration(TextDecoration.ITALIC, false));
        meta.lore(List.of(Component.text("Когда-то это было одеянием самого слуги Фараона Египта который ныне погребен со своим господином", NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false)));
        meta.setTrim(new ArmorTrim(TrimMaterial.GOLD, TrimPattern.SNOUT));
        stack.setItemMeta(meta);
        ench(stack, Enchantment.PROTECTION, 8, Enchantment.UNBREAKING, 8, Enchantment.THORNS, 3, Enchantment.MENDING, 1);
        if (mat == Material.IRON_HELMET) ench(stack, Enchantment.RESPIRATION, 3);
        if (mat == Material.IRON_BOOTS) ench(stack, Enchantment.FEATHER_FALLING, 8);
        return stack;
    }

    // ==================== ДОБЫЧА С МОБОВ И ТОТЕМ-ШЛЕМ ====================

    @EventHandler
    public void onMobDeath(EntityDeathEvent event) {
        LivingEntity dead = event.getEntity();
        if (!dead.hasMetadata(META_MOB)) return;

        if (dead.hasMetadata(META_BOSS)) {
            event.getDrops().clear(); // весь лут босса лежит в сундуке с золотым лучом
            bossDefeated();
            return;
        }

        // Утешительный приз: шанс выбить один предмет из экипировки моба
        event.getDrops().clear();
        if (random.nextInt(100) < getConfig().getInt("consolation-chance", 5)) {
            EntityEquipment eq = dead.getEquipment();
            List<ItemStack> worn = new ArrayList<>();
            if (eq != null) {
                for (ItemStack piece : new ItemStack[]{ eq.getHelmet(), eq.getChestplate(), eq.getLeggings(), eq.getBoots(), eq.getItemInMainHand() }) {
                    if (piece != null && !piece.getType().isAir()) worn.add(piece);
                }
            }
            if (!worn.isEmpty()) event.getDrops().add(worn.get(random.nextInt(worn.size())).clone());
        }
        waveMobs.remove(dead);
    }

    @EventHandler
    public void onLethalDamage(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player player)) return;
        if (!getConfig().getBoolean("totem-helmet-enabled", true)) return;
        if (!eventActive) return;

        ItemStack helmet = player.getInventory().getHelmet();
        if (helmet == null || !helmet.hasItemMeta()) return;
        Byte tag = helmet.getItemMeta().getPersistentDataContainer().get(totemHelmetKey, PersistentDataType.BYTE);
        if (tag == null || tag != (byte) 1) return;

        if (player.getHealth() - event.getFinalDamage() > 0) return; // смерть не грозит

        event.setCancelled(true);
        player.setHealth(10.0);
        player.setGameMode(GameMode.SURVIVAL);
        player.addPotionEffect(new PotionEffect(PotionEffectType.REGENERATION, 900, 1));
        player.addPotionEffect(new PotionEffect(PotionEffectType.ABSORPTION, 100, 1));
        player.addPotionEffect(new PotionEffect(PotionEffectType.FIRE_RESISTANCE, 900, 0));
        player.playSound(player.getLocation(), Sound.ITEM_TOTEM_USE, 1.0f, 1.0f);
        player.getWorld().spawnParticle(Particle.TOTEM_OF_UNDYING, player.getLocation(), 40, 0.5, 1, 0.5, 0.1);
        if (getConfig().getBoolean("boss-helmet-consumes-totem", true)) {
            player.getInventory().setHelmet(null); // шлем расходуется при спасении
        }
    }

    // ==================== СКРИМЕР МЕЖДУ ВОЛНАМИ ====================

    private void jumpscare() {
        if (!getConfig().getBoolean("jumpscare-enabled", true)) return;
        for (Player p : playersInZone()) {
            Sound[] screams = {
                    Sound.ENTITY_WARDEN_ROAR,
                    Sound.ENTITY_GHAST_SCREAM,
                    Sound.ENTITY_ELDER_GUARDIAN_CURSE,
                    Sound.ENTITY_WITHER_SPAWN
            };
            p.playSound(p.getLocation(), screams[random.nextInt(screams.length)], 3.0f, 0.6f + random.nextFloat() * 0.3f);
            // Темнота на 3 секунды + дым и огненные частицы вокруг игрока
            p.addPotionEffect(new PotionEffect(PotionEffectType.DARKNESS, 60, 0));
            Location base = p.getLocation();
            p.getWorld().spawnParticle(Particle.LARGE_SMOKE, base, 60, 1.5, 1.5, 1.5, 0.05);
            p.getWorld().spawnParticle(Particle.SOUL_FIRE_FLAME, base.clone().add(0, 2, 0), 30, 0.5, 1, 0.5, 0.02);
            // Резкая визуальная молния рядом — без урона
            p.getWorld().strikeLightningEffect(base.clone().add(random.nextInt(6) - 3, 0, random.nextInt(6) - 3));
        }
    }

    // ==================== ЛУЧ НАД СУНДУКОМ ====================

    private void spawnBeam(Location loc, Particle particle, Particle.DustOptions dust) {
        if (beamTask != null) beamTask.cancel();
        long end = System.currentTimeMillis() + 10 * 60 * 1000L;
        beamTask = new BukkitRunnable() {
            @Override
            public void run() {
                if (System.currentTimeMillis() > end) { cancel(); beamTask = null; return; }
                for (int i = 0; i < 20; i++) {
                    if (particle == Particle.DUST) {
                        loc.getWorld().spawnParticle(Particle.DUST, loc.clone().add(0.5, i, 0.5), 4, 0.1, 0.1, 0.1, dust);
                    } else {
                        loc.getWorld().spawnParticle(particle, loc.clone().add(0.5, i, 0.5), 4, 0.1, 0.1, 0.1, 0.01);
                    }
                }
            }
        }.runTaskTimer(this, 0L, 20L);
    }

    // ==================== УТИЛИТЫ ====================

    private ItemStack item(Material mat) { return new ItemStack(mat); }

    private ItemStack ench(ItemStack stack, Enchantment... pairs) {
        ItemMeta meta = stack.getItemMeta();
        for (int i = 0; i + 1 < pairs.length; i += 2) meta.addEnchant(pairs[i], pairs[i + 1], true);
        stack.setItemMeta(meta);
        return stack;
    }
}
