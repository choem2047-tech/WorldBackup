package com.worldbackup;

import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;

public final class WorldBackupPlugin extends JavaPlugin {

    private BackupManager backupManager;

    @Override
    public void onEnable() {
        saveDefaultConfig();

        this.backupManager = new BackupManager(this);
        this.backupManager.startScheduler();

        PluginCommand command = getCommand("worldbackup");
        if (command != null) {
            BackupCommand executor = new BackupCommand(this, backupManager);
            command.setExecutor(executor);
            command.setTabCompleter(executor);
        }

        getLogger().info("WorldBackup 플러그인이 활성화되었습니다.");
        getLogger().info("백업 폴더: " + backupManager.getBackupDirectory());
        getLogger().info("자동 백업 주기: " + getConfig().getInt("interval-minutes", 60) + "분 / 보관 기간: " + getConfig().getInt("retention-hours", 72) + "시간");
    }

    @Override
    public void onDisable() {
        if (backupManager != null) {
            backupManager.stopScheduler();
            backupManager.restoreAutoSaveNow();
        }
        getLogger().info("WorldBackup 플러그인이 비활성화되었습니다.");
    }

    public void reloadPluginConfig() {
        reloadConfig();
        backupManager.restartScheduler();
    }
}
