package com.example.plugin;

import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;

class JoinListener implements Listener {

    private final BalanceService balances;

    JoinListener(BalanceService balances) {
        this.balances = balances;
    }

    /** This event does not run on the main thread, so waiting for the database is fine here. */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onPreLogin(AsyncPlayerPreLoginEvent event) {
        if (event.getLoginResult() == AsyncPlayerPreLoginEvent.Result.ALLOWED) {
            balances.playerJoined(event.getUniqueId(), event.getName());
        }
    }
}
