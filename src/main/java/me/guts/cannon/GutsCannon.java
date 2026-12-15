package me.guts.cannon;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.*;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public class GutsCannon extends JavaPlugin implements Listener, CommandExecutor {

    private NamespacedKey itemKey;
    private NamespacedKey playerProstheticKey;
    private NamespacedKey projectileKey;
    private final Map<UUID, Long> cooldowns = new HashMap<>();

    @Override
    public void onEnable() {
        saveDefaultConfig();
        itemKey = new NamespacedKey(this, "guts_prosthetic_item");
        playerProstheticKey = new NamespacedKey(this, "has_guts_prosthetic");
        projectileKey = new NamespacedKey(this, "guts_cannon_ball");

        getServer().getPluginManager().registerEvents(this, this);
        if (getCommand("gutscannon") != null) {
            getCommand("gutscannon").setExecutor(this);
        }

        // Пассивные баффы для тех, кто уже установил протез
        new BukkitRunnable() {
            @Override
            public void run() {
                for (Player player : Bukkit.getOnlinePlayers()) {
                    if (hasProsthetic(player)) {
                        player.addPotionEffect(new PotionEffect(PotionEffectType.RESISTANCE, 30, 0, true, false));
                        player.addPotionEffect(new PotionEffect(PotionEffectType.STRENGTH, 30, 0, true, false));
                    }
                }
            }
        }.runTaskTimer(this, 0L, 20L);
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, @NotNull String[] args) {
        if (!(sender instanceof Player player)) return true;
        player.getInventory().addItem(createCannonItem());
        player.sendMessage(Component.text("Вы получили Протез Чёрного Мечника! Нажмите ПКМ, чтобы установить его.", NamedTextColor.DARK_RED));
        return true;
    }

    private ItemStack createCannonItem() {
        ItemStack item = new ItemStack(Material.NETHERITE_INGOT);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.displayName(Component.text("Протез Чёрного Мечника", NamedTextColor.DARK_RED, TextDecoration.BOLD)
                    .decoration(TextDecoration.ITALIC, false));
            meta.lore(List.of(
                    Component.text("ПКМ — Установить протез (предмет исчезнет).", NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false),
                    Component.text("После установки: Shift + Q — Выстрел из пушки.", NamedTextColor.GOLD).decoration(TextDecoration.ITALIC, false),
                    Component.text("Пассивно: Постоянные Сила I и Сопротивление I.", NamedTextColor.DARK_PURPLE).decoration(TextDecoration.ITALIC, false)
            ));
            meta.getPersistentDataContainer().set(itemKey, PersistentDataType.BYTE, (byte) 1);
            item.setItemMeta(meta);
        }
        return item;
    }

    private boolean isCannonItem(ItemStack item) {
        if (item == null || !item.hasItemMeta()) return false;
        return item.getItemMeta().getPersistentDataContainer().has(itemKey, PersistentDataType.BYTE);
    }

    private boolean hasProsthetic(Player player) {
        return player.getPersistentDataContainer().has(playerProstheticKey, PersistentDataType.BYTE);
    }

    // 1. Установка протеза по ПКМ (предмет исчезает)
    @EventHandler
    public void onInstall(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_AIR && event.getAction() != Action.RIGHT_CLICK_BLOCK) return;

        Player player = event.getPlayer();
        ItemStack item = event.getItem();
        if (!isCannonItem(item)) return;

        event.setCancelled(true);

        if (hasProsthetic(player)) {
            player.sendMessage(Component.text("У вас уже установлен протез! Используйте Shift + Q (с предметом в руке) для выстрела.", NamedTextColor.RED));
            return;
        }

        item.setAmount(item.getAmount() - 1);
        player.getPersistentDataContainer().set(playerProstheticKey, PersistentDataType.BYTE, (byte) 1);

        player.playSound(player.getLocation(), Sound.BLOCK_ANVIL_USE, 1.0f, 0.7f);
        player.playSound(player.getLocation(), Sound.ENTITY_IRON_GOLEM_REPAIR, 1.2f, 0.8f);
        player.getWorld().spawnParticle(Particle.SMOKE, player.getLocation().add(0, 1, 0), 20, 0.3, 0.5, 0.3, 0.05);
        player.sendMessage(Component.text("Протез установлен! Нажмите Shift + Q (держа любой предмет в руке), чтобы выстрелить.", NamedTextColor.GOLD));
    }

    // 2. Выстрел по сочетанию клавиш Shift + Q (присесть + выбросить предмет)
    @EventHandler
    public void onDropComboShoot(PlayerDropItemEvent event) {
        Player player = event.getPlayer();

        if (!player.isSneaking() || !hasProsthetic(player)) return;

        // Отменяем выбрасывание предмета (он остается в руке)
        event.setCancelled(true);

        long now = System.currentTimeMillis();
        long cdMillis = getConfig().getLong("cooldown-seconds", 6) * 1000L;

        // Проверка кулдауна
        if (cooldowns.containsKey(player.getUniqueId())) {
            long timeLeft = (cooldowns.get(player.getUniqueId()) + cdMillis) - now;
            if (timeLeft > 0) {
                player.sendActionBar(Component.text("Перезарядка пушки: " + String.format("%.1f", timeLeft / 1000.0) + " сек.", NamedTextColor.RED));
                player.playSound(player.getLocation(), Sound.BLOCK_DISPENSER_FAIL, 1.0f, 1.2f);
                return;
            }
        }

        cooldowns.put(player.getUniqueId(), now);

        // Запуск снаряда
        Vector direction = player.getEyeLocation().getDirection().normalize();
        Fireball cannonBall = player.launchProjectile(Fireball.class, direction.multiply(2.8));
        cannonBall.setYield(0F);
        cannonBall.setIsIncendiary(false);
        cannonBall.getPersistentDataContainer().set(projectileKey, PersistentDataType.BYTE, (byte) 1);

        // Эффекты выстрела
        Location muzzle = player.getEyeLocation().add(direction.clone().multiply(1.2));
        player.getWorld().playSound(muzzle, Sound.ENTITY_GENERIC_EXPLODE, 1.5f, 0.7f);
        player.getWorld().playSound(muzzle, Sound.ITEM_FIRECHARGE_USE, 1.5f, 0.5f);
        player.getWorld().spawnParticle(Particle.EXPLOSION, muzzle, 2);
        player.getWorld().spawnParticle(Particle.CAMPFIRE_COSY_SMOKE, muzzle, 25, 0.3, 0.3, 0.3, 0.08);
        player.getWorld().spawnParticle(Particle.FLAME, muzzle, 20, 0.2, 0.2, 0.2, 0.15);

        // Отдача игрока назад
        double recoil = getConfig().getDouble("recoil-power", 1.1);
        Vector pushBack = direction.clone().multiply(-recoil);
        pushBack.setY(Math.max(0.25, pushBack.getY() + 0.2));
        player.setVelocity(player.getVelocity().add(pushBack));
    }

    // 3. Взрыв и урон при попадании
    @EventHandler
    public void onImpact(ProjectileHitEvent event) {
        if (!(event.getEntity() instanceof Fireball fireball)) return;
        if (!fireball.getPersistentDataContainer().has(projectileKey, PersistentDataType.BYTE)) return;

        event.setCancelled(true);
        Location hitLoc = fireball.getLocation();
        World world = fireball.getWorld();

        double damage = getConfig().getDouble("damage", 35.0);
        double radius = getConfig().getDouble("explosion-radius", 3.0);

        world.spawnParticle(Particle.EXPLOSION_EMITTER, hitLoc, 1);
        world.spawnParticle(Particle.LAVA, hitLoc, 30, 0.5, 0.5, 0.5, 0.2);
        world.playSound(hitLoc, Sound.ENTITY_GENERIC_EXPLODE, 2.0f, 0.6f);

        Player shooter = (fireball.getShooter() instanceof Player p) ? p : null;

        for (Entity entity : world.getNearbyEntities(hitLoc, radius, radius, radius)) {
            if (entity instanceof LivingEntity target && entity != shooter) {
                target.damage(damage, shooter);
                Vector knockback = target.getLocation().toVector().subtract(hitLoc.toVector()).normalize().multiply(1.5);
                knockback.setY(0.5);
                target.setVelocity(knockback);
            }
        }

        fireball.remove();
    }
}
