package com.worldbackup;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

public final class BackupManager {

    private static final DateTimeFormatter FILE_TIME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss");
    private static final MiniMessage MINI_MESSAGE = MiniMessage.miniMessage();

    private final WorldBackupPlugin plugin;
    private final AtomicBoolean backingUp = new AtomicBoolean(false);
    private final Map<String, Boolean> previousAutoSaveStates = new ConcurrentHashMap<>();

    private BukkitTask scheduledTask;

    public BackupManager(WorldBackupPlugin plugin) {
        this.plugin = plugin;
    }

    public Path getBackupDirectory() {
        String folderName = plugin.getConfig().getString("backup-folder", "worldbackup");
        if (folderName == null || folderName.isBlank()) {
            folderName = "worldbackup";
        }
        // <서버폴더>/plugins/WorldBackup -> <서버폴더>/worldbackup
        Path pluginDataDir = plugin.getDataFolder().toPath().toAbsolutePath().normalize();
        Path pluginsDir = pluginDataDir.getParent();
        Path serverRoot = (pluginsDir != null && pluginsDir.getParent() != null)
                ? pluginsDir.getParent()
                : Path.of("").toAbsolutePath().normalize();
        return serverRoot.resolve(folderName);
    }

    public boolean isBackingUp() {
        return backingUp.get();
    }

    public void startScheduler() {
        stopScheduler();

        long intervalMinutes = Math.max(1L, plugin.getConfig().getLong("interval-minutes", 60L));
        long initialDelayMinutes = plugin.getConfig().getLong("initial-delay-minutes", intervalMinutes);
        if (initialDelayMinutes <= 0L) {
            initialDelayMinutes = intervalMinutes;
        }

        long initialDelayTicks = initialDelayMinutes * 60L * 20L;
        long periodTicks = intervalMinutes * 60L * 20L;

        this.scheduledTask = Bukkit.getScheduler().runTaskTimer(
                plugin,
                () -> startBackup(false),
                initialDelayTicks,
                periodTicks
        );
    }

    public void stopScheduler() {
        if (this.scheduledTask != null) {
            this.scheduledTask.cancel();
            this.scheduledTask = null;
        }
    }

    public void restartScheduler() {
        startScheduler();
    }

    /**
     * 메인 스레드에서 월드 저장 및 자동 저장 일시 중단 후, 비동기 스레드에서 ZIP 압축을 수행합니다.
     */
    public boolean startBackup(boolean manual) {
        if (!backingUp.compareAndSet(false, true)) {
            return false;
        }

        long startNanos = System.nanoTime();
        notifyAll(getConfigMessage(
                "messages.start",
                "<yellow>[월드 백업]</yellow> <white>월드 전체 자동 백업을 시작합니다. 잠시 렉이 발생할 수 있습니다.</white>"
        ));

        // 1. 메인 스레드에서 모든 로드된 월드의 자동 저장을 잠시 끄고 메모리 데이터를 디스크에 기록
        Map<String, Path> worldFolders = new LinkedHashMap<>();
        previousAutoSaveStates.clear();

        for (World world : Bukkit.getWorlds()) {
            previousAutoSaveStates.put(world.getName(), world.isAutoSave());
            world.setAutoSave(false);
            world.save();

            Path folder = world.getWorldFolder().toPath().toAbsolutePath().normalize();
            String folderKey = folder.getFileName() != null ? folder.getFileName().toString() : world.getName();
            worldFolders.putIfAbsent(folderKey, folder);
        }

        Path backupDir = getBackupDirectory();
        int compressionLevel = clamp(plugin.getConfig().getInt("compression-level", 6),
                Deflater.NO_COMPRESSION, Deflater.BEST_COMPRESSION);
        long retentionHours = plugin.getConfig().getLong("retention-hours", 72L);
        int maxBackups = plugin.getConfig().getInt("max-backups", 0);

        // 2. 비동기 스레드에서 파일 압축 및 오래된 백업 삭제
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            Path tempZip = null;
            Path finalZip = null;
            boolean success = false;
            int deletedCount = 0;
            long finalSize = 0L;

            try {
                Files.createDirectories(backupDir);

                String timestamp = LocalDateTime.now().format(FILE_TIME_FORMAT);
                String fileName = "backup_" + timestamp + ".zip";
                tempZip = backupDir.resolve(fileName + ".tmp");
                finalZip = backupDir.resolve(fileName);

                zipWorlds(worldFolders, tempZip, compressionLevel);
                Files.move(tempZip, finalZip, StandardCopyOption.REPLACE_EXISTING);

                finalSize = Files.size(finalZip);
                deletedCount = cleanupOldBackups(backupDir, finalZip, retentionHours, maxBackups);
                success = true;
            } catch (Exception ex) {
                plugin.getLogger().severe("월드 백업 중 오류가 발생했습니다: " + ex.getMessage());
                ex.printStackTrace();
                if (tempZip != null) {
                    try {
                        Files.deleteIfExists(tempZip);
                    } catch (IOException ignored) {
                    }
                }
            } finally {
                final boolean wasSuccess = success;
                final Path completedFile = finalZip;
                final long sizeBytes = finalSize;
                final int removed = deletedCount;
                final double elapsedSec = (System.nanoTime() - startNanos) / 1_000_000_000.0;

                if (plugin.isEnabled()) {
                    Bukkit.getScheduler().runTask(plugin, () -> {
                        restoreAutoSaveNow();
                        backingUp.set(false);

                        if (wasSuccess && completedFile != null) {
                            String completeMsg = getConfigMessage(
                                    "messages.complete",
                                    "<green>[월드 백업]</green> <white>월드 백업이 완료되었습니다! <gray>({file} | {size} | {time}초)</gray></white>"
                            )
                                    .replace("{file}", completedFile.getFileName().toString())
                                    .replace("{size}", formatBytes(sizeBytes))
                                    .replace("{time}", String.format(Locale.ROOT, "%.1f", elapsedSec));
                            notifyAll(completeMsg);

                            if (removed > 0) {
                                String deletedMsg = getConfigMessage(
                                        "messages.deleted-old",
                                        "<gray>[월드 백업] 보관 기간이 지난 오래된 백업 {count}개를 자동 삭제했습니다.</gray>"
                                ).replace("{count}", String.valueOf(removed));
                                notifyAll(deletedMsg);
                            }
                        } else {
                            notifyAll(getConfigMessage(
                                    "messages.failed",
                                    "<red>[월드 백업]</red> <white>백업 중 오류가 발생했습니다. 서버 콘솔 로그를 확인해주세요.</white>"
                            ));
                        }
                    });
                } else {
                    backingUp.set(false);
                }
            }
        });

        return true;
    }

    public void restoreAutoSaveNow() {
        for (Map.Entry<String, Boolean> entry : previousAutoSaveStates.entrySet()) {
            World world = Bukkit.getWorld(entry.getKey());
            if (world != null) {
                world.setAutoSave(entry.getValue());
            }
        }
        previousAutoSaveStates.clear();
    }

    private void zipWorlds(Map<String, Path> worldFolders, Path outputZip, int compressionLevel) throws IOException {
        byte[] buffer = new byte[65536];

        try (OutputStream fos = Files.newOutputStream(outputZip);
             ZipOutputStream zos = new ZipOutputStream(fos)) {
            zos.setLevel(compressionLevel);

            for (Map.Entry<String, Path> entry : worldFolders.entrySet()) {
                String rootName = entry.getKey();
                Path worldRoot = entry.getValue();
                if (!Files.exists(worldRoot)) {
                    continue;
                }

                Files.walkFileTree(worldRoot, new SimpleFileVisitor<>() {
                    @Override
                    public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                        String fileName = file.getFileName().toString();
                        // 실행 중인 서버가 잠그고 있는 session.lock 파일은 건너뜀 (Windows 파일 잠금 오류 방지)
                        if (fileName.equalsIgnoreCase("session.lock") || fileName.endsWith(".lck")) {
                            return FileVisitResult.CONTINUE;
                        }

                        Path relative = worldRoot.relativize(file);
                        String entryName = rootName + "/" + relative.toString().replace('\\', '/');

                        try (InputStream in = Files.newInputStream(file)) {
                            zos.putNextEntry(new ZipEntry(entryName));
                            int read;
                            while ((read = in.read(buffer)) != -1) {
                                zos.write(buffer, 0, read);
                            }
                            zos.closeEntry();
                        } catch (IOException e) {
                            plugin.getLogger().warning("파일을 백업에서 건너뛰었습니다 (" + entryName + "): " + e.getMessage());
                        }
                        return FileVisitResult.CONTINUE;
                    }

                    @Override
                    public FileVisitResult visitFileFailed(Path file, IOException exc) {
                        plugin.getLogger().warning("접근할 수 없는 파일 건너뜀: " + file + " (" + exc.getMessage() + ")");
                        return FileVisitResult.CONTINUE;
                    }
                });
            }
        }
    }

    private int cleanupOldBackups(Path backupDir, Path latestBackup, long retentionHours, int maxBackups) throws IOException {
        List<Path> backups = new ArrayList<>();
        try (Stream<Path> stream = Files.list(backupDir)) {
            stream.filter(Files::isRegularFile)
                    .filter(p -> {
                        String name = p.getFileName().toString();
                        return name.startsWith("backup_") && name.endsWith(".zip");
                    })
                    .forEach(backups::add);
        }

        int deleted = 0;
        List<Path> remaining = new ArrayList<>();

        // 1. 보관 기간(시간) 초과 파일 삭제
        Instant cutoff = retentionHours > 0 ? Instant.now().minus(Duration.ofHours(retentionHours)) : null;
        for (Path file : backups) {
            if (file.equals(latestBackup)) {
                remaining.add(file);
                continue;
            }
            if (cutoff != null) {
                Instant modified = Files.getLastModifiedTime(file).toInstant();
                if (modified.isBefore(cutoff)) {
                    if (Files.deleteIfExists(file)) {
                        deleted++;
                        continue;
                    }
                }
            }
            remaining.add(file);
        }

        // 2. (선택) 최대 개수 초과 파일 삭제 (오래된 것부터)
        if (maxBackups > 0 && remaining.size() > maxBackups) {
            remaining.sort(Comparator.comparingLong(this::getLastModifiedMillis).reversed());
            for (int i = maxBackups; i < remaining.size(); i++) {
                Path oldFile = remaining.get(i);
                if (!oldFile.equals(latestBackup) && Files.deleteIfExists(oldFile)) {
                    deleted++;
                }
            }
        }

        return deleted;
    }

    private long getLastModifiedMillis(Path path) {
        try {
            return Files.getLastModifiedTime(path).toMillis();
        } catch (IOException e) {
            return 0L;
        }
    }

    public BackupStats getBackupStats() {
        Path dir = getBackupDirectory();
        if (!Files.exists(dir)) {
            return new BackupStats(0, 0L);
        }
        int count = 0;
        long totalBytes = 0L;
        try (Stream<Path> stream = Files.list(dir)) {
            List<Path> files = stream
                    .filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().startsWith("backup_") && p.getFileName().toString().endsWith(".zip"))
                    .toList();
            for (Path file : files) {
                count++;
                totalBytes += Files.size(file);
            }
        } catch (IOException ignored) {
        }
        return new BackupStats(count, totalBytes);
    }

    private void notifyAll(String miniMessageText) {
        Component component = MINI_MESSAGE.deserialize(miniMessageText);
        if (plugin.getConfig().getBoolean("log-to-console", true)) {
            Bukkit.getConsoleSender().sendMessage(component);
        }
        if (plugin.getConfig().getBoolean("broadcast-to-players", true)) {
            for (Player player : Bukkit.getOnlinePlayers()) {
                player.sendMessage(component);
            }
        }
    }

    private String getConfigMessage(String path, String fallback) {
        String msg = plugin.getConfig().getString(path);
        return (msg == null || msg.isBlank()) ? fallback : msg;
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    public static String formatBytes(long bytes) {
        if (bytes < 1024L) {
            return bytes + " B";
        }
        double kb = bytes / 1024.0;
        if (kb < 1024.0) {
            return String.format(Locale.ROOT, "%.1f KB", kb);
        }
        double mb = kb / 1024.0;
        if (mb < 1024.0) {
            return String.format(Locale.ROOT, "%.1f MB", mb);
        }
        double gb = mb / 1024.0;
        return String.format(Locale.ROOT, "%.2f GB", gb);
    }

    public record BackupStats(int count, long totalBytes) {
    }
}
