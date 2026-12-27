package com.example.plugin;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.List;
import java.util.Optional;
import java.util.logging.Level;

/** {@code /warp <name>} and {@code /setwarp <name>} */
class WarpCommand implements CommandExecutor {

    private static final String NAME = "name";

    private final Plugin plugin;
    private final WarpRepository warps;

    WarpCommand(Plugin plugin, WarpRepository warps) {
        this.plugin = plugin;
        this.warps = warps;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player) || args.length != 1) {
            return false;
        }
        if (command.getName().equals("setwarp")) {
            setWarp(player, args[0]);
        } else {
            teleport(player, args[0]);
        }
        return true;
    }

    private void teleport(Player player, String name) {
        warps.findByKeyAsync(NAME, name)
            .thenAccept(warp -> onMainThread(() -> teleport(player, warp)))
            .exceptionally(error -> logFailure(name, error));
    }

    private void teleport(Player player, Optional<Warp> found) {
        World world = found.map(warp -> Bukkit.getWorld(warp.getWorld())).orElse(null);
        if (world == null) {
            player.sendMessage("There is no such warp.");
            return;
        }
        Warp warp = found.get();
        player.teleport(new Location(world, warp.getX(), warp.getY(), warp.getZ()));
    }

    private void setWarp(Player player, String name) {
        // Read the location now, while still on the main thread.
        Location target = player.getLocation();
        String world = player.getWorld().getName();
        warps.findByKeyAsync(NAME, name)
            .thenCompose(existing -> {
                Warp warp = existing.orElseGet(() -> new Warp(name));
                warp.moveTo(world, target.getX(), target.getY(), target.getZ());
                return warps.saveAllAsync(List.of(warp));
            })
            .thenRun(() -> onMainThread(() -> player.sendMessage("Warp " + name + " saved.")))
            .exceptionally(error -> logFailure(name, error));
    }

    private void onMainThread(Runnable task) {
        Bukkit.getScheduler().runTask(plugin, task);
    }

    private Void logFailure(String name, Throwable error) {
        plugin.getLogger().log(Level.SEVERE, error, () -> "Warp " + name + " failed");
        return null;
    }
}
