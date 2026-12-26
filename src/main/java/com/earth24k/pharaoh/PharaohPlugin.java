package com.earth24k.pharaoh;

import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.boss.BossBar;
import org.bukkit.block.Chest;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.AreaEffectCloud;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Evoker;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Zombie;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ArmorMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.inventory.meta.trim.ArmorTrim;
import org.bukkit.inventory.meta.trim.TrimMaterial;
import org.bukkit.inventory.meta.trim.TrimPattern;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.potion.PotionType;
import org.bukkit.scheduler.BukkitTask;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

public class PharaohPlugin extends JavaPlugin implements Listener {

    private final Random random = new Random();

    private NamespacedKey mobKey;     // метка "моб ивента"
    private NamespacedKey totemKey;   // метка "шлем-тотем Фараона"

    private String worldName;
    private double minX, maxX, minZ, maxZ, yMin, yMax;
    private int hour, minute;
    private String timezone;
    private long waveDurationTicks;
    private int consolationChance;
    private boolean jumpscareEnabled;
    private boolean helmetConsumes;
    private double bossHealth;

    private long nextEventMillis;
    private BukkitTask scheduleTask;

    private boolean eventActive = false;
    private int currentWave = 0;
    private final List<LivingEntity> currentMobs = new ArrayList<>();

    private Zombie boss;
    private BossBar bossBar;
    private BukkitTask bossAbilityTask;
    private BukkitTask bossReinforceTask;
    private BukkitTask beamTask;
    private Location chestLocation;

    private static final String[] WAVE_MESSAGES = {
            "Вы вторглись во владения Фараона!",
            "Покайтесь за свои грехи!",
            "Вы еще живы!?",
            "Не смейте тревожить господина!",
            "Очнулись слуги Фараона...",
            "Вы разозлили Фараона Египта..."
    };

    private static final String[] WAVE_CLEARED = {
            "Первая волна пройдена...",
            "Вторая волна пройдена...",
            "Третья волна пройдена...",
            "Четвертая волна пройдена...",
            "Пятая волна пройдена...",
            "Фараон повержен..."
    };

    @Override
    public void onEnable() {
        saveDefaultConfig();
        mobKey = new NamespacedKey(this, "pharaoh_mob");
        totemKey = new NamespacedKey(this, "pharaoh_totem");
        loadSettings();
        getServer().getPluginManager().registerEvents(this, this);
        initSchedule();
        // проверка расписания раз в 30 секунд
        scheduleTask = getServer().getScheduler().runTaskTimer(this, this::checkSchedule, 20L, 600L);
        getLogger().info("Pharaoh Ascension включён. Следующий ивент: "
                + Instant.ofEpochMilli(nextEventMillis).atZone(ZoneId.of(timezone)));
    }

    @Override
    public void onDisable() {
        cleanupEvent(true);
        if (scheduleTask != null) scheduleTask.cancel();
    }

    private void loadSettings() {
        worldName = getConfig().getString("world", "world");
        minX = getConfig().getDouble("zone.min-x");
        maxX = getConfig().getDouble("zone.max-x");
        minZ = getConfig().getDouble("zone.min-z");
        maxZ = getConfig().getDouble("zone.max-z");
        yMin = getConfig().getDouble("zone.min-y", 50);
        yMax = getConfig().getDouble("zone.max-y", 140);
        hour = getConfig().getInt("time.hour", 20);
        minute = getConfig().getInt("time.minute", 0);
        timezone = getConfig().getString("time.timezone", "Europe/Moscow");
        waveDurationTicks = getConfig().getLong("wave-duration-seconds", 600) * 20L;
        consolationChance = getConfig().getInt("consolation-chance", 5);
        jumpscareEnabled = getConfig().getBoolean("jumpscare-enabled", true);
        helmetConsumes = getConfig().getBoolean("boss-helmet-consumes-totem", true);
        bossHealth = getConfig().getDouble("boss-health", 300);
    }

    // ---------- Расписание: раз в неделю, случайный день, 20:00 МСК ----------

    private void initSchedule() {
        long saved = getConfig().getLong("next-event-millis", 0L);
        if (saved > System.currentTimeMillis()) {
            nextEventMillis = saved;
        } else {
            scheduleNextWeek();
        }
    }

    private void scheduleNextWeek() {
        int day = 1 + random.nextInt(7); // 1 = понедельник ... 7 = воскресенье
        ZoneId zone = ZoneId.of(timezone);
        LocalDate today = ZonedDateTime.now(zone).toLocalDate();
        DayOfWeek target = DayOfWeek.of(day);
        LocalDate date = today.with(java.time.temporal.TemporalAdjusters.nextOrSame(target));
        ZonedDateTime start = ZonedDateTime.of(date, LocalTime.of(hour, minute), zone);
        if (!start.toInstant().isAfter(Instant.now())) {
            start = start.plusWeeks(1);
        }
        nextEventMillis = start.toInstant().toEpochMilli();
        getConfig().set("next-event-millis", nextEventMillis);
        getConfig().set("next-event-day-of-week", day);
        saveConfig();
        getLogger().info("Следующий ивент запланирован: " + start + " (день недели " + day + ")");
    }

    private void checkSchedule() {
        if (eventActive) return;
        if (System.currentTimeMillis() >= nextEventMillis) {
            scheduleNextWeek(); // заранее назначаем следующую неделю
            startEvent();
        }
    }

    // ---------- Зона ----------

    private World world() {
        return Bukkit.getWorld(worldName);
    }

    private boolean inZone(Player p) {
        World w = world();
        if (w == null || !p.getWorld().equals(w)) return false;
        if (p.isDead() || p.getGameMode() == GameMode.SPECTATOR) return false;
        Location l = p.getLocation();
        return l.getX() >= minX && l.getX() <= maxX
                && l.getZ() >= minZ && l.getZ() <= maxZ
                && l.getY() >= yMin && l.getY() <= yMax;
    }

    private List<Player> zonePlayers() {
        List<Player> list = new ArrayList<>();
        World w = world();
        if (w == null) return list;
        for (Player p : w.getPlayers()) {
            if (inZone(p)) list.add(p);
        }
        return list;
    }

    private void toZone(String msg) {
        for (Player p : zonePlayers()) {
            p.sendMessage(msg);
        }
    }

    // ---------- Запуск ивента и волн ----------

    private void startEvent() {
        eventActive = true;
        currentWave = 1;
        getLogger().info("Ивент «Восхождение Фараона» начался!");
        startWave(1);
        // каждые 10 минут - следующая волна (итого час на 6 волн)
        getServer().getScheduler().runTaskTimer(this, this::waveTick, waveDurationTicks, waveDurationTicks);
    }

    private void waveTick() {
        if (!eventActive) return;
        // волна не зачищена вовремя?
        boolean cleared = currentMobs.isEmpty() || currentMobs.stream().noneMatch(this::alive);
        if (!cleared) {
            failEvent();
            return;
        }
        if (currentWave >= 6) {
            // боссовая волна не ограничена по времени
            return;
        }
        currentWave++;
        startWave(currentWave);
    }

    private boolean alive(LivingEntity e) {
        return e.isValid() && !e.isDead();
    }

    private void startWave(int wave) {
        currentMobs.clear();
        World w = world();
        if (w == null) return;

        List<Player> players = zonePlayers();
        String msg = ChatColor.GOLD + WAVE_MESSAGES[wave - 1];
        for (Player p : players) {
            p.sendMessage(msg);
            p.playSound(p.getLocation(), Sound.ENTITY_WITHER_SPAWN, 0.7f, 0.6f);
        }

        if (players.isEmpty()) {
            players.add(null); // спавним от центра зоны, если никого нет
        }

        switch (wave) {
            case 1 -> spawnWave1(players);
            case 2 -> spawnWave2(players);
            case 3 -> spawnWave3(players);
            case 4 -> spawnWave4(players);
            case 5 -> spawnWave5(players);
            case 6 -> spawnBoss(players);
        }
    }

    private Location nearPlayer(List<Player> players) {
        Player p = players.get(random.nextInt(players.size()));
        if (p == null) return zoneCenter();
        double dx = (random.nextDouble() * 12 + 6) * (random.nextBoolean() ? 1 : -1);
        double dz = (random.nextDouble() * 12 + 6) * (random.nextBoolean() ? 1 : -1);
        Location l = p.getLocation().add(dx, 0, dz);
        if (l.getX() < minX) l.setX(minX);
        if (l.getX() > maxX) l.setX(maxX);
        if (l.getZ() < minZ) l.setZ(minZ);
        if (l.getZ() > maxZ) l.setZ(maxZ);
        return groundAt(l);
    }

    private Location zoneCenter() {
        return groundAt(new Location(world(), (minX + maxX) / 2, 70, (minZ + maxZ) / 2));
    }

    private Location groundAt(Location l) {
        World w = world();
        if (w == null) return l;
        Location g = w.getHighestBlockAt(l).getLocation().add(0.5, 1, 0.5);
        g.setYaw(0);
        g.setPitch(0);
        return g;
    }

    private void tag(LivingEntity e) {
        e.getPersistentDataContainer().set(mobKey, PersistentDataType.BYTE, (byte) 1);
        e.setRemoveWhenFarAway(false);
        currentMobs.add(e);
    }

    private void noVanillaDrops(LivingEntity e) {
        EntityEquipment eq = e.getEquipment();
        if (eq != null) {
            eq.setHelmetDropChance(0f);
            eq.setChestplateDropChance(0f);
            eq.setLeggingsDropChance(0f);
            eq.setBootsDropChance(0f);
            eq.setItemInMainHandDropChance(0f);
            eq.setItemInOffHandDropChance(0f);
        }
    }

    // ---------- Волны 1-4: обычные кадавры ----------

    private void spawnWave1(List<Player> players) {
        for (int i = 0; i < 4; i++) {
            Zombie z = (Zombie) world().spawnEntity(nearPlayer(players), EntityType.ZOMBIE);
            equipZombie(z, armor(Material.COPPER_HELMET, false, 0, 0), armor(Material.COPPER_CHESTPLATE, false, 0, 0),
                    armor(Material.COPPER_LEGGINGS, false, 0, 0), armor(Material.COPPER_BOOTS, false, 0, 0),
                    copperWeapon(false), null);
            tag(z);
        }
    }

    private void spawnWave2(List<Player> players) {
        for (int i = 0; i < 8; i++) {
            Zombie z = (Zombie) world().spawnEntity(nearPlayer(players), EntityType.ZOMBIE);
            EntityEquipment eq = z.getEquipment();
            eq.setHelmet(armor(Material.GOLDEN_HELMET, true, 4, 6));
            eq.setChestplate(armor(Material.COPPER_CHESTPLATE, true, 4, 6));
            eq.setLeggings(armor(Material.COPPER_LEGGINGS, true, 4, 6));
            eq.setBoots(armor(Material.COPPER_BOOTS, true, 4, 6));
            eq.setItemInMainHand(copperWeapon(true));
            noVanillaDrops(z);
            tag(z);
        }
    }

    private void spawnWave3(List<Player> players) {
        for (int i = 0; i < 12; i++) {
            Zombie z = (Zombie) world().spawnEntity(nearPlayer(players), EntityType.ZOMBIE);
            EntityEquipment eq = z.getEquipment();
            eq.setHelmet(armor(Material.GOLDEN_HELMET, true, 6, 8));
            eq.setChestplate(armor(Material.GOLDEN_CHESTPLATE, true, 6, 8));
            eq.setLeggings(armor(Material.GOLDEN_LEGGINGS, true, 6, 8));
            eq.setBoots(armor(Material.GOLDEN_BOOTS, true, 6, 8));
            eq.setItemInMainHand(copperWeapon(true));
            noVanillaDrops(z);
            tag(z);
        }
    }

    private void spawnWave4(List<Player> players) {
        for (int i = 0; i < 24; i++) {
            Zombie z = (Zombie) world().spawnEntity(nearPlayer(players), EntityType.ZOMBIE);
            EntityEquipment eq = z.getEquipment();
            eq.setHelmet(armor(Material.GOLDEN_HELMET, true, 8, 10));
            eq.setChestplate(armor(Material.GOLDEN_CHESTPLATE, true, 8, 10));
            eq.setLeggings(armor(Material.GOLDEN_LEGGINGS, true, 8, 10));
            eq.setBoots(armor(Material.GOLDEN_BOOTS, true, 8, 10));
            eq.setItemInMainHand(goldWeapon(true));
            noVanillaDrops(z);
            tag(z);
        }
    }

    // ---------- Волна 5: гиганты + призыватель ----------

    private void spawnWave5(List<Player> players) {
        for (int i = 0; i < 4; i++) {
            Zombie z = (Zombie) world().spawnEntity(nearPlayer(players), EntityType.ZOMBIE);
            z.getAttribute(Attribute.SCALE).setBaseValue(2.0);
            equipGiant(z);
            tag(z);
        }
        Evoker evoker = (Evoker) world().spawnEntity(nearPlayer(players), EntityType.EVOKER);
        evoker.setCustomName(ChatColor.GOLD + "Жрец Фараона");
        evoker.setCustomNameVisible(true);
        tag(evoker);
    }

    private void equipGiant(Zombie z) {
        EntityEquipment eq = z.getEquipment();
        eq.setHelmet(armor(Material.GOLDEN_HELMET, true, 10, 10));
        eq.setChestplate(armor(Material.GOLDEN_CHESTPLATE, true, 10, 10));
        eq.setLeggings(armor(Material.GOLDEN_LEGGINGS, true, 10, 10));
        eq.setBoots(armor(Material.GOLDEN_BOOTS, true, 10, 10));
        ItemStack axe = new ItemStack(Material.GOLDEN_AXE);
        ItemMeta meta = axe.getItemMeta();
        meta.addEnchantment(Enchantment.SHARPNESS, 5);
        meta.addEnchantment(Enchantment.UNBREAKING, 10);
        axe.setItemMeta(meta);
        eq.setItemInMainHand(axe);
        ItemStack shield = new ItemStack(Material.SHIELD);
        ItemMeta sm = shield.getItemMeta();
        sm.addEnchantment(Enchantment.UNBREAKING, 3);
        shield.setItemMeta(sm);
        eq.setItemInOffHand(shield);
        noVanillaDrops(z);
    }

    // ---------- Волна 6: босс ----------

    private void spawnBoss(List<Player> players) {
        Location l = players.get(0) == null ? zoneCenter() : nearPlayer(players);
        boss = (Zombie) world().spawnEntity(l, EntityType.ZOMBIE);
        boss.getAttribute(Attribute.SCALE).setBaseValue(3.0);
        boss.setCustomName(ChatColor.GOLD + "" + ChatColor.BOLD + "Фараон Египта");
        boss.setCustomNameVisible(true);
        boss.setMaxHealth(bossHealth);
        boss.setHealth(bossHealth);

        EntityEquipment eq = boss.getEquipment();
        eq.setHelmet(armor(Material.GOLDEN_HELMET, true, 10, 10));
        eq.setChestplate(armor(Material.GOLDEN_CHESTPLATE, true, 10, 10));
        eq.setLeggings(armor(Material.GOLDEN_LEGGINGS, true, 10, 10));
        eq.setBoots(armor(Material.GOLDEN_BOOTS, true, 10, 10));
        ItemStack hoe = new ItemStack(Material.GOLDEN_HOE);
        ItemMeta hm = hoe.getItemMeta();
        hm.addEnchantment(Enchantment.SHARPNESS, 7);
        hm.addEnchantment(Enchantment.UNBREAKING, 10);
        hm.addEnchantment(Enchantment.KNOCKBACK, 10);
        hoe.setItemMeta(hm);
        eq.setItemInMainHand(hoe);
        eq.setItemInOffHand(new ItemStack(Material.TOTEM_OF_UNDYING));
        noVanillaDrops(boss);

        bossBar = Bukkit.createBossBar(ChatColor.GOLD + "" + ChatColor.BOLD + "Фараон Египта",
                BarColor.RED, BarStyle.SEGMENTED_10);
        bossBar.setProgress(1.0);
        for (Player p : zonePlayers()) bossBar.addPlayer(p);

        tag(boss);

        // облака негативных зелий над игроками (как во дворце испытания)
        bossAbilityTask = getServer().getScheduler().runTaskTimer(this, () -> {
            if (!alive(boss)) return;
            List<Player> ps = zonePlayers();
            if (ps.isEmpty()) return;
            Player target = ps.get(random.nextInt(ps.size()));
            PotionType[] bad = {PotionType.POISON, PotionType.SLOWNESS, PotionType.STRONG_POISON, PotionType.HARMING};
            PotionType type = bad[random.nextInt(bad.length)];
            AreaEffectCloud cloud = (AreaEffectCloud) world().spawnEntity(
                    target.getLocation().add(0, -1, 0), EntityType.AREA_EFFECT_CLOUD);
            cloud.setBasePotionType(type);
            cloud.setRadius(3.0f);
            cloud.setDuration(100);
            cloud.setWaitTime(0);
        }, 200L, 200L);

        // подкрепление раз в 30 секунд - 4 кадавра со снаряжением 5-й волны
        bossReinforceTask = getServer().getScheduler().runTaskTimer(this, () -> {
            if (!alive(boss)) return;
            List<Player> ps = zonePlayers();
            if (ps.isEmpty()) return;
            for (int i = 0; i < 4; i++) {
                Zombie z = (Zombie) world().spawnEntity(nearPlayer(ps), EntityType.ZOMBIE);
                z.setCustomName(ChatColor.YELLOW + "Слуга Фараона");
                z.setCustomNameVisible(true);
                equipGiant(z);
                tag(z);
            }
        }, 600L, 600L);
    }

    @EventHandler
    public void onBossDamage(EntityDamageEvent e) {
        if (boss != null && e.getEntity().equals(boss) && bossBar != null) {
            double hp = Math.max(0, boss.getHealth() - e.getFinalDamage());
            bossBar.setProgress(Math.min(1.0, Math.max(0.0, hp / boss.getMaxHealth())));
        }
    }

    // ---------- Смерть мобов: утешительный дроп и зачистка волны ----------

    @EventHandler
    public void onMobDeath(EntityDeathEvent e) {
        PersistentDataContainer pdc = e.getEntity().getPersistentDataContainer();
        if (!pdc.has(mobKey, PersistentDataType.BYTE)) return;

        e.getDrops().clear();
        LivingEntity dead = e.getEntity();

        // утешительный приз: 5% шанс выбить один из предметов на мобе
        if (dead != boss && consolationChance > 0) {
            List<ItemStack> carried = new ArrayList<>();
            EntityEquipment eq = dead.getEquipment();
            if (eq != null) {
                for (ItemStack it : new ItemStack[]{eq.getHelmet(), eq.getChestplate(),
                        eq.getLeggings(), eq.getBoots(), eq.getItemInMainHand(), eq.getItemInOffHand()}) {
                    if (it != null && !it.getType().isAir()) carried.add(it);
                }
            }
            if (!carried.isEmpty() && random.nextInt(100) < consolationChance) {
                world().dropItemNaturally(dead.getLocation(), carried.get(random.nextInt(carried.size())).clone());
            }
        }

        if (dead.equals(boss)) {
            bossDefeated();
            return;
        }

        currentMobs.remove(dead);
        if (currentWave >= 1 && currentWave <= 5 && currentMobs.stream().noneMatch(this::alive)) {
            waveCleared();
        }
    }

    private void waveCleared() {
        toZone(ChatColor.GOLD + WAVE_CLEARED[currentWave - 1]);
        spawnChest(false);
        if (currentWave <= 5 && jumpscareEnabled) {
            jumpscare();
        }
    }

    // ---------- Скример после волны ----------

    private void jumpscare() {
        Sound[] scares = {
                Sound.ENTITY_WARDEN_ROAR,
                Sound.ENTITY_GHAST_SCREAM,
                Sound.ENTITY_ELDER_GUARDIAN_CURSE,
                Sound.ENTITY_WITHER_SPAWN
        };
        for (Player p : zonePlayers()) {
            p.playSound(p.getLocation(), scares[random.nextInt(scares.length)], 1.0f, 0.6f);
            p.addPotionEffect(new PotionEffect(PotionEffectType.DARKNESS, 60, 0, false, false));
            Location l = p.getLocation();
            world().spawnParticle(Particle.LARGE_SMOKE, l.clone().add(0, 1, 0), 30, 1.0, 1.0, 1.0, 0.02);
            world().spawnParticle(Particle.SOUL_FIRE_FLAME, l.clone().add(0, 1.5, 0), 15, 0.6, 0.8, 0.6, 0.01);
            // визуальная молния без урона - для испуга
            world().strikeLightningEffect(l.clone().add(4, 0, 4));
        }
    }

    // ---------- Победа над боссом ----------

    private void bossDefeated() {
        boss = null;
        if (bossBar != null) {
            bossBar.removeAll();
            bossBar = null;
        }
        if (bossAbilityTask != null) { bossAbilityTask.cancel(); bossAbilityTask = null; }
        if (bossReinforceTask != null) { bossReinforceTask.cancel(); bossReinforceTask = null; }

        Bukkit.broadcastMessage(ChatColor.GOLD + "" + ChatColor.BOLD + "Фараон погиб...");

        for (Player p : zonePlayers()) {
            // молнии и страшные крики
            p.playSound(p.getLocation(), Sound.ENTITY_WITHER_SPAWN, 1.0f, 0.5f);
            p.playSound(p.getLocation(), Sound.ENTITY_EVOKER_CAST_SPELL, 1.0f, 0.4f);
            world().strikeLightning(p.getLocation().add(2, 0, 2));
            world().strikeLightning(p.getLocation().add(-2, 0, -2));
            world().strikeLightningEffect(p.getLocation().add(3, 0, -3));
        }

        spawnChest(true);
        finishEvent();
    }

    // ---------- Провал: волна не зачищена за 10 минут ----------

    private void failEvent() {
        toZone(ChatColor.DARK_RED + "" + ChatColor.BOLD + "Фараон не пробудится...");
        for (Player p : zonePlayers()) {
            p.playSound(p.getLocation(), Sound.ENTITY_WITHER_SPAWN, 1.0f, 0.4f);
            world().strikeLightning(p.getLocation());
            world().strikeLightningEffect(p.getLocation().add(3, 0, 3));
        }
        cleanupEvent(false);
    }

    private void finishEvent() {
        currentWave = 0;
        currentMobs.clear();
        eventActive = false;
    }

    private void cleanupEvent(boolean shutdown) {
        // убрать оставшихся мобов ивента
        for (LivingEntity e : new ArrayList<>(currentMobs)) {
            if (alive(e)) {
                if (e.getPersistentDataContainer().has(mobKey, PersistentDataType.BYTE)) {
                    e.remove();
                }
            }
        }
        currentMobs.clear();
        boss = null;
        if (bossBar != null) { bossBar.removeAll(); bossBar = null; }
        if (bossAbilityTask != null) { bossAbilityTask.cancel(); bossAbilityTask = null; }
        if (bossReinforceTask != null) { bossReinforceTask.cancel(); bossReinforceTask = null; }
        if (beamTask != null) { beamTask.cancel(); beamTask = null; }
        eventActive = false;
        currentWave = 0;
    }

    // ---------- Сундук с лучом и лут ----------

    private void spawnChest(boolean bossChest) {
        World w = world();
        if (w == null) return;
        List<Player> players = zonePlayers();
        Location loc = players.isEmpty() ? zoneCenter() : nearPlayer(players);
        chestLocation = loc.clone();

        loc.getBlock().setType(Material.CHEST);
        if (loc.getBlock().getState() instanceof Chest chest) {
            fillChest(chest, bossChest);
        }

        // луч над сундуком
        Particle particle = bossChest ? Particle.WAX_ON : Particle.END_ROD;
        beamTask = getServer().getScheduler().runTaskTimer(this, new Runnable() {
            int ticks = 0;
            @Override
            public void run() {
                ticks += 10;
                if (ticks >= 20L * 600) { // луч светит 10 минут
                    if (beamTask != null) beamTask.cancel();
                    return;
                }
                World ww = world();
                if (ww == null) return;
                for (double y = 0; y < 12; y += 0.6) {
                    ww.spawnParticle(particle, chestLocation.clone().add(0, 1 + y, 0), 2, 0.05, 0.05, 0.05, 0);
                }
            }
        }, 10L, 10L);
    }

    private void fillChest(Chest chest, boolean bossChest) {
        chest.getInventory().clear();

        if (!bossChest) {
            switch (currentWave) {
                case 1 -> {
                    chest.getInventory().addItem(randItem(Material.BREAD, 10, 64));
                    addRange(chest, potion(PotionType.HEALING), 1, 6);
                    addRange(chest, potion(PotionType.HARMING), 1, 4);
                    maybePharaoh(chest, 1);
                }
                case 2 -> {
                    chest.getInventory().addItem(randItem(Material.BREAD, 10, 64));
                    addRange(chest, potion(PotionType.HEALING), 1, 6);
                    addRange(chest, potion(PotionType.HARMING), 1, 4);
                    maybePharaoh(chest, 1);
                }
                case 3 -> {
                    chest.getInventory().addItem(randItem(Material.BREAD, 10, 64));
                    addRange(chest, potion(PotionType.HEALING), 1, 24);
                    addRange(chest, potion(PotionType.HARMING), 4, 12);
                    addRange(chest, new ItemStack(Material.ENCHANTED_GOLDEN_APPLE), 4, 24);
                    maybePharaoh(chest, 1);
                }
                case 4 -> {
                    addRange(chest, potion(PotionType.HEALING), 1, 24);
                    addRange(chest, potion(PotionType.HARMING), 4, 12);
                    addRange(chest, new ItemStack(Material.ENCHANTED_GOLDEN_APPLE), 8, 48);
                    addRange(chest, new ItemStack(Material.DIAMOND), 12, 64);
                    maybePharaoh(chest, 1);
                }
                case 5 -> {
                    addRange(chest, new ItemStack(Material.ENCHANTED_GOLDEN_APPLE), 12, 64);
                    addRange(chest, new ItemStack(Material.DIAMOND), 12, 64);
                    addRange(chest, new ItemStack(Material.TOTEM_OF_UNDYING), 1, 3);
                    addRange(chest, new ItemStack(Material.GOLD_BLOCK), 4, 8);
                    maybePharaoh(chest, 1);
                }
            }
        } else {
            addRange(chest, new ItemStack(Material.DIAMOND), 24, 64);
            addRange(chest, new ItemStack(Material.TOTEM_OF_UNDYING), 2, 4);
            addRange(chest, new ItemStack(Material.GOLD_BLOCK), 12, 26);
            addRange(chest, new ItemStack(Material.DIAMOND_BLOCK), 1, 3);
            // 75%: железный сет слуги Фараона, от 1 до 4 предметов
            if (random.nextInt(100) < 75) {
                int pieces = 1 + random.nextInt(4);
                List<Material> set = new ArrayList<>(List.of(
                        Material.IRON_HELMET, Material.IRON_CHESTPLATE,
                        Material.IRON_LEGGINGS, Material.IRON_BOOTS));
                java.util.Collections.shuffle(set, random);
                for (int i = 0; i < pieces; i++) {
                    chest.getInventory().addItem(servantPiece(set.get(i)));
                }
            }
            // 30%: один предмет сета Фараона
            if (random.nextInt(100) < 30) {
                chest.getInventory().addItem(pharaohPiece());
            }
        }
    }

    private void addRange(Chest chest, ItemStack sample, int min, int max) {
        ItemStack stack = sample.clone();
        stack.setAmount(min + random.nextInt(max - min + 1));
        chest.getInventory().addItem(stack);
    }

    private ItemStack randItem(Material m, int min, int max) {
        ItemStack it = new ItemStack(m);
        it.setAmount(min + random.nextInt(max - min + 1));
        return it;
    }

    private ItemStack potion(PotionType type) {
        ItemStack it = new ItemStack(Material.POTION);
        PotionMeta meta = (PotionMeta) it.getItemMeta();
        meta.setBasePotionType(type);
        it.setItemMeta(meta);
        return it;
    }

    private void maybePharaoh(Chest chest, int chancePercent) {
        if (random.nextInt(100) < chancePercent) {
            chest.getInventory().addItem(pharaohPiece());
        }
    }

    // ---------- Уникальные предметы ----------

    private ItemStack pharaohPiece() {
        Material[] set = {Material.GOLDEN_HELMET, Material.GOLDEN_CHESTPLATE,
                Material.GOLDEN_LEGGINGS, Material.GOLDEN_BOOTS};
        return goldPiece(set[random.nextInt(set.length)]);
    }

    private ItemStack goldPiece(Material material) {
        ItemStack it = new ItemStack(material);
        ItemMeta raw = it.getItemMeta();
        if (!(raw instanceof ArmorMeta meta)) return it;
        try {
            meta.setTrim(new ArmorTrim(TrimMaterial.GOLD, TrimPattern.SNOUT));
        } catch (Exception ignored) {
        }
        meta.setDisplayName(ChatColor.GOLD + "" + ChatColor.BOLD + "Наряд Фараона");
        meta.setLore(List.of(ChatColor.GRAY + "Когда-то это было одеянием самого Фараона Египта"));
        meta.addEnchantment(Enchantment.PROTECTION, 10);
        meta.addEnchantment(Enchantment.UNBREAKING, 10);
        meta.addEnchantment(Enchantment.THORNS, 5);
        meta.addEnchantment(Enchantment.MENDING, 1);
        if (material == Material.GOLDEN_HELMET) {
            meta.addEnchantment(Enchantment.RESPIRATION, 3);
            // помечаем шлем как тотем Фараона
            meta.getPersistentDataContainer().set(totemKey, PersistentDataType.BYTE, (byte) 1);
        }
        if (material == Material.GOLDEN_BOOTS) {
            meta.addEnchantment(Enchantment.FEATHER_FALLING, 8);
        }
        it.setItemMeta(meta);
        return it;
    }

    private ItemStack servantPiece(Material material) {
        ItemStack it = new ItemStack(material);
        ItemMeta raw = it.getItemMeta();
        if (!(raw instanceof ArmorMeta meta)) return it;
        try {
            meta.setTrim(new ArmorTrim(TrimMaterial.GOLD, TrimPattern.SNOUT));
        } catch (Exception ignored) {
        }
        meta.setDisplayName(ChatColor.AQUA + "" + ChatColor.BOLD + "Одеяние слуги Фараона");
        meta.setLore(List.of(ChatColor.GRAY
                + "Когда-то это было одеянием самого слуги Фараона Египта который ныне погребен со своим господином"));
        meta.addEnchantment(Enchantment.PROTECTION, 8);
        meta.addEnchantment(Enchantment.UNBREAKING, 8);
        meta.addEnchantment(Enchantment.THORNS, 3);
        meta.addEnchantment(Enchantment.MENDING, 1);
        if (material == Material.IRON_HELMET) {
            meta.addEnchantment(Enchantment.RESPIRATION, 3);
        }
        if (material == Material.IRON_BOOTS) {
            meta.addEnchantment(Enchantment.FEATHER_FALLING, 8);
        }
        it.setItemMeta(meta);
        return it;
    }

    // ---------- Вспомогательная экипировка мобов ----------

    private ItemStack armor(Material m, boolean ench, int prot, int unb) {
        ItemStack it = new ItemStack(m);
        ItemMeta meta = it.getItemMeta();
        if (ench) {
            meta.addEnchantment(Enchantment.PROTECTION, prot);
            meta.addEnchantment(Enchantment.UNBREAKING, unb);
        }
        it.setItemMeta(meta);
        return it;
    }

    private ItemStack copperWeapon(boolean ench) {
        Material m = random.nextBoolean() ? Material.COPPER_AXE : Material.COPPER_SWORD;
        ItemStack it = new ItemStack(m);
        ItemMeta meta = it.getItemMeta();
        if (ench) {
            meta.addEnchantment(Enchantment.SHARPNESS, 4);
            meta.addEnchantment(Enchantment.UNBREAKING, 5);
        }
        it.setItemMeta(meta);
        return it;
    }

    private ItemStack goldWeapon(boolean ench) {
        Material m = random.nextBoolean() ? Material.GOLDEN_AXE : Material.GOLDEN_SWORD;
        ItemStack it = new ItemStack(m);
        ItemMeta meta = it.getItemMeta();
        if (ench) {
            meta.addEnchantment(Enchantment.SHARPNESS, 5);
            meta.addEnchantment(Enchantment.UNBREAKING, 8);
        }
        it.setItemMeta(meta);
        return it;
    }

    private void equipZombie(Zombie z, ItemStack helmet, ItemStack chest, ItemStack legs, ItemStack boots,
                             ItemStack main, ItemStack off) {
        EntityEquipment eq = z.getEquipment();
        eq.setHelmet(helmet);
        eq.setChestplate(chest);
        eq.setLeggings(legs);
        eq.setBoots(boots);
        eq.setItemInMainHand(main);
        if (off != null) eq.setItemInOffHand(off);
        noVanillaDrops(z);
    }

    // ---------- Шлем Фараона как тотем ----------

    @EventHandler
    public void onPlayerDeath(PlayerDeathEvent e) {
        Player p = e.getEntity();
        ItemStack helmet = p.getInventory().getHelmet();
        if (helmet == null || !helmet.hasItemMeta()) return;
        PersistentDataContainer pdc = helmet.getItemMeta().getPersistentDataContainer();
        if (!pdc.has(totemKey, PersistentDataType.BYTE)) return;

        // спасаем игрока как тотем бессмертия
        e.setCancelled(true);
        if (helmetConsumes) {
            p.getInventory().setHelmet(null);
        }
        p.setHealth(Math.max(1.0, p.getAttribute(Attribute.MAX_HEALTH).getValue()));
        p.setFireTicks(0);
        p.addPotionEffect(new PotionEffect(PotionEffectType.REGENERATION, 20L * 40, 1));
        p.addPotionEffect(new PotionEffect(PotionEffectType.ABSORPTION, 20L * 5, 1));
        p.addPotionEffect(new PotionEffect(PotionEffectType.FIRE_RESISTANCE, 20L * 40, 0));
        p.playSound(p.getLocation(), Sound.ITEM_TOTEM_USE, 1.0f, 1.0f);
    }
}
