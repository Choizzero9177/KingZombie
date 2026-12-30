package me.kingzombie;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Zombie;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

/** Phase 1: Lời triệu gọi của nhà vua + Tiếng gầm của vương quyền. */
final class Phase1Skills extends SkillSet {
    private long summonAt, roarAt, globalAt;

    Phase1Skills(KingZombiePlugin plugin, long now) {
        super(plugin);
        summonAt = now;
        roarAt = now;
        globalAt = now + 3000;
    }

    @Override
    void tick(long now) {
        if (now < globalAt || plugin.focus(32) == null) return;
        if (now >= summonAt) {
            summonGuards();
            summonAt = now + 50_000;
            globalAt = now + 3000;
        } else if (now >= roarAt && !plugin.victims(6).isEmpty()) {
            roar();
            roarAt = now + 30_000;
            globalAt = now + 3000;
        }
    }

    private void summonGuards() {
        announce("Lời triệu gọi của nhà vua");
        plugin.removeGuards();
        Mob boss = plugin.boss;
        int[][] offsets = {{2, 0}, {-2, 0}, {0, 2}, {0, -2}};
        for (int[] o : offsets) {
            Location loc = boss.getLocation().add(o[0], 0, o[1]);
            if (!loc.getBlock().isPassable()) loc = boss.getLocation();
            plugin.guards.add(boss.getWorld().spawn(loc, Zombie.class, z -> {
                plugin.prepare(z, "Cận vệ");
                KingZombiePlugin.equip(z, Material.COPPER_HELMET, Material.COPPER_CHESTPLATE,
                        Material.COPPER_LEGGINGS, Material.COPPER_BOOTS, Material.IRON_SWORD);
            }));
        }
        KingZombiePlugin.firework(boss.getLocation(), 80, 1.5);
        boss.getWorld().playSound(boss.getLocation(), Sound.EVENT_RAID_HORN, 4f, 1f);
    }

    private void roar() {
        announce("Tiếng gầm của vương quyền");
        Mob boss = plugin.boss;
        Location center = boss.getLocation();
        boss.getWorld().playSound(center, Sound.ENTITY_WARDEN_ROAR, 2f, 1f);
        KingZombiePlugin.firework(center, 250, 3);
        // Sức nổ 3 = creeper; không lửa, không phá block
        boss.getWorld().createExplosion(center, 3.0f, false, false, boss);
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (plugin.boss != boss) return;
            for (LivingEntity p : plugin.victims(6)) {
                // Đẩy lùi II = thêm lực 1.0
                p.knockback(1.0, center.getX() - p.getLocation().getX(),
                        center.getZ() - p.getLocation().getZ());
                p.addPotionEffect(new PotionEffect(PotionEffectType.WEAKNESS, 200, 0));
            }
        });
    }
}
