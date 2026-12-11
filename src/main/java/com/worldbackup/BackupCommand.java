package com.worldbackup;

import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;

public final class BackupCommand implements CommandExecutor, TabCompleter {

    private static final MiniMessage MINI_MESSAGE = MiniMessage.miniMessage();
    private static final List<String> SUBCOMMANDS = List.of("now", "reload", "status");

    private final WorldBackupPlugin plugin;
    private final BackupManager backupManager;

    public BackupCommand(WorldBackupPlugin plugin, BackupManager backupManager) {
        this.plugin = plugin;
        this.backupManager = backupManager;
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, @NotNull String[] args) {
        if (!sender.hasPermission("worldbackup.admin")) {
            sender.sendMessage(MINI_MESSAGE.deserialize("<red>[월드 백업] 이 명령어를 사용할 권한이 없습니다.</red>"));
            return true;
        }

        if (args.length == 0) {
            sendHelp(sender);
            return true;
        }

        switch (args[0].toLowerCase()) {
            case "now" -> {
                if (backupManager.isBackingUp()) {
                    sender.sendMessage(MINI_MESSAGE.deserialize("<red>[월드 백업] 이미 백업이 진행 중입니다.</red>"));
                    return true;
                }
                backupManager.startBackup(true);
            }
            case "reload" -> {
                plugin.reloadPluginConfig();
                sender.sendMessage(MINI_MESSAGE.deserialize("<green>[월드 백업] 설정(config.yml)을 다시 불러오고 스케줄러를 재시작했습니다.</green>"));
            }
            case "status" -> {
                BackupManager.BackupStats stats = backupManager.getBackupStats();
                long interval = plugin.getConfig().getLong("interval-minutes", 60L);
                long retention = plugin.getConfig().getLong("retention-hours", 72L);
                String state = backupManager.isBackingUp() ? "<yellow>진행 중</yellow>" : "<green>대기 중</green>";

                sender.sendMessage(MINI_MESSAGE.deserialize("<gold>====== [WorldBackup 상태] ======</gold>"));
                sender.sendMessage(MINI_MESSAGE.deserialize("<gray>현재 상태:</gray> " + state));
                sender.sendMessage(MINI_MESSAGE.deserialize("<gray>백업 폴더:</gray> <white>" + backupManager.getBackupDirectory() + "</white>"));
                sender.sendMessage(MINI_MESSAGE.deserialize("<gray>자동 백업 주기:</gray> <white>" + interval + "분</white>"));
                sender.sendMessage(MINI_MESSAGE.deserialize("<gray>보관 기간:</gray> <white>" + (retention > 0 ? retention + "시간" : "제한 없음") + "</white>"));
                sender.sendMessage(MINI_MESSAGE.deserialize("<gray>저장된 백업:</gray> <white>" + stats.count() + "개 (" + BackupManager.formatBytes(stats.totalBytes()) + ")</white>"));
            }
            default -> sendHelp(sender);
        }

        return true;
    }

    private void sendHelp(CommandSender sender) {
        sender.sendMessage(MINI_MESSAGE.deserialize("<gold>[WorldBackup 명령어]</gold>"));
        sender.sendMessage(MINI_MESSAGE.deserialize("<yellow>/wb now</yellow> <gray>- 지금 즉시 월드 전체 백업 실행</gray>"));
        sender.sendMessage(MINI_MESSAGE.deserialize("<yellow>/wb reload</yellow> <gray>- config.yml 설정 리로드</gray>"));
        sender.sendMessage(MINI_MESSAGE.deserialize("<yellow>/wb status</yellow> <gray>- 백업 주기 및 저장된 백업 현황 확인</gray>"));
    }

    @Override
    public @Nullable List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, @NotNull String[] args) {
        if (args.length == 1 && sender.hasPermission("worldbackup.admin")) {
            String prefix = args[0].toLowerCase();
            return SUBCOMMANDS.stream()
                    .filter(sub -> sub.startsWith(prefix))
                    .toList();
        }
        return List.of();
    }
}
