package com.earth24k.pharaoh;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.boss.BossBar;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Chest;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Giant;
import org.bukkit.entity.Husk;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.WitherSkeleton;
import org.bukkit.entity.Zombie;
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
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.Set;
import java.util.TimeZone;

public class PharaohPlugin extends JavaPlugin implements Listener {

    private final Random random = new Random();

    private NamespacedKey mobKey;
    private World zoneWorld;
    private double centerX;
    private double centerZ;
    private int radius;

    private boolean active = false;
    private int currentWave = 0;
    private final List<LivingEntity> waveMobs = new ArrayList<>();
    private final Set<Integer> announced = new HashSet<>();

    private BukkitTask waveCheckTask;
    private BukkitTask bossAbilityTask;
    private BukkitTask beamTask;

    private BossBar bossBar;
    private LivingEntity boss;
    private int bossAbilityCycle = 0;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        mobKey = new NamespacedKey(this, "pharaoh_mob");
        Bukkit.getPluginManager().registerEvents(this, this);
        if (getCommand("pharaoh") != null) {
            getCommand("pharaoh").setExecutor(this);
        }
        Bukkit.getScheduler().runTaskTimer(this, this::tickClock, 20L, 20L * 60L);
        getLogger().info("Pharaoh Ascension включён. Ивент: " + getConfig().getString("day", "MONDAY")
                + " в " + getConfig().getInt("start-hour", 20) + ":00 МСК");
    }

    @Override
    public void onDisable() {
        endEvent(false);
    }

    // ============ ПЛАНИРОВЩИК ============

    private void tickClock() {
        String day = getConfig().getString("day", "MONDAY").toUpperCase(Locale.ROOT);
        int hour = getConfig().getInt("start-hour", 20);
        Calendar cal = Calendar.getInstance(TimeZone.getTimeZone("Europe/Moscow"));
        String today = dayName(cal.get(Calendar.DAY_OF_WEEK));
        int nowHour = cal.get(Calendar.HOUR_OF_DAY);
        int nowMinute = cal.get(Calendar.MINUTE);
        if (active) return;
        if (today.equals(day)) {
            int minutesTo = (hour - nowHour) * 60 - nowMinute;
            if (minutesTo == 60 || minutesTo == 30 || minutesTo == 10 || minutesTo == 5 || minutesTo == 1) {
                if (announced.add(minutesTo)) {
                    Bukkit.broadcastMessage(ChatColor.GOLD + "[Фараон] " + ChatColor.WHITE
                            + "Песок дрожит... Фараон пробудится через " + minutesTo + " мин! Координаты зоны: "
                            + ChatColor.GOLD + "X: " + (int) getConfig().getDouble("center-x", 0)
                            + " Z: " + (int) getConfig().getDouble("center-z", 0));
                }
            } else if (minutesTo == 0 && nowMinute == 0 && announced.add(0)) {
                startEvent();
            }
        } else {
            announced.clear();
        }
    }

    private String dayName(int dow) {
        switch (dow) {
            case Calendar.MONDAY: return "MONDAY";
            case Calendar.TUESDAY: return "TUESDAY";
            case Calendar.WEDNESDAY: return "WEDNESDAY";
            case Calendar.THURSDAY: return "THURSDAY";
            case Calendar.FRIDAY: return "FRIDAY";
            case Calendar.SATURDAY: return "SATURDAY";
            default: return "SUNDAY";
        }
    }

    // ============ КОМАНДЫ ============

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0) {
            sender.sendMessage(ChatColor.GOLD + "[Фараон] " + ChatColor.WHITE + "Ивент: "
                    + (active ? ChatColor.GREEN + "идёт, волна " + currentWave : ChatColor.RED + "не активен")
                    + ChatColor.WHITE + ". Живых мобов: " + waveMobs.size());
            return true;
        }
        if (args[0].equalsIgnoreCase("start") && sender.hasPermission("pharaoh.admin")) {
            if (active) {
                sender.sendMessage(ChatColor.GOLD + "[Фараон] " + ChatColor.RED + "Ивент уже идёт.");
            } else {
                startEvent();
                sender.sendMessage(ChatColor.GOLD + "[Фараон] " + ChatColor.WHITE + "Ивент запущен вручную.");
            }
            return true;
        }
        if (args[0].equalsIgnoreCase("stop") && sender.hasPermission("pharaoh.admin")) {
            endEvent(true);
            sender.sendMessage(ChatColor.GOLD + "[Фараон] " + ChatColor.WHITE + "Ивент остановлен.");
            return true;
        }
        if (args[0].equalsIgnoreCase("status")) {
            sender.sendMessage(ChatColor.GOLD + "[Фараон] " + ChatColor.WHITE + "Ивент: "
                    + (active ? "идёт, волна " + currentWave : "не активен")
                    + ". Живых мобов: " + waveMobs.size());
            return true;
        }
        sender.sendMessage(ChatColor.GOLD + "[Фараон] " + ChatColor.WHITE + "Команды: /pharaoh start, /pharaoh stop, /pharaoh status");
        return true;
    }

    // ============ СТАРТ ИВЕНТА ============

    private void startEvent() {
        if (active) return;
        zoneWorld = Bukkit.getWorld(getConfig().getString("world", "world"));
        if (zoneWorld == null) {
            getLogger().warning("Мир ивента не найден: " + getConfig().getString("world", "world"));
            return;
        }
        centerX = getConfig().getDouble("center-x", 0);
        centerZ = getConfig().getDouble("center-z", 0);
        radius = getConfig().getInt("radius", 50);
        active = true;
        currentWave = 0;
        boss = null;
        bossAbilityCycle = 0;
        Bukkit.broadcastMessage(ChatColor.GOLD + "======== ВОСХОЖДЕНИЕ ФАРАОНА ========");
        Bukkit.broadcastMessage(ChatColor.WHITE + "Песок вздымается над руинами! Первая волна через 30 секунд.");
        Bukkit.broadcastMessage(ChatColor.GRAY + "Зона: X: " + (int) centerX + " Z: " + (int) centerZ
                + " (радиус " + radius + ")");
        zoneWorld.playSound(new Location(zoneWorld, centerX, 64, centerZ),
                Sound.ENTITY_WITHER_SPAWN, 2.0f, 0.6f);
        Bukkit.getScheduler().runTaskLater(this, () -> startWave(1), 20L * 30L);
    }

    // ============ ВОЛНЫ ============

    private void startWave(int wave) {
        if (!active) return;
        currentWave = wave;
        waveMobs.clear();
        if (wave <= 5) {
            int count = 6 + wave * 4;
            for (int i = 0; i < count; i++) {
                waveMobs.add(spawnCursedZombie());
            }
            if (wave == 5) {
                waveMobs.add(spawnGiant("Колосс Фараона", 100));
                waveMobs.add(spawnGiant("Колосс Фараона", 100));
            }
            Bukkit.broadcastMessage(ChatColor.GOLD + "[Фараон] " + ChatColor.WHITE
                    + "Волна " + wave + " из 5! Проклятые вышли из песков ("
                    + (count + (wave == 5 ? 2 : 0)) + " шт).");
        } else {
            spawnBoss();
        }
        startWaveCheck();
    }

    private Zombie spawnCursedZombie() {
        Zombie z = zoneWorld.spawn(randomPoint(), Zombie.class);
        z.setCustomName(ChatColor.GOLD + "Проклятый фараона");
        z.setCustomNameVisible(true);
        z.setRemoveWhenFarAway(false);
        double hp = 20 + currentWave * 6;
        z.setMaxHealth(hp);
        z.setHealth(hp);
        mark(z);
        boolean copper = random.nextBoolean();
        if (copper) {
            equipMob(z,
                    copperPiece(Material.COPPER_HELMET, Enchantment.PROTECTION, Math.max(1, currentWave / 2)),
                    copperPiece(Material.COPPER_CHESTPLATE, Enchantment.PROTECTION, Math.max(1, currentWave / 2)),
                    copperPiece(Material.COPPER_LEGGINGS, Enchantment.PROTECTION, Math.max(1, currentWave / 2)),
                    copperPiece(Material.COPPER_BOOTS, Enchantment.FEATHER_FALLING, Math.max(1, currentWave / 2)),
                    copperSword(1 + currentWave / 2));
        } else {
            equipMob(z,
                    goldPiece(Material.GOLDEN_HELMET, Enchantment.PROTECTION, 1),
                    goldPiece(Material.GOLDEN_CHESTPLATE, Enchantment.PROTECTION, 1),
                    goldPiece(Material.GOLDEN_LEGGINGS, Enchantment.PROTECTION, 1),
                    goldPiece(Material.GOLDEN_BOOTS, Enchantment.FEATHER_FALLING, 2),
                    goldSword(1 + currentWave / 2));
        }
        return z;
    }

    private Giant spawnGiant(String name, double hp) {
        Giant g = zoneWorld.spawn(randomPoint(), Giant.class);
        g.setCustomName(ChatColor.GOLD + name);
        g.setCustomNameVisible(true);
        g.setRemoveWhenFarAway(false);
        g.setMaxHealth(hp);
        g.setHealth(hp);
        mark(g);
        equipMob(g,
                copperPiece(Material.COPPER_HELMET, Enchantment.PROTECTION, 3),
                copperPiece(Material.COPPER_CHESTPLATE, Enchantment.PROTECTION, 3),
                copperPiece(Material.COPPER_LEGGINGS, Enchantment.PROTECTION, 3),
                copperPiece(Material.COPPER_BOOTS, Enchantment.FEATHER_FALLING, 3),
                copperSword(4));
        return g;
    }

    // ============ БОСС ============

    private void spawnBoss() {
        WitherSkeleton bs = zoneWorld.spawn(randomPoint(), WitherSkeleton.class);
        bs.setCustomName(ChatColor.GOLD + "" + ChatColor.BOLD + "Фараон");
        bs.setCustomNameVisible(true);
        bs.setRemoveWhenFarAway(false);
        bs.setMaxHealth(300);
        bs.setHealth(300);
        mark(bs);
        equipMob(bs,
                copperPiece(Material.COPPER_HELMET, Enchantment.PROTECTION, 4),
                copperPiece(Material.COPPER_CHESTPLATE, Enchantment.PROTECTION, 4),
                copperPiece(Material.COPPER_LEGGINGS, Enchantment.PROTECTION, 4),
                copperPiece(Material.COPPER_BOOTS, Enchantment.FEATHER_FALLING, 4),
                bossSword());
        boss = bs;
        waveMobs.add(bs);

        bossBar = Bukkit.createBossBar(ChatColor.YELLOW + "Фараон", BarColor.YELLOW, BarStyle.SEGMENTED_10);
        for (Player p : playersInZone()) {
            bossBar.addPlayer(p);
        }
        bossBar.setProgress(1.0);

        Bukkit.broadcastMessage(ChatColor.GOLD + "" + ChatColor.BOLD + "ФАРАОН ПРОБУДИЛСЯ!");
        Bukkit.broadcastMessage(ChatColor.WHITE + "Убейте его, пока песок не поглотил зону. У вас 10 минут.");
        zoneWorld.playSound(new Location(zoneWorld, centerX, 64, centerZ),
                Sound.ENTITY_WITHER_SPAWN, 2.0f, 0.5f);

        bossAbilityTask = Bukkit.getScheduler().runTaskTimer(this, this::bossAbilities, 200L, 200L);
    }

    private void bossAbilities() {
        if (!active || boss == null || boss.isDead()) return;
        bossAbilityCycle++;
        List<Player> targets = playersInZone();
        if (!targets.isEmpty()) {
            if (bossBar != null && boss.getMaxHealth() > 0) {
                double progress = boss.getHealth() / boss.getMaxHealth();
                bossBar.setProgress(Math.max(0.0, Math.min(1.0, progress)));
            }
            Player victim = targets.get(random.nextInt(targets.size()));
            zoneWorld.strikeLightningEffect(victim.getLocation());
            victim.getWorld().playSound(victim.getLocation(), Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 1.0f, 0.8f);
        }
        if (bossAbilityCycle % 2 == 0) {
            for (int i = 0; i < 2; i++) {
                Husk h = zoneWorld.spawn(randomPoint(), Husk.class);
                h.setCustomName(ChatColor.GOLD + "Слуга Фараона");
                h.setCustomNameVisible(true);
                h.setRemoveWhenFarAway(false);
                double hp = 40;
                h.setMaxHealth(hp);
                h.setHealth(hp);
                mark(h);
            }
        }
    }

    private void onBossDeath(Location loc) {
        if (bossAbilityTask != null) {
            bossAbilityTask.cancel();
            bossAbilityTask = null;
        }
        if (waveCheckTask != null) {
            waveCheckTask.cancel();
            waveCheckTask = null;
        }
        if (bossBar != null) {
            bossBar.removeAll();
            bossBar = null;
        }
        boss = null;

        loc = loc.getBlock().getLocation();
        loc.getBlock().setType(Material.CHEST);
        if (loc.getBlock().getState() instanceof Chest) {
            Chest chest = (Chest) loc.getBlock().getState();
            chest.getBlockInventory().setItem(0, lootStack(Material.GOLD_INGOT, 16 + random.nextInt(17), "Золото Фараона"));
            chest.getBlockInventory().setItem(1, lootStack(Material.COPPER_INGOT, 8 + random.nextInt(9), "Медь руин"));
            chest.getBlockInventory().setItem(2, lootStack(Material.COPPER_BLOCK, 1, "Блок меди Фараона"));
            chest.getBlockInventory().setItem(3, lootStack(Material.EMERALD, 8 + random.nextInt(9), "Слеза храма"));
            chest.getBlockInventory().setItem(4, lootStack(Material.DIAMOND, 3 + random.nextInt(3), "Око Фараона"));
            chest.getBlockInventory().setItem(5, lootStack(Material.GOLDEN_APPLE, 2, "Нектар бессмертия"));
            chest.getBlockInventory().setItem(7, bossSword());
        }
        Bukkit.broadcastMessage(ChatColor.GOLD + "====== ФАРАОН ПОВЕРЖЕН! ======");
        Bukkit.broadcastMessage(ChatColor.WHITE + "Храм пал, а его сокровища лежат в сундуке. Забирайте!");
        for (Player p : playersInZone()) {
            p.sendTitle(ChatColor.GOLD + "ФАРАОН ПОВЕРЖЕН", ChatColor.WHITE + "Сундук с наградой ждёт", 10, 100, 10);
            zoneWorld.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 1.0f, 1.0f);
        }

        final Location chestLoc = loc.getBlock().getLocation();
        beamTask = new BukkitRunnable() {
            int ticks = 0;
            @Override
            public void run() {
                if (++ticks > 300) {
                    this.cancel();
                    return;
                }
                for (int y = 0; y < 30; y++) {
                    chestLoc.getWorld().spawnParticle(Particle.FLAME, chestLoc.clone().add(0.5, y, 0.5), 2, 0, 0, 0, 0);
                }
            }
        }.runTaskTimer(this, 40L, 40L);

        active = false;
        currentWave = 0;
        waveMobs.clear();
        announced.clear();
    }

    // ============ ПРОВЕРКА ВОЛНЫ ============

    private void startWaveCheck() {
        if (waveCheckTask != null) {
            waveCheckTask.cancel();
        }
        final int wave = currentWave;
        final long deadline = System.currentTimeMillis() + 10L * 60L * 1000L;
        waveCheckTask = Bukkit.getScheduler().runTaskTimer(this, () -> {
            if (!active || currentWave != wave) return;
            waveMobs.removeIf(e -> e.isDead() || !e.isValid());
            boolean done = waveMobs.isEmpty();
            boolean timeout = System.currentTimeMillis() > deadline;
            if (done) {
                if (waveCheckTask != null) {
                    waveCheckTask.cancel();
                    waveCheckTask = null;
                }
                if (wave <= 5) {
                    Bukkit.broadcastMessage(ChatColor.GOLD + "[Фараон] " + ChatColor.WHITE
                            + "Волна " + wave + " пройдена...");
                    if (getConfig().getBoolean("jumpscare-enabled", true)) {
                        jumpscare();
                    }
                    Bukkit.getScheduler().runTaskLater(this, () -> startWave(wave + 1), 20L * 15L);
                }
            } else if (timeout) {
                if (waveCheckTask != null) {
                    waveCheckTask.cancel();
                    waveCheckTask = null;
                }
                Bukkit.broadcastMessage(ChatColor.GOLD + "[Фараон] " + ChatColor.RED
                        + "Фараон не пробудится.. Проклятые вернулись в пески.");
                for (Player p : playersInZone()) {
                    zoneWorld.strikeLightningEffect(p.getLocation().add(2, 0, 2));
                }
                endEvent(false);
            }
        }, 40L, 40L);
    }

    // ============ СКРИМЕР МЕЖДУ ВОЛНАМИ ============

    private void jumpscare() {
        Sound[] sounds = {
                Sound.ENTITY_WARDEN_ROAR,
                Sound.ENTITY_GHAST_SCREAM,
                Sound.ENTITY_ELDER_GUARDIAN_CURSE,
                Sound.ENTITY_WITHER_SPAWN
        };
        Sound s = sounds[random.nextInt(sounds.length)];
        List<Player> targets = playersInZone();
        for (Player p : targets) {
            Location loc = p.getLocation();
            p.addPotionEffect(new PotionEffect(PotionEffectType.DARKNESS, 60, 0));
            zoneWorld.playSound(loc, s, 1.0f, 0.6f);
            zoneWorld.spawnParticle(Particle.LARGE_SMOKE, loc.clone().add(0, 1.5, 0), 40, 1.0, 1.0, 1.0, 0.01);
            zoneWorld.spawnParticle(Particle.SOUL_FIRE_FLAME, loc.clone().add(0, 1.5, 0), 20, 0.8, 0.8, 0.8, 0.02);
            if (s == Sound.ENTITY_ELDER_GUARDIAN_CURSE) {
                zoneWorld.spawnParticle(Particle.ELDER_GUARDIAN, loc.clone().add(0, 1, 0), 1, 0, 0, 0, 0);
            }
        }
        if (!targets.isEmpty()) {
            Player any = targets.get(random.nextInt(targets.size()));
            zoneWorld.strikeLightningEffect(any.getLocation().add(3, 0, 3));
        }
    }

    // ============ УТЕШИТЕЛЬНЫЙ ПРИЗ ============

    @EventHandler
    public void onDeath(EntityDeathEvent event) {
        if (!active) return;
        LivingEntity e = event.getEntity();
        PersistentDataContainer pdc = e.getPersistentDataContainer();
        if (!pdc.has(mobKey, PersistentDataType.BYTE)) return;
        pdc.remove(mobKey);
        event.getDrops().clear();
        event.setDroppedExp(5 + currentWave);
        waveMobs.remove(e);

        if (e == boss) {
            onBossDeath(e.getLocation());
            return;
        }
        int chance = getConfig().getInt("consolation-chance", 5);
        if (chance > 0 && random.nextInt(100) < chance) {
            EntityEquipment eq = e.getEquipment();
            if (eq != null) {
                List<ItemStack> pool = new ArrayList<>();
                addIfNotNull(pool, eq.getHelmet());
                addIfNotNull(pool, eq.getChestplate());
                addIfNotNull(pool, eq.getLeggings());
                addIfNotNull(pool, eq.getBoots());
                addIfNotNull(pool, eq.getItemInMainHand());
                if (!pool.isEmpty()) {
                    event.getDrops().add(pool.get(random.nextInt(pool.size())));
                }
            }
        }
    }

    private void addIfNotNull(List<ItemStack> list, ItemStack item) {
        if (item != null && item.getType() != Material.AIR) {
            list.add(item);
        }
    }

    // ============ ПРЕДМЕТЫ ============

    private ItemStack copperPiece(Material mat, Enchantment ench, int lvl) {
        ItemStack it = new ItemStack(mat);
        ItemMeta meta = it.getItemMeta();
        meta.setDisplayName(ChatColor.GOLD + "Доспех Фараона");
        meta.setUnbreakable(true);
        meta.addEnchant(ench, lvl, true);
        if (meta instanceof ArmorMeta) {
            ArmorMeta am = (ArmorMeta) meta;
            am.setTrim(new ArmorTrim(TrimMaterial.COPPER, TrimPattern.DUNE));
        }
        it.setItemMeta(meta);
        return it;
    }

    private ItemStack copperSword(int lvl) {
        ItemStack it = new ItemStack(Material.COPPER_SWORD);
        ItemMeta meta = it.getItemMeta();
        meta.setDisplayName(ChatColor.GOLD + "Клинок песков");
        meta.setUnbreakable(true);
        meta.addEnchant(Enchantment.SHARPNESS, lvl, true);
        meta.addEnchant(Enchantment.FIRE_ASPECT, 1, true);
        it.setItemMeta(meta);
        return it;
    }

    private ItemStack goldPiece(Material mat, Enchantment ench, int lvl) {
        ItemStack it = new ItemStack(mat);
        ItemMeta meta = it.getItemMeta();
        meta.setUnbreakable(true);
        meta.addEnchant(ench, lvl, true);
        it.setItemMeta(meta);
        return it;
    }

    private ItemStack goldSword(int lvl) {
        ItemStack it = new ItemStack(Material.GOLDEN_SWORD);
        ItemMeta meta = it.getItemMeta();
        meta.setUnbreakable(true);
        meta.addEnchant(Enchantment.SHARPNESS, lvl, true);
        meta.addEnchant(Enchantment.KNOCKBACK, 1, true);
        it.setItemMeta(meta);
        return it;
    }

    private ItemStack bossSword() {
        ItemStack it = new ItemStack(Material.NETHERITE_SWORD);
        ItemMeta meta = it.getItemMeta();
        meta.setDisplayName(ChatColor.GOLD + "" + ChatColor.BOLD + "Клинок Фараона");
        meta.setUnbreakable(true);
        meta.addEnchant(Enchantment.SHARPNESS, 5, true);
        meta.addEnchant(Enchantment.FIRE_ASPECT, 2, true);
        meta.addEnchant(Enchantment.LOOTING, 3, true);
        meta.addEnchant(Enchantment.UNBREAKING, 3, true);
        meta.setLore(List.of(ChatColor.GRAY + "Оружие пробудившегося владыки песков"));
        it.setItemMeta(meta);
        return it;
    }

    private ItemStack lootStack(Material mat, int amount, String name) {
        ItemStack it = new ItemStack(mat, Math.max(1, amount));
        ItemMeta meta = it.getItemMeta();
        meta.setDisplayName(ChatColor.GOLD + name);
        it.setItemMeta(meta);
        return it;
    }

    private void equipMob(LivingEntity mob, ItemStack helm, ItemStack chest, ItemStack legs, ItemStack boots, ItemStack hand) {
        EntityEquipment eq = mob.getEquipment();
        if (eq != null) {
            eq.setHelmet(helm);
            eq.setChestplate(chest);
            eq.setLeggings(legs);
            eq.setBoots(boots);
            eq.setItemInMainHand(hand);
        }
    }

    private void mark(LivingEntity e) {
        e.getPersistentDataContainer().set(mobKey, PersistentDataType.BYTE, (byte) 1);
    }

    // ============ СЛУЖЕБНОЕ ============

    private List<Player> playersInZone() {
        List<Player> list = new ArrayList<>();
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (zoneWorld == null || !p.getWorld().equals(zoneWorld)) continue;
            double dx = p.getLocation().getX() - centerX;
            double dz = p.getLocation().getZ() - centerZ;
            if (Math.sqrt(dx * dx + dz * dz) <= radius) list.add(p);
        }
        return list;
    }

    private Location randomPoint() {
        double a = random.nextDouble() * Math.PI * 2;
        double r = 5 + random.nextDouble() * Math.max(5, radius - 5);
        int x = (int) Math.round(centerX + Math.cos(a) * r);
        int z = (int) Math.round(centerZ + Math.sin(a) * r);
        int top = zoneWorld.getHighestBlockYAt(x, z);
        return new Location(zoneWorld, centerX + Math.cos(a) * r, top + 1.0, centerZ + Math.sin(a) * r);
    }

    private void endEvent(boolean cancelled) {
        if (waveCheckTask != null) {
            waveCheckTask.cancel();
            waveCheckTask = null;
        }
        if (bossAbilityTask != null) {
            bossAbilityTask.cancel();
            bossAbilityTask = null;
        }
        if (bossBar != null) {
            bossBar.removeAll();
            bossBar = null;
        }
        if (cancelled) {
            for (LivingEntity e : new ArrayList<>(waveMobs)) {
                if (e.isValid()) e.remove();
            }
        }
        boss = null;
        active = false;
        currentWave = 0;
        waveMobs.clear();
        announced.clear();
    }
}
