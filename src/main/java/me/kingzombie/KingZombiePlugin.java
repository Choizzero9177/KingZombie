package me.kingzombie;

import io.papermc.paper.datacomponent.DataComponentTypes;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.damage.DamageSource;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.*;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

import java.io.File;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

public final class KingZombiePlugin extends JavaPlugin implements Listener {

    /** Tầm boss phát hiện và nhắm người chơi. */
    static final double DETECT_RANGE = 50;
    /** Người chơi bắn từ xa hơn tầm này thì tên không gây sát thương. */
    private static final double ARROW_RANGE = 32;

    // Sát thương gốc, đã tính ngược từ giáp netherite + Bảo vệ IV
    private static final double P1_DAMAGE = 26.81;     // ~2 tim
    private static final double P2_DAMAGE = 32.95;     // ~2.75 tim
    static final double CHARGE_DAMAGE = 47.74; // ~5 tim
    private static final double STRENGTH_BONUS = 3.0;  // Sức mạnh I

    Mob boss;
    BossType type = BossType.KING_ZOMBIE;
    private boolean provoked; // đã bị tấn công
    boolean draining;
    double drained;
    final List<Mob> guards = new ArrayList<>();
    private BossBar bar1, bar2; // mỗi phase một thanh máu
    private int phase;
    private boolean transforming, hit, spawning;
    private SkillSet skills;
    private long despawnAt, dragonHitAt;
    // Quỷ Ngưu: số tim của chiêu đang gây (0 = đòn thường), và cờ đòn đánh nhanh
    private double pendingHearts;
    private boolean striking;
    // [0] = sát thương ở phase 1, [1] = phase 2
    private final Map<UUID, double[]> damageMap = new HashMap<>();
    private SummonMenu menu;
    // sinh vật (không phải người chơi) đã đánh nhà vua
    private final Set<LivingEntity> attackers = new LinkedHashSet<>();
    private Chunk ticket;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getPluginManager().registerEvents(new EvokerEvents(this), this);
        menu = new SummonMenu(this);
        getServer().getPluginManager().registerEvents(menu, this);
        getServer().getScheduler().runTaskTimer(this, this::tick, 20L, 2L);
    }

    @Override
    public void onDisable() {
        if (menu != null) menu.closeAll();
        removeBoss();
    }

    private static long now() { return System.currentTimeMillis(); }

    private static void broadcast(String text, NamedTextColor color) {
        Bukkit.broadcast(Component.text(text, color));
    }

    // ---------------- Vòng lặp chính ----------------

    private void tick() {
        long t = now();
        if (boss == null) return;

        if (!boss.isValid()) { removeBoss(); return; }
        if (t >= despawnAt) {
            broadcast(switch (type) {
                case EVOKER -> "Thần Trí Khởi Nguyên đã tan vào hư không...";
                case RAVAGER -> "Quỷ Ngưu đã lui về tận cùng thế giới...";
                default -> "Nhà Vua đã lui về bóng tối...";
            }, NamedTextColor.GRAY);
            removeBoss();
            return;
        }

        updateTicket();
        updateBar();
        if (transforming) return;
        // Evoker đứng yên tới khi bị tấn công hoặc có người chơi vào tầm
        if (type == BossType.EVOKER && !provoked) {
            if (targets(DETECT_RANGE).isEmpty()) return;
            provoked = true;
        }
        retarget();
        commandGuards();
        if (type == BossType.KING_ZOMBIE) attackDragon(t);
        skills.tick(t);
    }

    // ---------------- Triệu hồi ----------------

    boolean isBusy() { return boss != null || spawning; }

    /** Số mili giây còn lại trước khi được triệu hồi tiếp (lưu file, restart không mất). */
    long cooldownLeft(BossType kind) {
        File file = new File(getDataFolder(), "data.yml");
        return YamlConfiguration.loadConfiguration(file).getLong(kind.cooldownKey, 0) - now();
    }

    private void startCooldown() {
        YamlConfiguration data = YamlConfiguration.loadConfiguration(new File(getDataFolder(), "data.yml"));
        data.set(type.cooldownKey, now() + getConfig().getLong("summon-cooldown-minutes") * 60_000L);
        try {
            data.save(new File(getDataFolder(), "data.yml"));
        } catch (IOException ex) {
            getLogger().warning("Không lưu được data.yml: " + ex.getMessage());
        }
    }

    /** Báo trước, sau đó boss xuất hiện tại chỗ người triệu hồi. */
    void summon(Location where, BossType kind) {
        spawning = true;
        Location loc = where.clone();
        broadcast(switch (kind) {
            case EVOKER -> "Một nguồn ma lực đen tối đang lan tỏa khắp mọi ngóc ngách";
            case RAVAGER -> "Có một tiếng gầm đang vang vọng khắp server";
            default -> "Cả server đang phải chịu uy áp của một vương quyền cổ xưa";
        }, NamedTextColor.DARK_PURPLE);
        long delay = Math.max(1, getConfig().getLong("warning-seconds") * 20);
        // Dải hạt lửa đánh dấu vòng bán kính 5 block trong lúc chờ
        var ring = getServer().getScheduler().runTaskTimer(this, () -> drawRing(loc, 5), 0L, 10L);
        getServer().getScheduler().runTaskLater(this, () -> {
            ring.cancel();
            spawning = false;
            spawnBoss(nearby(loc), kind);
        }, delay);
    }

    static void drawRing(Location center, double radius) {
        int points = (int) Math.max(64, radius * 8);
        for (int i = 0; i < points; i++) {
            double angle = Math.PI * 2 * i / points;
            center.getWorld().spawnParticle(Particle.FLAME,
                    center.getX() + Math.cos(angle) * radius, center.getY() + 0.2,
                    center.getZ() + Math.sin(angle) * radius, 2, 0.05, 0.15, 0.05, 0);
        }
    }

    /** Vị trí đứng được, ngẫu nhiên trong bán kính 5 block quanh người triệu hồi. */
    private Location nearby(Location center) {
        var random = ThreadLocalRandom.current();
        for (int i = 0; i < 40; i++) {
            int dx = random.nextInt(-5, 6);
            int dz = random.nextInt(-5, 6);
            if (dx * dx + dz * dz > 25 || (dx == 0 && dz == 0)) continue;
            for (int dy = 2; dy >= -2; dy--) {
                Block feet = center.getBlock().getRelative(dx, dy, dz);
                if (feet.getRelative(0, -1, 0).getType().isSolid()
                        && feet.isPassable() && !feet.isLiquid()
                        && feet.getRelative(0, 1, 0).isPassable()) {
                    return feet.getLocation().add(0.5, 0, 0.5);
                }
            }
        }
        return center; // không có chỗ trống thì xuất hiện ngay chỗ triệu hồi
    }

    private void spawnBoss(Location loc, BossType kind) {
        type = kind;
        provoked = false;
        loc.getChunk().addPluginChunkTicket(this);
        ticket = loc.getChunk();
        phase = 1;
        damageMap.clear();
        transforming = hit = false;
        if (type == BossType.EVOKER) {
            boss = loc.getWorld().spawn(loc, Evoker.class, v -> {
                prepareMinion(v, type.display);
                set(v, Attribute.MAX_HEALTH, type.max1);
                set(v, Attribute.FOLLOW_RANGE, DETECT_RANGE);
                set(v, Attribute.KNOCKBACK_RESISTANCE, 0.8);
                v.setHealth(type.max1);
            });
            // Bỏ phép và kiểu chạy trốn gốc, boss chỉ dùng skill của plugin
            Bukkit.getMobGoals().removeAllGoals(boss);
        } else if (type == BossType.RAVAGER) {
            boss = loc.getWorld().spawn(loc, Ravager.class, r -> {
                prepareMinion(r, type.display);
                r.setCanJoinRaid(false);
                set(r, Attribute.MAX_HEALTH, type.max1);
                set(r, Attribute.FOLLOW_RANGE, DETECT_RANGE);
                set(r, Attribute.KNOCKBACK_RESISTANCE, 0.8);
                r.setHealth(type.max1);
            });
        } else {
            boss = loc.getWorld().spawn(loc, Zombie.class, z -> {
                prepare(z, "King Zombie");
                set(z, Attribute.MAX_HEALTH, 600);
                set(z, Attribute.ATTACK_DAMAGE, P1_DAMAGE);
                set(z, Attribute.FOLLOW_RANGE, DETECT_RANGE);
                set(z, Attribute.KNOCKBACK_RESISTANCE, 0.8);
                z.setHealth(600);
                equip(z, Material.DIAMOND_HELMET, Material.DIAMOND_CHESTPLATE,
                        Material.DIAMOND_LEGGINGS, Material.DIAMOND_BOOTS, Material.IRON_SPEAR);
            });
        }
        if (!boss.isValid()) {
            getLogger().warning("Không spawn được boss (kiểm tra difficulty và WorldGuard).");
            removeBoss();
            return;
        }
        long t = now();
        despawnAt = t + getConfig().getLong("idle-despawn-minutes") * 60_000L;
        skills = switch (type) {
            case EVOKER -> new EvokerSkills(this, t, 1);
            case RAVAGER -> new RavagerSkills(this, t, 1);
            default -> new Phase1Skills(this, t);
        };
        bar1 = BossBar.bossBar(Component.text(type.display + " - Phase 1", NamedTextColor.GOLD), 1f,
                type.color1, BossBar.Overlay.PROGRESS);
        bar2 = BossBar.bossBar(Component.text(type.display + " - Phase 2", NamedTextColor.RED), 1f,
                type.color2, BossBar.Overlay.PROGRESS);
        String at = " (X: " + loc.getBlockX() + ", Y: " + loc.getBlockY() + ", Z: " + loc.getBlockZ() + ")";
        if (type == BossType.EVOKER) {
            broadcast("Một nguồn ma lực không thể phân biệt thiện ác, có thể hắn là kẻ thù, cũng có thể là đồng minh, "
                    + "có thể là sức mạnh, có thể là tai họa, hãy đi tìm câu trả lời" + at, NamedTextColor.LIGHT_PURPLE);
        } else if (type == BossType.RAVAGER) {
            broadcast("Một hình hài to lớn đang đi ra từ tận cùng thế giới, một thảm hoạ đang giáng lâm xuống thế giới, "
                    + "tiếng gầm của nó báo hiệu cho điềm báo cuối cùng, hãy truy tìm và ngăn chặn nó"
                    + at, NamedTextColor.RED);
        } else {
            broadcast("Kẻ trỗi dậy từ ngai vàng đã mục nát, hắn sẽ lấy lại vương quyền đã đánh mất, "
                    + "lấy những kẻ đã gọi hắn dậy để lót đường. Nhà vua đã trở lại, hãy truy tìm và đoạt lấy vương quyền"
                    + at, NamedTextColor.GOLD);
        }
    }

    void prepareMinion(Mob mob, String name) {
        mob.setPersistent(false); // không lưu vào map, tránh boss "mồ côi" sau restart
        mob.setRemoveWhenFarAway(false);
        mob.setCanPickupItems(false);
        mob.customName(Component.text(name, NamedTextColor.GOLD));
        mob.setCustomNameVisible(true);
    }

    void prepare(Zombie z, String name) {
        z.setAdult();
        prepareMinion(z, name);
        z.setShouldBurnInDay(false);
        set(z, Attribute.SPAWN_REINFORCEMENTS, 0);
    }

    private static void set(LivingEntity e, Attribute attribute, double value) {
        AttributeInstance instance = e.getAttribute(attribute);
        if (instance != null) instance.setBaseValue(value);
    }

    static void equip(Zombie z, Material head, Material chest, Material legs, Material feet, Material hand) {
        EntityEquipment eq = z.getEquipment();
        eq.setHelmet(item(head));
        eq.setChestplate(item(chest));
        eq.setLeggings(item(legs));
        eq.setBoots(item(feet));
        eq.setItemInMainHand(item(hand));
        eq.setHelmetDropChance(0);
        eq.setChestplateDropChance(0);
        eq.setLeggingsDropChance(0);
        eq.setBootsDropChance(0);
        eq.setItemInMainHandDropChance(0);
        eq.setItemInOffHandDropChance(0);
    }

    private static ItemStack item(Material material) {
        ItemStack stack = new ItemStack(material);
        ItemMeta meta = stack.getItemMeta();
        meta.setUnbreakable(true);
        stack.setItemMeta(meta);
        if (material.name().endsWith("_SPEAR")) {
            // Bỏ đòn tụ lực: zombie sẽ áp sát và đâm thường
            stack.unsetData(DataComponentTypes.KINETIC_WEAPON);
            // Bỏ tầm đánh riêng của giáo để không bị hụt khi đứng quá gần
            stack.unsetData(DataComponentTypes.ATTACK_RANGE);
        }
        return stack;
    }

    // ---------------- Chuyển phase ----------------

    private void startTransform() {
        transforming = true;
        boss.setHealth(type.floor);
        boss.setAI(false);
        boss.setVelocity(new Vector());
        removeGuards();
        broadcast(switch (type) {
            case EVOKER -> "Nguồn ma lực trong hắn đang cuồng loạn";
            case RAVAGER -> "Quỷ Ngưu đã trở nên cuồng loạn";
            default -> "Nhà vua thức tỉnh";
        }, NamedTextColor.DARK_RED);
        if (type == BossType.RAVAGER) {
            Location mid = boss.getLocation().add(0, 1.2, 0);
            mid.getWorld().spawnParticle(Particle.LARGE_SMOKE, mid, 120, 1.5, 1, 1.5, 0.05);
            mid.getWorld().spawnParticle(Particle.FLAME, mid, 150, 1, 1, 1, 0.15);
            boss.removePotionEffect(PotionEffectType.RESISTANCE);
            boss.removePotionEffect(PotionEffectType.SLOWNESS);
        }
        if (type != BossType.RAVAGER) {
            Location mid = boss.getLocation().add(0, 1.2, 0);
            Particle aura = type == BossType.EVOKER ? Particle.WITCH : Particle.FLAME;
            mid.getWorld().spawnParticle(aura, mid, 150, 1.2, 1, 1.2, 0.1);
            mid.getWorld().spawnParticle(Particle.LARGE_SMOKE, mid, 80, 1.2, 1, 1.2, 0.05);
        }
        boss.getWorld().playSound(boss.getLocation(), Sound.ENTITY_ENDER_DRAGON_GROWL, 2f, 0.8f);
        Mob current = boss;
        getServer().getScheduler().runTaskLater(this, () -> {
            if (boss != current || !boss.isValid()) return;
            phase = 2;
            set(boss, Attribute.MAX_HEALTH, type.max2);
            boss.setHealth(type.max2);
            if (boss instanceof Zombie zombie) {
                set(zombie, Attribute.ATTACK_DAMAGE, P2_DAMAGE);
                equip(zombie, Material.NETHERITE_HELMET, Material.NETHERITE_CHESTPLATE,
                        Material.NETHERITE_LEGGINGS, Material.NETHERITE_BOOTS, Material.DIAMOND_SPEAR);
            }
            boss.setAI(true);
            transforming = false;
            skills = switch (type) {
                case EVOKER -> new EvokerSkills(this, now(), 2);
                case RAVAGER -> new RavagerSkills(this, now(), 2);
                default -> new Phase2Skills(this, now());
            };
        }, 40L);
    }

    // ---------------- Sự kiện ----------------

    // Chỉnh sát thương boss gây ra lên người chơi
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBossAttack(EntityDamageByEntityEvent e) {
        if (boss == null || e.getDamager() != boss) return;
        if (e.getCause() == EntityDamageEvent.DamageCause.ENTITY_EXPLOSION) {
            if (e.getEntity() == boss || guards.contains(e.getEntity())) e.setCancelled(true);
            else if (draining && e.getEntity() instanceof LivingEntity victim) {
                drained += Math.min(e.getFinalDamage(), victim.getHealth());
            }
            return;
        }
        if (type == BossType.EVOKER) return; // sát thương skill giữ nguyên
        if (type == BossType.RAVAGER) { ravagerDamage(e); return; }
        if (!(e.getEntity() instanceof Player p)) return;
        if (transforming) { e.setCancelled(true); return; }
        double damage = skills.isCharging(p) ? CHARGE_DAMAGE : (phase == 1 ? P1_DAMAGE : P2_DAMAGE);
        if (boss.hasPotionEffect(PotionEffectType.STRENGTH)) damage += STRENGTH_BONUS;
        e.setDamage(damage);
    }

    // ---------------- Sát thương của Quỷ Ngưu ----------------

    private void ravagerDamage(EntityDamageByEntityEvent e) {
        if (transforming) { e.setCancelled(true); return; }
        boolean melee = pendingHearts <= 0;
        // Khi đang tăng tốc đánh, bỏ đòn gốc của ravager để không bị cộng dồn
        if (melee && !striking && skills instanceof RavagerSkills r && r.isFrenzied()) {
            e.setCancelled(true);
            return;
        }
        if (!(e.getEntity() instanceof Player)) return;
        double damage = rawDamage(melee ? RavagerSkills.MELEE : pendingHearts);
        if (melee && boss.hasPotionEffect(PotionEffectType.STRENGTH)) damage += STRENGTH_BONUS;
        e.setDamage(damage);
    }

    /** Sát thương gốc cần gây để người mặc giáp netherite + Bảo vệ IV mất đúng số tim này. */
    static double rawDamage(double hearts) {
        return (-25 + Math.sqrt(625 + 4 * hearts * 2 * 125 / 0.36)) / 2;
    }

    void ravagerHit(LivingEntity target, double hearts) {
        target.setNoDamageTicks(0);
        pendingHearts = hearts;
        try {
            hurt(target, rawDamage(hearts));
        } finally {
            pendingHearts = 0;
        }
    }

    void frenzyStrike(LivingEntity target) {
        striking = true;
        try {
            boss.attack(target);
        } finally {
            striking = false;
        }
    }

    boolean isActive(SkillSet set) { return skills == set && !transforming; }

    // Boss không ngã đau sau cú nhảy
    @EventHandler(ignoreCancelled = true)
    public void onRavagerFall(EntityDamageEvent e) {
        if (e.getEntity() == boss && type == BossType.RAVAGER
                && e.getCause() == EntityDamageEvent.DamageCause.FALL) e.setCancelled(true);
    }

    // Boss không phá lá và cây trồng
    @EventHandler(ignoreCancelled = true)
    public void onRavagerGrief(EntityChangeBlockEvent e) {
        if (e.getEntity() == boss && type == BossType.RAVAGER) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBossHurt(EntityDamageEvent e) {
        if (boss == null || e.getEntity() != boss) return;
        if (e.getCause() == EntityDamageEvent.DamageCause.KILL) return;
        // Miễn nhiễm cung/nỏ khi người bắn ở xa hơn ARROW_RANGE
        if (isFarArrow(e)) { e.setCancelled(true); return; }
        if (transforming) { e.setCancelled(true); return; }

        // quân của boss không làm hại boss
        if (guards.contains(e.getDamageSource().getCausingEntity())) { e.setCancelled(true); return; }
        if (e.getDamageSource().getCausingEntity() instanceof LivingEntity other && other != boss) provoked = true;

        if (e.getDamageSource().getCausingEntity() instanceof LivingEntity foe
                && !(foe instanceof Player) && foe != boss && !guards.contains(foe)) {
            attackers.add(foe);
        }

        boolean toPhase2 = phase == 1 && boss.getHealth() - e.getFinalDamage() <= type.floor;
        if (e.getDamageSource().getCausingEntity() instanceof Player attacker) {
            // chỉ tính phần máu thực sự bị trừ
            double left = boss.getHealth() - (phase == 1 ? type.floor : 0);
            double dealt = Math.max(0, Math.min(e.getFinalDamage(), left));
            damageMap.computeIfAbsent(attacker.getUniqueId(), k -> new double[2])[phase - 1] += dealt;
        }

        if (!hit && e instanceof EntityDamageByEntityEvent by && isPlayerAttack(by.getDamager())) {
            hit = true;
            despawnAt = now() + getConfig().getLong("fight-despawn-minutes") * 60_000L;
        }
        if (toPhase2) {
            e.setCancelled(true);
            startTransform();
        }
    }

    private boolean isFarArrow(EntityDamageEvent e) {
        if (!(e instanceof EntityDamageByEntityEvent by)
                || !(by.getDamager() instanceof AbstractArrow arrow) || arrow instanceof Trident
                || !(arrow.getShooter() instanceof Player shooter)) return false;
        return shooter.getWorld() != boss.getWorld()
                || shooter.getLocation().distanceSquared(boss.getLocation()) > ARROW_RANGE * ARROW_RANGE;
    }

    private static boolean isPlayerAttack(Entity damager) {
        return damager instanceof Player
                || damager instanceof Projectile pr && pr.getShooter() instanceof Player;
    }

    @EventHandler
    public void onDeath(EntityDeathEvent e) {
        if (e.getEntity() != boss && !guards.contains(e.getEntity())) return;
        e.getDrops().clear();
        if (e.getEntity() == boss) {
            startCooldown();
            broadcast(switch (type) {
                case EVOKER -> "Thần Trí Khởi Nguyên đã tan biến, nguồn ma lực lắng xuống";
                case RAVAGER -> "Quỷ Ngưu đã nằm xuống, là kết thúc hay khởi đầu?";
                default -> "Nhà vua băng hà, ngai vàng để trống";
            }, NamedTextColor.GOLD);
            payTop();
            if (e.getDamageSource().getCausingEntity() instanceof Player killer) {
                if (type == BossType.KING_ZOMBIE) rollPet(killer);
                else if (type == BossType.EVOKER) rollEvokerPet(killer);
                else if (type == BossType.RAVAGER) rollRavagerPet(killer);
            }
            boss = null;
            removeBoss();
        }
    }

    // ---------------- Phần thưởng ----------------

    /** Phải gây ít nhất 10% máu ở MỖI phase. */
    private boolean eligible(UUID id) {
        double[] dealt = damageMap.get(id);
        return dealt != null && dealt[0] >= type.need1 - 0.001 && dealt[1] >= type.need2 - 0.001;
    }

    private void payTop() {
        List<Map.Entry<UUID, double[]>> top = damageMap.entrySet().stream()
                .filter(en -> eligible(en.getKey()))
                .sorted(Comparator.comparingDouble(
                        (Map.Entry<UUID, double[]> en) -> en.getValue()[0] + en.getValue()[1]).reversed())
                .limit(3).toList();
        List<Long> rewards = getConfig().getLongList("top-rewards");
        for (int i = 0; i < top.size() && i < rewards.size(); i++) {
            String name = Bukkit.getOfflinePlayer(top.get(i).getKey()).getName();
            if (name == null) continue;
            boolean ok = console(getConfig().getString("money-command")
                    .replace("{player}", name)
                    .replace("{amount}", String.valueOf(rewards.get(i))));
            broadcast("Top " + (i + 1) + " sát thương: " + name + " ("
                    + Math.round(top.get(i).getValue()[0] + top.get(i).getValue()[1]) + " máu) nhận "
                    + String.format(Locale.US, "%,d", rewards.get(i)) + " VNĐ"
                    + (ok ? "" : " (lỗi lệnh tiền, hãy báo admin)"), NamedTextColor.YELLOW);
        }
    }

    private void rollPet(Player killer) {
        if (!eligible(killer.getUniqueId())) {
            broadcast(killer.getName() + " ra đòn kết liễu nhưng chưa đủ 10% sát thương ở cả 2 phase.",
                    NamedTextColor.GRAY);
            return;
        }
        if (ThreadLocalRandom.current().nextDouble() >= getConfig().getDouble("pet-chance")) {
            broadcast(killer.getName() + " đã ra đòn kết liễu nhưng chưa nhận được pet Zombie.", NamedTextColor.GRAY);
            return;
        }
        givePet(killer, getConfig().getString("pet-command").replace("{player}", killer.getName()), "Zombie");
    }

    /** Quỷ Ngưu: last hit nhận pet Bò (tỉ lệ chỉnh ở ravager-pet-chance). */
    private void rollRavagerPet(Player killer) {
        if (!eligible(killer.getUniqueId())) {
            broadcast(killer.getName() + " ra đòn kết liễu nhưng chưa đủ 10% sát thương ở cả 2 phase.",
                    NamedTextColor.GRAY);
            return;
        }
        if (ThreadLocalRandom.current().nextDouble() >= getConfig().getDouble("ravager-pet-chance", 0.5)) {
            broadcast(killer.getName() + " đã ra đòn kết liễu nhưng chưa nhận được pet Bò.", NamedTextColor.GRAY);
            return;
        }
        String command = getConfig().getString("ravager-pet-command", "khopet give {player} cow")
                .replace("{player}", killer.getName());
        givePet(killer, command, "Bò");
    }

    /** Thần Trí Khởi Nguyên: last hit quay 1 lần - 25% pet Vex, 25% pet Allay (mỗi lần chỉ tối đa 1 pet). */
    private void rollEvokerPet(Player killer) {
        if (!eligible(killer.getUniqueId())) {
            broadcast(killer.getName() + " ra đòn kết liễu nhưng chưa đủ 10% sát thương ở cả 2 phase.",
                    NamedTextColor.GRAY);
            return;
        }
        double vexChance = getConfig().getDouble("evoker-vex-chance", 0.25);
        double allayChance = getConfig().getDouble("evoker-allay-chance", 0.25);
        double roll = ThreadLocalRandom.current().nextDouble();
        String id;
        String name;
        if (roll < vexChance) {
            id = "vex";
            name = "Vex";
        } else if (roll < vexChance + allayChance) {
            id = "allay";
            name = "Allay";
        } else {
            broadcast(killer.getName() + " đã ra đòn kết liễu nhưng chưa nhận được pet.", NamedTextColor.GRAY);
            return;
        }
        String command = getConfig().getString("evoker-pet-command", "khopet give {player} {pet}")
                .replace("{player}", killer.getName())
                .replace("{pet}", id);
        givePet(killer, command, name);
    }

    /** Trao pet qua KhoPet; nếu đã có pet này thì mua lại bằng tiền (pet-buyback). */
    private void givePet(Player killer, String command, String petName) {
        // Hứng phản hồi của KhoPet để biết pet có thật sự được trao không
        StringBuilder reply = new StringBuilder();
        CommandSender sender = Bukkit.createCommandSender(
                message -> reply.append(PlainTextComponentSerializer.plainText().serialize(message)));
        Bukkit.dispatchCommand(sender, command);
        String result = reply.toString();
        if (result.contains("Đã tặng pet")) {
            broadcast(killer.getName() + " ra đòn kết liễu và nhận được pet " + petName + "! Mở /khopet để trang bị.",
                    NamedTextColor.GREEN);
        } else if (result.contains("đã có pet này")) {
            // Pet trùng: mua lại bằng tiền, pet đang có vẫn giữ nguyên
            boolean paid = console(getConfig().getString("money-command")
                    .replace("{player}", killer.getName())
                    .replace("{amount}", String.valueOf(getConfig().getLong("pet-buyback"))));
            broadcast("Tổng tài sẽ mua lại con pet này với giá 10M", NamedTextColor.GOLD);
            if (!paid) broadcast("Lỗi lệnh tiền, " + killer.getName() + " hãy báo admin.", NamedTextColor.RED);
        } else if (result.contains("đã đầy")) {
            broadcast(killer.getName() + " trúng pet " + petName + " nhưng kho pet đã đầy.", NamedTextColor.GRAY);
        } else {
            broadcast(killer.getName() + " trúng pet " + petName + " nhưng chưa trao được, hãy báo admin.",
                    NamedTextColor.RED);
            getLogger().warning("KhoPet trả lời: " + result);
        }
    }

    private static boolean console(String command) {
        return Bukkit.dispatchCommand(Bukkit.getConsoleSender(), command);
    }

    // Không cho biến thành Drowned
    @EventHandler
    public void onTransform(EntityTransformEvent e) {
        if (e.getEntity() == boss || guards.contains(e.getEntity())) e.setCancelled(true);
    }

    // ---------------- Tiện ích ----------------

    List<Player> targets(double radius) {
        if (boss == null) return List.of();
        Location center = boss.getLocation();
        return boss.getWorld().getPlayers().stream()
                .filter(p -> !p.isDead()
                        && (p.getGameMode() == GameMode.SURVIVAL || p.getGameMode() == GameMode.ADVENTURE)
                        && p.getLocation().distanceSquared(center) <= radius * radius)
                .toList();
    }

    /** Sinh vật khác boss được phép đánh: không tính quái thường, chỉ tính các boss. */
    private boolean isPrey(Entity e) {
        if (!(e instanceof Mob mob) || mob == boss || guards.contains(mob)) return false;
        if (mob.isDead() || mob.isInvulnerable()) return false;
        if (mob instanceof EnderDragon || mob instanceof Wither
                || mob instanceof Warden || mob instanceof ElderGuardian) return true;
        return !(mob instanceof Enemy);
    }

    /** Người chơi và mọi sinh vật (kể cả quái thường), trừ boss và quân của boss. */
    List<LivingEntity> everyone(double radius) {
        List<LivingEntity> all = new ArrayList<>(targets(radius));
        if (boss == null) return all;
        Location center = boss.getLocation();
        for (Entity e : boss.getNearbyEntities(radius, radius, radius)) {
            if (e instanceof Mob mob && mob != boss && !guards.contains(mob) && !mob.isDead()
                    && !mob.isInvulnerable() && mob.getLocation().distanceSquared(center) <= radius * radius) {
                all.add(mob);
            }
        }
        return all;
    }

    private List<LivingEntity> creatures(double radius) {
        Location center = boss.getLocation();
        return boss.getNearbyEntities(radius, radius, radius).stream()
                .filter(e -> isPrey(e) && e.getLocation().distanceSquared(center) <= radius * radius)
                .map(e -> (LivingEntity) e)
                .toList();
    }

    /** Mọi mục tiêu trong tầm, dùng cho skill diện rộng. */
    List<LivingEntity> victims(double radius) {
        List<LivingEntity> all = new ArrayList<>(targets(radius));
        all.addAll(creatures(radius));
        return all;
    }

    /** Mục tiêu đơn cho skill: còn người chơi trong 48 block thì chỉ chọn người chơi. */
    LivingEntity focus(double radius) {
        List<? extends LivingEntity> pool = targets(DETECT_RANGE).isEmpty() ? creatures(radius) : targets(radius);
        return pool.stream().min(Comparator.comparingDouble((LivingEntity e) -> e.getHealth())).orElse(null);
    }

    /** Gây sát thương từ boss. Rồng Ender chỉ nhận sát thương nổ từ quái. */
    void hurt(LivingEntity target, double amount) {
        if (target instanceof EnderDragon) {
            target.damage(amount, DamageSource.builder(DamageType.EXPLOSION)
                    .withCausingEntity(boss).withDirectEntity(boss).build());
        } else {
            target.damage(amount, boss);
        }
    }

    private void retarget() {
        LivingEntity current = boss.getTarget();
        List<Player> players = targets(DETECT_RANGE);
        LivingEntity next;
        if (!players.isEmpty()) {
            if (current instanceof Player p && players.contains(p)) return;
            next = nearest(players);
        } else {
            List<LivingEntity> others = creatures(32);
            if (current != null && others.contains(current)) return;
            next = nearest(others);
        }
        if (next != current) boss.setTarget(next);
    }

    private LivingEntity nearest(List<? extends LivingEntity> list) {
        Location center = boss.getLocation();
        return list.stream()
                .min(Comparator.comparingDouble((LivingEntity e) -> e.getLocation().distanceSquared(center)))
                .orElse(null);
    }

    /** Đòn đánh thường của zombie không trúng được rồng nên gây sát thương riêng mỗi giây. */
    private void attackDragon(long t) {
        if (t < dragonHitAt || !(boss.getTarget() instanceof EnderDragon dragon)) return;
        if (dragon.getLocation().distanceSquared(boss.getLocation()) > 64) return;
        boss.swingMainHand();
        hurt(dragon, phase == 1 ? P1_DAMAGE : P2_DAMAGE);
        dragonHitAt = t + 1000;
    }

    private void updateTicket() {
        Chunk current = boss.getLocation().getChunk();
        if (ticket != null && ticket.getX() == current.getX() && ticket.getZ() == current.getZ()) return;
        current.addPluginChunkTicket(this);
        if (ticket != null) ticket.removePluginChunkTicket(this);
        ticket = current;
    }

    private void updateBar() {
        if (bar1 == null || bar2 == null) return;
        double health = boss.getHealth();
        // Phase 1 kết thúc ở 12 máu nên thanh 1 cạn tại mốc đó
        if (phase == 1) bar1.progress((float) Math.clamp((health - type.floor) / (type.max1 - type.floor), 0.0, 1.0));
        else bar2.progress((float) Math.clamp(health / type.max2, 0.0, 1.0));
        BossBar active = phase == 1 ? bar1 : bar2;
        BossBar old = phase == 1 ? bar2 : bar1;
        for (Player p : Bukkit.getOnlinePlayers()) {
            p.hideBossBar(old);
            // hiện cho mọi người chơi ở gần, kể cả Creative/Spectator
            if (p.getWorld() == boss.getWorld()
                    && p.getLocation().distanceSquared(boss.getLocation()) <= 64 * 64) p.showBossBar(active);
            else p.hideBossBar(active);
        }
    }

    private void commandGuards() {
        if (type == BossType.EVOKER) {
            List<LivingEntity> pool = everyone(32);
            if (pool.isEmpty()) return;
            for (Mob minion : guards) {
                LivingEntity current = minion.getTarget();
                if (minion.isValid() && (current == null || !pool.contains(current))) {
                    minion.setTarget(pool.get(ThreadLocalRandom.current().nextInt(pool.size())));
                }
            }
            return;
        }
        attackers.removeIf(a -> !a.isValid() || a.isDead() || a.getWorld() != boss.getWorld()
                || a.getLocation().distanceSquared(boss.getLocation()) > 48 * 48);
        if (attackers.isEmpty()) return;
        LivingEntity foe = attackers.iterator().next();
        for (Mob guard : guards) {
            if (guard.isValid() && guard.getTarget() != foe) guard.setTarget(foe);
        }
    }

    static void firework(Location at, int count, double spread) {
        at.getWorld().spawnParticle(Particle.FIREWORK, at.clone().add(0, 1, 0), count,
                spread, 0.8, spread, 0.15);
    }

    void removeGuards() {
        guards.forEach(Entity::remove);
        guards.clear();
    }

    private void removeBoss() {
        removeGuards();
        if (bar1 != null) Bukkit.getOnlinePlayers().forEach(p -> p.hideBossBar(bar1));
        if (bar2 != null) Bukkit.getOnlinePlayers().forEach(p -> p.hideBossBar(bar2));
        if (boss != null) boss.remove();
        if (ticket != null) ticket.removePluginChunkTicket(this);
        boss = null;
        bar1 = null;
        bar2 = null;
        ticket = null;
        skills = null;
        damageMap.clear();
        attackers.clear();
        transforming = false;
        provoked = false;
        draining = false;
    }

    private static final List<String> BOSSES = List.of("kingzombie", "evoker", "ravager");

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!command.getName().equalsIgnoreCase("tedan")) return null;
        if (args.length != 1) return List.of();
        String typed = args[0].toLowerCase(Locale.ROOT);
        return BOSSES.stream().filter(name -> name.startsWith(typed)).toList();
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (command.getName().equalsIgnoreCase("tedan")) {
            if (!(sender instanceof Player p)) {
                sender.sendMessage("Chỉ người chơi dùng được lệnh này.");
                return true;
            }
            // Thêm boss mới: thêm một case ở đây và tên vào BOSSES
            switch (args.length == 1 ? args[0].toLowerCase(Locale.ROOT) : "") {
                case "kingzombie" -> menu.open(p, BossType.KING_ZOMBIE);
                case "evoker" -> menu.open(p, BossType.EVOKER);
                case "ravager" -> menu.open(p, BossType.RAVAGER);
                default -> p.sendMessage("Cách dùng: /tedan <" + String.join("|", BOSSES) + ">");
            }
            return true;
        }
        if (command.getName().equalsIgnoreCase("ravager")
                && args.length >= 1 && args[0].equalsIgnoreCase("spawn") && sender instanceof Player p) {
            if (isBusy()) sender.sendMessage("Boss đang tồn tại hoặc sắp xuất hiện.");
            else summon(p.getLocation(), BossType.RAVAGER);
            return true;
        }
        if (args.length >= 1 && args[0].equalsIgnoreCase("spawn") && sender instanceof Player p) {
            if (isBusy()) sender.sendMessage("Boss đang tồn tại hoặc sắp xuất hiện.");
            else summon(p.getLocation(), args.length > 1 && args[1].equalsIgnoreCase("evoker")
                    ? BossType.EVOKER : BossType.KING_ZOMBIE);
            return true;
        }
        if (args.length == 1 && args[0].equalsIgnoreCase("remove")) {
            removeBoss();
            sender.sendMessage("Đã xoá boss.");
            return true;
        }
        return false;
    }
}
