package me.kingzombie;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.*;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.*;

/** Menu "Triệu hồi": hàng 1 có nút sao, hàng 2 đặt nguyên liệu, hàng 3 là kính đen. */
final class SummonMenu implements Listener {
    private static final int BUTTON = 0, FIRST = 9, LAST = 17;

    private record Need(Material material, int amount, String name) {}

    private static final List<Need> ZOMBIE_RECIPE = List.of(
            new Need(Material.WITHER_SKELETON_SKULL, 1, "Đầu Wither"),
            new Need(Material.BLAZE_ROD, 4, "Que quỷ lửa"),
            new Need(Material.ENDER_EYE, 2, "Mắt Ender"),
            new Need(Material.NETHERITE_INGOT, 2, "Phôi netherite"),
            new Need(Material.DIAMOND, 5, "Kim cương"),
            new Need(Material.NETHERITE_UPGRADE_SMITHING_TEMPLATE, 1, "Mảnh nâng cấp netherite"),
            new Need(Material.ROTTEN_FLESH, 64, "Thịt zombie"));

    private static final List<Need> EVOKER_RECIPE = List.of(
            new Need(Material.TOTEM_OF_UNDYING, 1, "Totem bất tử"),
            new Need(Material.NETHERITE_UPGRADE_SMITHING_TEMPLATE, 1, "Mảnh nâng cấp netherite"),
            new Need(Material.NETHERITE_INGOT, 1, "Phôi netherite"),
            new Need(Material.EMERALD, 64, "Ngọc lục bảo"),
            new Need(Material.WITHER_SKELETON_SKULL, 1, "Đầu Wither"));

    private static final List<Need> RAVAGER_RECIPE = List.of(
            new Need(Material.WITHER_SKELETON_SKULL, 1, "Đầu Wither"),
            new Need(Material.NETHERITE_UPGRADE_SMITHING_TEMPLATE, 1, "Mảnh nâng cấp netherite"),
            new Need(Material.NETHERITE_INGOT, 1, "Phôi netherite"),
            new Need(Material.GOLDEN_APPLE, 5, "Táo vàng"),
            new Need(Material.LEATHER, 32, "Da thuộc"));

    private static List<Need> recipe(BossType type) {
        return switch (type) {
            case EVOKER -> EVOKER_RECIPE;
            case RAVAGER -> RAVAGER_RECIPE;
            default -> ZOMBIE_RECIPE;
        };
    }

    private static final class Holder implements InventoryHolder {
        private final BossType type;
        private Inventory inventory;
        Holder(BossType type) { this.type = type; }
        @Override public Inventory getInventory() { return inventory; }
    }

    private final KingZombiePlugin plugin;

    SummonMenu(KingZombiePlugin plugin) { this.plugin = plugin; }

    void open(Player player, BossType type) {
        Holder holder = new Holder(type);
        Inventory inv = Bukkit.createInventory(holder, 27, Component.text("Triệu hồi"));
        holder.inventory = inv;
        ItemStack pane = named(Material.BLACK_STAINED_GLASS_PANE, " ", List.of());
        for (int i = 0; i < 27; i++) {
            if (i < FIRST || i > LAST) inv.setItem(i, pane);
        }
        List<Component> lore = recipe(type).stream()
                .<Component>map(n -> Component.text(n.amount() + "x " + n.name(), NamedTextColor.GRAY))
                .toList();
        inv.setItem(BUTTON, named(Material.NETHER_STAR, "Xác nhận", lore));
        player.openInventory(inv);
    }

    private static ItemStack named(Material material, String name, List<Component> lore) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(Component.text(name, NamedTextColor.GOLD));
        meta.lore(lore);
        item.setItemMeta(meta);
        return item;
    }

    private static boolean isInput(int slot) { return slot >= FIRST && slot <= LAST; }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        Inventory top = e.getView().getTopInventory();
        if (!(top.getHolder() instanceof Holder)) return;
        if (e.getClick() == ClickType.DOUBLE_CLICK) { e.setCancelled(true); return; }
        int slot = e.getRawSlot();
        if (slot < 0 || slot >= top.getSize() || isInput(slot)) return;
        e.setCancelled(true);
        if (slot == BUTTON && e.getWhoClicked() instanceof Player p) trySummon(p, top, ((Holder) top.getHolder()).type);
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (!(e.getView().getTopInventory().getHolder() instanceof Holder)) return;
        for (int slot : e.getRawSlots()) {
            if (slot < 27 && !isInput(slot)) { e.setCancelled(true); return; }
        }
    }

    private void trySummon(Player player, Inventory inv, BossType type) {
        if (plugin.isBusy()) {
            player.sendMessage(Component.text("Đang có boss tồn tại, hãy thử lại sau.", NamedTextColor.RED));
            return;
        }
        long wait = plugin.cooldownLeft(type);
        if (wait > 0) {
            long minutes = (wait + 59_999) / 60_000;
            player.sendMessage(Component.text(type.display + " chưa hồi phục, chờ thêm " + minutes + " phút.", NamedTextColor.RED));
            return;
        }
        if (player.getWorld().getEnvironment() != World.Environment.NORMAL) {
            player.sendMessage(Component.text("Chỉ triệu hồi được ở Overworld.", NamedTextColor.RED));
            return;
        }
        List<String> missing = new ArrayList<>();
        for (Need need : recipe(type)) {
            int have = 0;
            for (int i = FIRST; i <= LAST; i++) {
                ItemStack item = inv.getItem(i);
                if (item != null && item.getType() == need.material()) have += item.getAmount();
            }
            if (have < need.amount()) missing.add((need.amount() - have) + "x " + need.name());
        }
        if (!missing.isEmpty()) {
            player.sendMessage(Component.text("Còn thiếu: " + String.join(", ", missing), NamedTextColor.RED));
            return;
        }
        for (Need need : recipe(type)) {
            int left = need.amount();
            for (int i = FIRST; i <= LAST && left > 0; i++) {
                ItemStack item = inv.getItem(i);
                if (item == null || item.getType() != need.material()) continue;
                int take = Math.min(left, item.getAmount());
                left -= take;
                item.setAmount(item.getAmount() - take);
                inv.setItem(i, item.getAmount() > 0 ? item : null);
            }
        }
        plugin.summon(player.getLocation(), type);
        plugin.getServer().getScheduler().runTask(plugin, () -> player.closeInventory());
    }

    /** Trả lại nguyên liệu còn trong menu. */
    private void giveBack(Player player, Inventory inv) {
        for (int i = FIRST; i <= LAST; i++) {
            ItemStack item = inv.getItem(i);
            if (item == null || item.isEmpty()) continue;
            inv.setItem(i, null);
            Map<Integer, ItemStack> extra = player.isDead()
                    ? Map.of(0, item) : player.getInventory().addItem(item);
            extra.values().forEach(x -> player.getWorld().dropItem(player.getLocation(), x));
        }
    }

    @EventHandler
    public void onClose(InventoryCloseEvent e) {
        if (e.getInventory().getHolder() instanceof Holder && e.getPlayer() instanceof Player p) {
            giveBack(p, e.getInventory());
        }
    }

    void closeAll() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            Inventory top = p.getOpenInventory().getTopInventory();
            if (top.getHolder() instanceof Holder) {
                giveBack(p, top);
                p.closeInventory();
            }
        }
    }
}
