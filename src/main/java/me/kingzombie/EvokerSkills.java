package me.kingzombie;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.DragonFireball;
import org.bukkit.entity.EvokerFangs;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Vex;
import org.bukkit.entity.Pillager;
import org.bukkit.entity.Vindicator;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/** Kĩ năng của Thần Trí Khởi Nguyên, cả 2 phase. */
final class EvokerSkills extends SkillSet {
    // ~nửa tim mỗi giây với giáp netherite + Bảo vệ IV
    private static final double RAY_DAMAGE = 9.94;

    private final int phase;
    private long globalAt, vexAt, sealAt, liftAt, magicAt, armyAt, drainAt, curseAt, rayAt, arrowAt;

    EvokerSkills(KingZombiePlugin plugin, long now, int phase) {
        super(plugin);
        this.phase = phase;
        globalAt = phase == 1 ? now : now + 3000;
    }

    @Override
    void tick(long now) {
        move();
        shoot(now);
        if (now < globalAt || plugin.everyone(50).isEmpty()) return;
        boolean used = phase == 1 ? first(now) : second(now);
        if (used) globalAt = now + 3000;
    }

    /** Đánh thường: mỗi 3s bắn 1 mũi tên (sát thương tức thì 1) vào người chơi ít máu nhất, không phụ thuộc skill. */
    private void shoot(long now) {
        if (now < arrowAt) return;
        Mob boss = plugin.boss;
        Player target = plugin.targets(KingZombiePlugin.DETECT_RANGE).stream()
                .min(Comparator.comparingDouble(Player::getHealth)).orElse(null);
        if (target == null) return;
        arrowAt = now + 3000;
        Location from = boss.getEyeLocation();
        beam(from, target.getLocation().add(0, target.getHeight() / 2, 0));
        boss.getWorld().playSound(from, Sound.ENTITY_ARROW_SHOOT, 2f, 1f);
        plugin.hurt(target, 1.0);
    }

    /** Giữ khoảng cách làm phép: chỉ đi lại gần khi mục tiêu ở xa hơn 12 block. */
    private void move() {
        Mob boss = plugin.boss;
        LivingEntity target = boss.getTarget();
        if (target == null || target.getWorld() != boss.getWorld()) return;
        boss.lookAt(target);
        if (boss.getLocation().distanceSquared(target.getLocation()) > 144) boss.getPathfinder().moveTo(target, 1.0);
        else boss.getPathfinder().stopPathfinding();
    }

    private boolean first(long now) {
        if (now >= vexAt) {
            summonVexes();
            vexAt = now + 65_000;
        } else if (now >= sealAt && !plugin.targets(50).isEmpty()) {
            seal();
            sealAt = now + 60_000;
        } else if (now >= liftAt && !plugin.targets(20).isEmpty()) {
            lift();
            liftAt = now + 30_000;
        } else if (now >= magicAt && plugin.focus(32) != null) {
            darkMagic(plugin.focus(32));
            magicAt = now + 20_000;
        } else {
            return false;
        }
        return true;
    }

    private boolean second(long now) {
        if (now >= armyAt && plugin.boss.getHealth() < 200) {
            summonArmy();
            armyAt = now + 60_000;
        } else if (now >= curseAt && !plugin.everyone(20).isEmpty()) {
            curse();
            curseAt = now + 40_000;
        } else if (now >= rayAt && !plugin.everyone(32).isEmpty()) {
            deathRay();
            rayAt = now + 40_000;
        } else if (now >= drainAt && !plugin.everyone(6).isEmpty()) {
            drain();
            drainAt = now + 30_000;
        } else {
            return false;
        }
        return true;
    }

    // ---------------- Phase 1 ----------------

    private void summonVexes() {
        announce("Triệu gọi linh hồn");
        plugin.removeGuards();
        Mob boss = plugin.boss;
        int amount = ThreadLocalRandom.current().nextInt(5, 8);
        for (int i = 0; i < amount; i++) {
            Location at = boss.getLocation().add(0, 2, 0);
            plugin.guards.add(boss.getWorld().spawn(at, Vex.class, v -> plugin.prepareMinion(v, "Linh hồn")));
        }
        burstAt(Particle.SOUL, 80);
        burstAt(Particle.WITCH, 60);
        boss.getWorld().playSound(boss.getLocation(), Sound.ENTITY_EVOKER_PREPARE_SUMMON, 4f, 1f);
    }

    private void seal() {
        announce("Cưỡng chế phong ấn");
        Mob boss = plugin.boss;
        ring(boss.getLocation(), 50);
        boss.getWorld().playSound(boss.getLocation(), Sound.ENTITY_EVOKER_PREPARE_ATTACK, 4f, 1f);
        for (Player p : plugin.targets(50)) {
            boss.getWorld().spawn(p.getLocation(), EvokerFangs.class, f -> f.setOwner(boss));
        }
    }

    private void lift() {
        announce("Cưỡng chế dịch chuyển");
        Mob boss = plugin.boss;
        ring(boss.getLocation(), 20);
        boss.getWorld().playSound(boss.getLocation(), Sound.ENTITY_ENDERMAN_TELEPORT, 3f, 0.7f);
        for (Player p : plugin.targets(20)) {
            Location to = p.getLocation();
            // Lên tối đa 30 block, dừng dưới trần để người chơi không bị kẹt trong khối
            for (int i = 0; i < 30; i++) {
                Location next = to.clone().add(0, 1, 0);
                if (!next.getBlock().isPassable() || !next.clone().add(0, 1, 0).getBlock().isPassable()) break;
                to = next;
            }
            p.teleport(to);
        }
    }

    private void darkMagic(LivingEntity target) {
        announce("Ma thuật đen");
        Mob boss = plugin.boss;
        Vector direction = target.getLocation().toVector()
                .subtract(boss.getEyeLocation().toVector()).normalize();
        boss.launchProjectile(DragonFireball.class, direction);
        burstAt(Particle.WITCH, 60);
        burstAt(Particle.PORTAL, 100);
        boss.getWorld().playSound(boss.getLocation(), Sound.ENTITY_ENDER_DRAGON_SHOOT, 3f, 1f);
    }

    // ---------------- Phase 2 ----------------

    private void summonArmy() {
        announce("Nghệ thuật khiển quân");
        plugin.removeGuards();
        Mob boss = plugin.boss;
        for (int i = 0; i < 3; i++) {
            Location at = boss.getLocation();
            plugin.guards.add(boss.getWorld().spawn(at, Pillager.class, m -> {
                plugin.prepareMinion(m, "Cung thủ");
                m.getEquipment().setItemInMainHand(new ItemStack(Material.CROSSBOW));
                m.getEquipment().setItemInMainHandDropChance(0);
            }));
            plugin.guards.add(boss.getWorld().spawn(at, Vindicator.class, m -> {
                plugin.prepareMinion(m, "Đao phủ");
                m.getEquipment().setItemInMainHand(new ItemStack(Material.IRON_AXE));
                m.getEquipment().setItemInMainHandDropChance(0);
            }));
        }
        burstAt(Particle.LARGE_SMOKE, 60);
        burstAt(Particle.FLAME, 80);
        ring(boss.getLocation(), 4);
        boss.getWorld().playSound(boss.getLocation(), Sound.EVENT_RAID_HORN, 4f, 1f);
    }

    private void drain() {
        announce("Đánh cắp sinh mệnh");
        Mob boss = plugin.boss;
        Location center = boss.getLocation();
        burstAt(Particle.DAMAGE_INDICATOR, 50);
        burstAt(Particle.SOUL, 80);
        ring(center, 8); // đúng tầm đẩy lùi
        plugin.drained = 0;
        plugin.draining = true;
        // Sức nổ 4 = TNT; không lửa, không phá block
        boss.getWorld().createExplosion(center, 4.0f, false, false, boss);
        plugin.draining = false;
        boss.setHealth(Math.min(plugin.type.max2, boss.getHealth() + plugin.drained));
        for (LivingEntity e : plugin.everyone(8)) {
            e.knockback(1.0, center.getX() - e.getLocation().getX(), center.getZ() - e.getLocation().getZ());
        }
    }

    private void curse() {
        announce("Ma thuật thượng cổ");
        Mob boss = plugin.boss;
        ring(boss.getLocation(), 20);
        boss.getWorld().playSound(boss.getLocation(), Sound.ENTITY_WITHER_SPAWN, 1f, 0.8f);
        List<LivingEntity> all = new ArrayList<>(plugin.everyone(20));
        for (Mob minion : plugin.guards) {
            if (minion.getWorld() == boss.getWorld()
                    && minion.getLocation().distanceSquared(boss.getLocation()) <= 400) all.add(minion);
        }
        for (LivingEntity e : all) {
            e.setFireTicks(200);
            e.addPotionEffect(new PotionEffect(PotionEffectType.WITHER, 200, 1));
            e.addPotionEffect(new PotionEffect(PotionEffectType.NAUSEA, 200, 1));
        }
    }

    /** Tối đa 4 mục tiêu, ưu tiên người chơi; tia bám theo mục tiêu trong 10 giây. */
    private void deathRay() {
        announce("Tia sáng tử vong");
        Mob boss = plugin.boss;
        Comparator<LivingEntity> order = Comparator
                .comparing((LivingEntity e) -> !(e instanceof Player))
                .thenComparingDouble(e -> e.getLocation().distanceSquared(boss.getLocation()));
        List<LivingEntity> marked = plugin.everyone(32).stream().sorted(order).limit(4).toList();
        boss.getWorld().playSound(boss.getLocation(), Sound.ENTITY_GUARDIAN_ATTACK, 3f, 1f);
        int[] step = {0};
        plugin.getServer().getScheduler().runTaskTimer(plugin, task -> {
            int i = ++step[0];
            if (plugin.boss != boss || i > 50) {
                task.cancel();
                return;
            }
            for (LivingEntity e : marked) {
                if (!e.isValid() || e.isDead() || e.getWorld() != boss.getWorld()
                        || e.getLocation().distanceSquared(boss.getLocation()) > 48 * 48) continue;
                beam(boss.getEyeLocation(), e.getLocation().add(0, e.getHeight() / 2, 0));
                if (i % 5 == 0) plugin.hurt(e, RAY_DAMAGE);
            }
        }, 0L, 4L);
    }

    /** Chùm hạt bùng ra quanh thân boss. */
    private void burstAt(Particle particle, int count) {
        Location at = plugin.boss.getLocation().add(0, 1.2, 0);
        at.getWorld().spawnParticle(particle, at, count, 1.2, 1.0, 1.2, 0.05);
    }

    private static void beam(Location from, Location to) {
        Vector line = to.toVector().subtract(from.toVector());
        int points = (int) (line.length() * 3) + 1;
        Vector step = line.multiply(1.0 / points);
        Location at = from.clone();
        for (int i = 0; i < points; i++) {
            from.getWorld().spawnParticle(Particle.ELECTRIC_SPARK, at.add(step), 1, 0, 0, 0, 0);
        }
    }

    /** Vòng lửa xanh hiện 3 giây; force để thấy được cả ở bán kính 50. */
    private void ring(Location center, double radius) {
        int points = (int) (radius * 8);
        for (long delay = 0; delay <= 60; delay += 10) {
            plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
                for (int i = 0; i < points; i++) {
                    double angle = Math.PI * 2 * i / points;
                    center.getWorld().spawnParticle(Particle.SOUL_FIRE_FLAME,
                            center.getX() + Math.cos(angle) * radius, center.getY() + 0.2,
                            center.getZ() + Math.sin(angle) * radius, 1, 0.05, 0.15, 0.05, 0, null, true);
                }
            }, delay);
        }
    }
}
