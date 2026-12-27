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

    // Sát thương gốc, đã tính ngược từ giáp netherite + Bảo vệ IV
    private static final double P1_DAMAGE = 26.81;     // ~2 tim
    private static final double P2_DAMAGE = 32.95;     // ~2.75 tim
    static final double CHARGE_DAMAGE = 47.74; // ~5 tim
    private static final double STRENGTH_BONUS = 3.0;  // Sức mạnh I

    Zombie boss;
    final List<Zombie> guards = new ArrayList<>();
    private BossBar bar1, bar2; // mỗi phase một thanh máu
    private int phase;
    private boolean transforming, hit, spawning;
    private SkillSet skills;
    private long despawnAt, dragonHitAt;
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
            broadcast("Nhà Vua đã lui về bóng tối...", NamedTextColor.GRAY);
            removeBoss();
            return;
        }

        updateTicket();
        updateBar();
        if (transforming) return;
        retarget();
        commandGuards();
        attackDragon(t);
        skills.tick(t);
    }

    // ---------------- Triệu hồi ----------------

    boolean isBusy() { return boss != null || spawning; }

    /** Số mili giây còn lại trước khi được triệu hồi tiếp (lưu file, restart không mất). */
    long cooldownLeft() {
        File file = new File(getDataFolder(), "data.yml");
        return YamlConfiguration.loadConfiguration(file).getLong("next-summon", 0) - now();
    }

    private void startCooldown() {
        YamlConfiguration data = new YamlConfiguration();
        data.set("next-summon", now() + getConfig().getLong("summon-cooldown-minutes") * 60_000L);
        try {
            data.save(new File(getDataFolder(), "data.yml"));
        } catch (IOException ex) {
            getLogger().warning("Không lưu được data.yml: " + ex.getMessage());
        }
    }

    /** Báo trước, sau đó boss xuất hiện tại chỗ người triệu hồi. */
    void summon(Location where) {
        spawning = true;
        Location loc = where.clone();
        broadcast("Cả server đang phải chịu uy áp của một vương quyền cổ xưa", NamedTextColor.DARK_PURPLE);
        long delay = Math.max(1, getConfig().getLong("warning-seconds") * 20);
        // Dải hạt lửa đánh dấu vòng bán kính 5 block trong lúc chờ
        var ring = getServer().getScheduler().runTaskTimer(this, () -> drawRing(loc, 5), 0L, 10L);
        getServer().getScheduler().runTaskLater(this, () -> {
            ring.cancel();
            spawning = false;
            spawnBoss(nearby(loc));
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

    private void spawnBoss(Location loc) {
        loc.getChunk().addPluginChunkTicket(this);
        ticket = loc.getChunk();
        phase = 1;
        damageMap.clear();
        transforming = hit = false;
        boss = loc.getWorld().spawn(loc, Zombie.class, z -> {
            prepare(z, "King Zombie");
            set(z, Attribute.MAX_HEALTH, 600);
            set(z, Attribute.ATTACK_DAMAGE, P1_DAMAGE);
            set(z, Attribute.FOLLOW_RANGE, 48);
            set(z, Attribute.KNOCKBACK_RESISTANCE, 0.8);
            z.setHealth(600);
            equip(z, Material.DIAMOND_HELMET, Material.DIAMOND_CHESTPLATE,
                    Material.DIAMOND_LEGGINGS, Material.DIAMOND_BOOTS, Material.IRON_SPEAR);
        });
        if (!boss.isValid()) {
            getLogger().warning("Không spawn được boss (kiểm tra difficulty và WorldGuard).");
            removeBoss();
            return;
        }
        long t = now();
        despawnAt = t + getConfig().getLong("idle-despawn-minutes") * 60_000L;
        skills = new Phase1Skills(this, t);
        bar1 = BossBar.bossBar(Component.text("King Zombie - Phase 1", NamedTextColor.GOLD), 1f,
                BossBar.Color.YELLOW, BossBar.Overlay.PROGRESS);
        bar2 = BossBar.bossBar(Component.text("King Zombie - Phase 2", NamedTextColor.RED), 1f,
                BossBar.Color.RED, BossBar.Overlay.PROGRESS);
        broadcast("Kẻ trỗi dậy từ ngai vàng đã mục nát, hắn sẽ lấy lại vương quyền đã đánh mất, "
                + "lấy những kẻ đã gọi hắn dậy để lót đường. Nhà vua đã trở lại, hãy truy tìm và đoạt lấy vương quyền (X: "
                + loc.getBlockX() + ", Y: " + loc.getBlockY() + ", Z: " + loc.getBlockZ() + ")", NamedTextColor.GOLD);
    }

    void prepare(Zombie z, String name) {
        z.setAdult();
        z.setPersistent(false); // không lưu vào map, tránh boss "mồ côi" sau restart
        z.setRemoveWhenFarAway(false);
        z.setCanPickupItems(false);
        z.setShouldBurnInDay(false);
        z.customName(Component.text(name, NamedTextColor.GOLD));
        z.setCustomNameVisible(true);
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
        boss.setHealth(12); // 2% của 600
        boss.setAI(false);
        boss.setVelocity(new Vector());
        removeGuards();
        broadcast("Nhà vua thức tỉnh", NamedTextColor.DARK_RED);
        boss.getWorld().playSound(boss.getLocation(), Sound.ENTITY_ENDER_DRAGON_GROWL, 2f, 0.8f);
        Zombie current = boss;
        getServer().getScheduler().runTaskLater(this, () -> {
            if (boss != current || !boss.isValid()) return;
            phase = 2;
            set(boss, Attribute.MAX_HEALTH, 400);
            set(boss, Attribute.ATTACK_DAMAGE, P2_DAMAGE);
            boss.setHealth(400);
            equip(boss, Material.NETHERITE_HELMET, Material.NETHERITE_CHESTPLATE,
                    Material.NETHERITE_LEGGINGS, Material.NETHERITE_BOOTS, Material.DIAMOND_SPEAR);
            boss.setAI(true);
            transforming = false;
            skills = new Phase2Skills(this, now());
        }, 40L);
    }

    // ---------------- Sự kiện ----------------

    // Chỉnh sát thương boss gây ra lên người chơi
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBossAttack(EntityDamageByEntityEvent e) {
        if (boss == null || e.getDamager() != boss) return;
        if (e.getCause() == EntityDamageEvent.DamageCause.ENTITY_EXPLOSION) {
            if (e.getEntity() == boss || guards.contains(e.getEntity())) e.setCancelled(true);
            return;
        }
        if (!(e.getEntity() instanceof Player p)) return;
        if (transforming) { e.setCancelled(true); return; }
        double damage = skills.isCharging(p) ? CHARGE_DAMAGE : (phase == 1 ? P1_DAMAGE : P2_DAMAGE);
        if (boss.hasPotionEffect(PotionEffectType.STRENGTH)) damage += STRENGTH_BONUS;
        e.setDamage(damage);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBossHurt(EntityDamageEvent e) {
        if (boss == null || e.getEntity() != boss) return;
        if (e.getCause() == EntityDamageEvent.DamageCause.KILL) return;
        if (transforming) { e.setCancelled(true); return; }

        if (e.getDamageSource().getCausingEntity() instanceof LivingEntity foe
                && !(foe instanceof Player) && foe != boss && !guards.contains(foe)) {
            attackers.add(foe);
        }

        boolean toPhase2 = phase == 1 && boss.getHealth() - e.getFinalDamage() <= 12;
        if (e.getDamageSource().getCausingEntity() instanceof Player attacker) {
            // chỉ tính phần máu thực sự bị trừ
            double left = boss.getHealth() - (phase == 1 ? 12 : 0);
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
            broadcast("Nhà vua băng hà, ngai vàng để trống", NamedTextColor.GOLD);
            payTop();
            if (e.getDamageSource().getCausingEntity() instanceof Player killer) rollPet(killer);
            boss = null;
            removeBoss();
        }
    }

    // ---------------- Phần thưởng ----------------

    /** Phải gây ít nhất 10% máu ở MỖI phase: 60/600 và 40/400. */
    private boolean eligible(UUID id) {
        double[] dealt = damageMap.get(id);
        return dealt != null && dealt[0] >= 60 - 0.001 && dealt[1] >= 40 - 0.001;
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
        // Hứng phản hồi của KhoPet để biết pet có thật sự được trao không
        StringBuilder reply = new StringBuilder();
        CommandSender sender = Bukkit.createCommandSender(
                message -> reply.append(PlainTextComponentSerializer.plainText().serialize(message)));
        Bukkit.dispatchCommand(sender, getConfig().getString("pet-command")
                .replace("{player}", killer.getName()));
        String result = reply.toString();
        if (result.contains("Đã tặng pet")) {
            broadcast(killer.getName() + " ra đòn kết liễu và nhận được pet Zombie! Mở /khopet để trang bị.",
                    NamedTextColor.GREEN);
        } else if (result.contains("đã có pet này")) {
            // Pet trùng: mua lại bằng tiền, pet đang có vẫn giữ nguyên
            boolean paid = console(getConfig().getString("money-command")
                    .replace("{player}", killer.getName())
                    .replace("{amount}", String.valueOf(getConfig().getLong("pet-buyback"))));
            broadcast("Tổng tài sẽ mua lại con pet này với giá 10M", NamedTextColor.GOLD);
            if (!paid) broadcast("Lỗi lệnh tiền, " + killer.getName() + " hãy báo admin.", NamedTextColor.RED);
        } else if (result.contains("đã đầy")) {
            broadcast(killer.getName() + " trúng pet Zombie nhưng kho pet đã đầy.", NamedTextColor.GRAY);
        } else {
            broadcast(killer.getName() + " trúng pet Zombie nhưng chưa trao được, hãy báo admin.", NamedTextColor.RED);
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
        List<? extends LivingEntity> pool = targets(48).isEmpty() ? creatures(radius) : targets(radius);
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
        List<Player> players = targets(48);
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
        if (phase == 1) bar1.progress((float) Math.clamp((health - 12) / 588, 0.0, 1.0));
        else bar2.progress((float) Math.clamp(health / 400, 0.0, 1.0));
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
        attackers.removeIf(a -> !a.isValid() || a.isDead() || a.getWorld() != boss.getWorld()
                || a.getLocation().distanceSquared(boss.getLocation()) > 48 * 48);
        if (attackers.isEmpty()) return;
        LivingEntity foe = attackers.iterator().next();
        for (Zombie guard : guards) {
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
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (command.getName().equalsIgnoreCase("tedan")) {
            if (sender instanceof Player p) menu.open(p);
            else sender.sendMessage("Chỉ người chơi dùng được lệnh này.");
            return true;
        }
        if (args.length == 1 && args[0].equalsIgnoreCase("spawn") && sender instanceof Player p) {
            if (isBusy()) sender.sendMessage("Boss đang tồn tại hoặc sắp xuất hiện.");
            else summon(p.getLocation());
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
