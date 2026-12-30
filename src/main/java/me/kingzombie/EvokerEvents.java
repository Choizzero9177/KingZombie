package me.kingzombie;

import com.destroystokyo.paper.event.entity.EnderDragonFireballHitEvent;
import org.bukkit.entity.EvokerFangs;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.AreaEffectCloudApplyEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityPotionEffectEvent;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Răng cắn, hơi thở rồng và hiệu ứng phong ấn của Thần Trí Khởi Nguyên. */
final class EvokerEvents implements Listener {
    // ~2 tim với giáp netherite + Bảo vệ IV
    private static final double FANG_DAMAGE = 26.81;
    private static final int SEAL_TICKS = 200; // chậm V trong 10 giây

    private final KingZombiePlugin plugin;
    private final Map<UUID, Long> sealed = new HashMap<>();

    EvokerEvents(KingZombiePlugin plugin) { this.plugin = plugin; }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBite(EntityDamageByEntityEvent e) {
        if (plugin.boss == null || !(e.getDamager() instanceof EvokerFangs fangs)
                || fangs.getOwner() != plugin.boss) return;
        e.setCancelled(true); // thay bằng sát thương riêng ở tick sau
        if (!(e.getEntity() instanceof Player p)) return;
        var boss = plugin.boss;
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (plugin.boss != boss || p.isDead()) return;
            plugin.hurt(p, FANG_DAMAGE);
            if (p.isDead()) return;
            sealed.put(p.getUniqueId(), System.currentTimeMillis() + SEAL_TICKS * 50L);
            p.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, SEAL_TICKS, 4));
        });
    }

    // Phong ấn không giải được bằng sữa hay totem
    @EventHandler(ignoreCancelled = true)
    public void onCure(EntityPotionEffectEvent e) {
        if (!e.getModifiedType().equals(PotionEffectType.SLOWNESS)) return;
        if (e.getCause() != EntityPotionEffectEvent.Cause.MILK
                && e.getCause() != EntityPotionEffectEvent.Cause.TOTEM) return;
        if (sealed.getOrDefault(e.getEntity().getUniqueId(), 0L) > System.currentTimeMillis()) e.setCancelled(true);
    }

    @EventHandler
    public void onBreath(EnderDragonFireballHitEvent e) {
        if (plugin.boss == null || e.getEntity().getShooter() != plugin.boss) return;
        e.getAreaEffectCloud().setDuration(100);
        e.getAreaEffectCloud().setRadiusPerTick(0f);
    }

    // Hơi thở rồng không làm hại boss và quân của boss
    @EventHandler
    public void onCloud(AreaEffectCloudApplyEvent e) {
        if (plugin.boss == null || e.getEntity().getSource() != plugin.boss) return;
        e.getAffectedEntities().removeIf(v -> v == plugin.boss || plugin.guards.contains(v));
    }
}
