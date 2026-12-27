package com.eterna.literec.core.ffmpeg;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.Comparator;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

public class FFmpegDownloader {
    private static final String WIN_FFMPEG_PRIMARY = "https://www.gyan.dev/ffmpeg/builds/ffmpeg-release-essentials.zip";
    private static final String WIN_FFMPEG_FALLBACK = "https://github.com/BtbN/FFmpeg-Builds/releases/download/latest/ffmpeg-master-latest-win64-gpl.zip";
    private static final String MAC_FFMPEG_ZIP = "https://evermeet.cx/ffmpeg/getrelease/zip";
    private static final String LINUX_FFMPEG_URL = "https://github.com/BtbN/FFmpeg-Builds/releases/download/latest/ffmpeg-master-latest-linux64-gpl.tar.xz";

    private final Path binDir;
    private volatile Status status = Status.UNKNOWN;
    private volatile String lastError = "";
    private volatile Path resolvedBinary;
    private final AtomicInteger progressPercent = new AtomicInteger(0);
    private final AtomicBoolean inProgress = new AtomicBoolean(false);

    public FFmpegDownloader(Path configDir) {
        this.binDir = configDir.resolve("literec").resolve("bin");
    }

    public Status getStatus() {
        return this.status;
    }

    public int getProgressPercent() {
        return this.progressPercent.get();
    }

    public String getLastError() {
        return this.lastError;
    }

    public Path getResolvedBinary() {
        return this.resolvedBinary;
    }

    public Path getExpectedLocalBinary() {
        String exe = isWindows() ? "ffmpeg.exe" : "ffmpeg";
        return this.binDir.resolve(exe);
    }

    public boolean ensureAvailableAsync(String customPath, boolean allowDownload) {
        Path existing = findExistingBinary(customPath);
        if (existing != null) {
            this.resolvedBinary = existing;
            this.status = Status.READY;
            this.progressPercent.set(100);
            return true;
        }
        if (!allowDownload) {
            this.status = Status.FAILED;
            this.lastError = "FFmpeg not found and auto-download is disabled.";
            return false;
        }
        if (this.inProgress.compareAndSet(false, true)) {
            this.status = Status.DOWNLOADING;
            this.progressPercent.set(0);
            Thread t = new Thread(this::downloadTask, "LiteRec-FFmpeg-Downloader");
            t.setDaemon(true);
            t.start();
        }
        return false;
    }

    public Path findExistingBinary(String customPath) {
        if (customPath != null && !customPath.trim().isEmpty()) {
            Path custom = Paths.get(customPath.trim());
            if (Files.isRegularFile(custom)) {
                return custom;
            }
        }
        Path local = getExpectedLocalBinary();
        if (Files.isRegularFile(local) && local.toFile().length() > 1048576L) {
            return local;
        }
        String pathEnv = System.getenv("PATH");
        if (pathEnv != null) {
            String exe = isWindows() ? "ffmpeg.exe" : "ffmpeg";
            for (String dir : pathEnv.split(File.pathSeparator)) {
                if (dir == null || dir.trim().isEmpty()) {
                    continue;
                }
                Path candidate = Paths.get(dir, exe);
                if (Files.isRegularFile(candidate)) {
                    return candidate;
                }
            }
        }
        return null;
    }

    private void downloadTask() {
        try {
            Files.createDirectories(this.binDir);
            Path targetBin = getExpectedLocalBinary();
            if (isWindows()) {
                Path archive = this.binDir.resolve("ffmpeg-win.zip");
                try {
                    downloadFile(WIN_FFMPEG_PRIMARY, archive, 0);
                } catch (IOException primaryErr) {
                    Files.deleteIfExists(archive);
                    downloadFile(WIN_FFMPEG_FALLBACK, archive, 0);
                }
                extractBinaryFromZip(archive, "ffmpeg.exe", targetBin);
                Files.deleteIfExists(archive);
            } else if (isMac()) {
                Path archive = this.binDir.resolve("ffmpeg-mac.zip");
                downloadFile(MAC_FFMPEG_ZIP, archive, 0);
                extractBinaryFromZip(archive, "ffmpeg", targetBin);
                Files.deleteIfExists(archive);
                makeExecutable(targetBin);
            } else {
                Path archive = this.binDir.resolve("ffmpeg-linux.tar.xz");
                downloadFile(LINUX_FFMPEG_URL, archive, 0);
                extractFromLinuxTarXz(archive, targetBin);
                Files.deleteIfExists(archive);
                makeExecutable(targetBin);
            }
            if (Files.isRegularFile(targetBin) && targetBin.toFile().length() > 1048576L) {
                this.resolvedBinary = targetBin;
                this.status = Status.READY;
                this.progressPercent.set(100);
                this.lastError = "";
            } else {
                this.status = Status.FAILED;
                this.lastError = "FFmpeg binary invalid after extraction.";
            }
        } catch (Exception e) {
            this.status = Status.FAILED;
            this.lastError = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        } finally {
            this.inProgress.set(false);
        }
    }

    private void downloadFile(String urlString, Path dest, int depth) throws IOException {
        if (depth > 6) {
            throw new IOException("Too many redirects downloading FFmpeg");
        }
        HttpURLConnection conn = (HttpURLConnection) new URL(urlString).openConnection();
        conn.setInstanceFollowRedirects(false);
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(30000);
        conn.setRequestProperty("User-Agent", "LiteRec-v2/1.20.1 (Fabric Mod)");
        int code = conn.getResponseCode();
        if (code >= 300 && code < 400) {
            String next = conn.getHeaderField("Location");
            conn.disconnect();
            if (next != null && !next.trim().isEmpty()) {
                downloadFile(next, dest, depth + 1);
                return;
            }
        }
        if (code != 200) {
            conn.disconnect();
            throw new IOException("HTTP " + code + " downloading FFmpeg");
        }
        long total = conn.getContentLengthLong();
        long readTotal = 0L;
        byte[] buf = new byte[65536];
        try (BufferedInputStream in = new BufferedInputStream(conn.getInputStream());
             OutputStream out = Files.newOutputStream(dest)) {
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
                readTotal += n;
                if (total > 0L) {
                    this.progressPercent.set((int) Math.min(99L, readTotal * 100L / total));
                }
            }
        } finally {
            conn.disconnect();
        }
    }

    private void extractBinaryFromZip(Path zipFile, String binaryFileName, Path targetBin) throws IOException {
        try (ZipInputStream zis = new ZipInputStream(new BufferedInputStream(Files.newInputStream(zipFile)))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                if (entry.isDirectory()) {
                    continue;
                }
                String name = entry.getName().replace('\\', '/');
                if (!name.endsWith("/" + binaryFileName) && !name.equals(binaryFileName)) {
                    continue;
                }
                Files.copy(zis, targetBin, StandardCopyOption.REPLACE_EXISTING);
                return;
            }
        }
        throw new IOException("Could not find " + binaryFileName + " inside downloaded archive.");
    }

    private void extractFromLinuxTarXz(Path archive, Path targetBin) throws IOException, InterruptedException {
        Path extractTemp = this.binDir.resolve("tmp_extract");
        Files.createDirectories(extractTemp);
        Process p = new ProcessBuilder("tar", "-xf", archive.toString(), "-C", extractTemp.toString())
            .redirectErrorStream(true)
            .start();
        int exit = p.waitFor();
        if (exit != 0) {
            throw new IOException("tar exited with code " + exit);
        }
        try (Stream<Path> stream = Files.walk(extractTemp)) {
            Path found = stream
                .filter(Files::isRegularFile)
                .filter(path -> path.getFileName().toString().equals("ffmpeg"))
                .findFirst()
                .orElseThrow(() -> new IOException("ffmpeg binary not found in tar.xz"));
            Files.move(found, targetBin, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            deleteRecursive(extractTemp);
        }
    }

    private void deleteRecursive(Path dir) {
        try (Stream<Path> walk = Files.walk(dir)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {
                }
            });
        } catch (IOException ignored) {
        }
    }

    private void makeExecutable(Path file) {
        file.toFile().setExecutable(true, false);
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    }

    private static boolean isMac() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("mac");
    }

    public enum Status {
        UNKNOWN,
        DOWNLOADING,
        READY,
        FAILED
    }
}
