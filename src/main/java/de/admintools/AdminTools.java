package de.admintools;

import com.destroystokyo.paper.event.server.PaperServerListPingEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.EntityTargetEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;

import io.papermc.paper.event.packet.UncheckedSignChangeEvent;
import io.papermc.paper.math.Position;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Material;
import org.bukkit.block.Sign;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.sign.Side;

import java.util.*;

public final class AdminTools extends JavaPlugin implements Listener {

    private static final String NOT_FOUND = "-";
    // Uebersetzungsschluessel, die nur Clients mit der Mod kennen
    private static final List<String> FREECAM_KEYS = List.of("key.freecam.toggle", "key.freecam.controlPlayer.toggle", "key.freecam.tripod.reset", "key.freecam.config.open");

    private final Set<UUID> vanished = new HashSet<>();
    private final Map<UUID, Location> checks = new HashMap<>();

    @Override
    public void onEnable() {
        getServer().getPluginManager().registerEvents(this, this);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player admin)) {
            error(sender, "Nur im Spiel nutzbar.");
            return true;
        }
        switch (command.getName().toLowerCase(Locale.ROOT)) {
            case "vanish" -> toggleVanish(admin);
            case "inv", "ec" -> {
                if (args.length != 1) return false;
                Player target = find(admin, args[0]);
                if (target != null) {
                    admin.openInventory(command.getName().equalsIgnoreCase("ec")
                            ? target.getEnderChest() : target.getInventory());
                }
            }
            case "player" -> {
                if (args.length != 2 || !args[0].equalsIgnoreCase("spawnpoint")) return false;
                Player target = find(admin, args[1]);
                if (target != null) showSpawnpoint(admin, target);
            }
            default -> {
                return false;
            }
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        String name = command.getName().toLowerCase(Locale.ROOT);
        if (name.equals("player") && args.length == 1) return List.of("spawnpoint");
        if (name.equals("vanish")) return List.of();
        return null; // null = Spielernamen
    }

    private Player find(Player admin, String name) {
        Player target = Bukkit.getPlayerExact(name);
        if (target == null) error(admin, name + " ist nicht online.");
        return target;
    }

    private void showSpawnpoint(Player admin, Player target) {
        Location spawn = target.getRespawnLocation();
        if (spawn == null) {
            info(admin, target.getName() + " hat kein Bett bzw. keinen Respawn-Anker.");
            return;
        }
        info(admin, "Spawnpunkt von " + target.getName() + ": X " + spawn.getBlockX()
                + " Y " + spawn.getBlockY() + " Z " + spawn.getBlockZ()
                + " (" + spawn.getWorld().getName() + ")");
    }

    // ---------- Vanish ----------

    private void toggleVanish(Player admin) {
        if (vanished.remove(admin.getUniqueId())) {
            Bukkit.getOnlinePlayers().forEach(p -> p.showPlayer(this, admin));
            info(admin, "Du bist wieder sichtbar.");
            return;
        }
        vanished.add(admin.getUniqueId());
        Bukkit.getOnlinePlayers().stream().filter(p -> !p.isOp()).forEach(p -> p.hidePlayer(this, admin));
        info(admin, "Du bist jetzt unsichtbar.");
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player joined = event.getPlayer();
        if (vanished.contains(joined.getUniqueId())) {
            event.joinMessage(null);
            Bukkit.getOnlinePlayers().stream().filter(p -> !p.isOp()).forEach(p -> p.hidePlayer(this, joined));
            info(joined, "Du bist noch unsichtbar.");
        }
        if (joined.isOp()) return;
        Bukkit.getScheduler().runTaskLater(this, () -> checkFreecam(joined), 60L);
        for (UUID id : vanished) {
            Player hidden = Bukkit.getPlayer(id);
            if (hidden != null) joined.hidePlayer(this, hidden);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        checks.remove(event.getPlayer().getUniqueId());
        if (vanished.contains(event.getPlayer().getUniqueId())) event.quitMessage(null);
    }

    @EventHandler
    public void onPickup(EntityPickupItemEvent event) {
        if (vanished.contains(event.getEntity().getUniqueId())) event.setCancelled(true);
    }

    @EventHandler
    public void onTarget(EntityTargetEvent event) {
        if (event.getTarget() != null && vanished.contains(event.getTarget().getUniqueId())) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onPing(PaperServerListPingEvent event) {
        long hidden = vanished.stream().filter(id -> Bukkit.getPlayer(id) != null).count();
        event.setNumPlayers(Math.max(0, event.getNumPlayers() - (int) hidden));
        event.getListedPlayers().removeIf(info -> vanished.contains(info.id()));
    }

    // ---------- Anti-FreeCam ----------

    /** Zeigt dem Client kurz ein unsichtbar geschlossenes Schild; er schickt den uebersetzten Text zurueck. */
    private void checkFreecam(Player player) {
        if (!player.isOnline()) return;
        Location loc = player.getLocation().getBlock().getLocation().add(0, 2, 0);
        BlockData data = Material.OAK_SIGN.createBlockData();
        Sign sign = (Sign) data.createBlockState();
        for (int i = 0; i < FREECAM_KEYS.size(); i++) {
            sign.getSide(Side.FRONT).line(i, Component.translatable(FREECAM_KEYS.get(i)).fallback(NOT_FOUND));
        }
        checks.put(player.getUniqueId(), loc);
        player.sendBlockChange(loc, data);
        player.sendBlockUpdate(loc, sign);
        player.openVirtualSign(Position.block(loc), Side.FRONT);
        Bukkit.getScheduler().runTaskLater(this, () -> {
            if (!player.isOnline()) return;
            player.closeInventory();
            player.sendBlockChange(loc, loc.getBlock().getBlockData());
        }, 3L);
    }

    @EventHandler
    public void onSignAnswer(UncheckedSignChangeEvent event) {
        Player player = event.getPlayer();
        Location loc = checks.get(player.getUniqueId());
        if (loc == null) return;
        var pos = event.getEditedBlockPosition();
        if (pos.blockX() != loc.getBlockX() || pos.blockY() != loc.getBlockY() || pos.blockZ() != loc.getBlockZ()) return;
        checks.remove(player.getUniqueId());
        event.setCancelled(true);

        List<Component> lines = event.lines();
        for (int i = 0; i < FREECAM_KEYS.size() && i < lines.size(); i++) {
            String answer = PlainTextComponentSerializer.plainText().serialize(lines.get(i));
            if (!answer.isEmpty() && !answer.equals(NOT_FOUND) && !answer.equals(FREECAM_KEYS.get(i))) {
                getLogger().info(player.getName() + ": FreeCam erkannt (" + answer + ")");
                player.kick(Component.text("FreeCam ist auf diesem Server verboten.", NamedTextColor.RED));
                return;
            }
        }
    }

    private void info(CommandSender sender, String text) {
        sender.sendMessage(Component.text(text, NamedTextColor.GREEN));
    }

    private void error(CommandSender sender, String text) {
        sender.sendMessage(Component.text(text, NamedTextColor.RED));
    }
}
