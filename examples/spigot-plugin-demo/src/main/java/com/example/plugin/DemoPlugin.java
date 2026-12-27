package com.example.plugin;

import de.jexcellence.jehibernate.core.JEHibernate;
import de.jexcellence.jehibernate.plugin.PluginPropertyLoader;
import org.bukkit.command.CommandExecutor;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.Objects;
import java.util.Properties;

public class DemoPlugin extends JavaPlugin {

    private JEHibernate jeHibernate;

    @Override
    public void onEnable() {
        // Copies the file on the first start and leaves an existing one alone.
        saveResource("database/hibernate.properties", false);
        Properties database = PluginPropertyLoader.fromPluginDataFolder(
            getDataFolder(), "database", "hibernate.properties");

        jeHibernate = JEHibernate.builder()
            .configuration(config -> config.fromProperties(database))
            .scanPackages("com.example.plugin")
            .build();

        WarpRepository warps = jeHibernate.repositories().get(WarpRepository.class);
        warps.preloadAsync();
        BalanceService balances = jeHibernate.repositories().createWithInjection(BalanceService.class);

        getServer().getPluginManager().registerEvents(new JoinListener(balances), this);
        register("pay", new PayCommand(this, balances));
        WarpCommand warpCommand = new WarpCommand(this, warps);
        register("warp", warpCommand);
        register("setwarp", warpCommand);
    }

    private void register(String command, CommandExecutor executor) {
        Objects.requireNonNull(getCommand(command), command).setExecutor(executor);
    }

    @Override
    public void onDisable() {
        if (jeHibernate != null) {
            jeHibernate.close();
        }
    }
}
