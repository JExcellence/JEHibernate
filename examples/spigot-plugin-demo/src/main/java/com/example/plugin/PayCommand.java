package com.example.plugin;

import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/** {@code /pay <player> <amount>} */
class PayCommand implements CommandExecutor {

    private final Plugin plugin;
    private final BalanceService balances;

    PayCommand(Plugin plugin, BalanceService balances) {
        this.plugin = plugin;
        this.balances = balances;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player payer) || args.length != 2 || !args[1].matches("[1-9]\\d{0,8}")) {
            return false;
        }
        Player receiver = Bukkit.getPlayerExact(args[0]);
        if (receiver == null || receiver.equals(payer)) {
            payer.sendMessage("Choose another player who is online.");
            return true;
        }

        long amount = Long.parseLong(args[1]);
        // Off the main thread for the database, then back for the Bukkit API.
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            boolean paid = balances.transfer(payer.getUniqueId(), receiver.getUniqueId(), amount);
            Bukkit.getScheduler().runTask(plugin, () -> {
                payer.sendMessage(paid ? "Paid " + amount + " to " + receiver.getName() : "You cannot afford that.");
                if (paid) {
                    receiver.sendMessage(payer.getName() + " paid you " + amount);
                }
            });
        });
        return true;
    }
}
