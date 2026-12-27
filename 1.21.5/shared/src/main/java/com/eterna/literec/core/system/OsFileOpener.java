package com.eterna.literec.core.system;

import java.awt.Desktop;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

public final class OsFileOpener {
    private OsFileOpener() {
    }

    public static void openFile(Path file) {
        if (file == null || !Files.exists(file)) {
            return;
        }
        Thread t = new Thread(() -> {
            Path abs = file.toAbsolutePath().normalize();
            String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
            try {
                if (os.contains("win")) {
                    new ProcessBuilder("rundll32.exe", "url.dll,FileProtocolHandler", abs.toString()).start();
                } else if (os.contains("mac")) {
                    new ProcessBuilder("open", abs.toString()).start();
                } else {
                    new ProcessBuilder("xdg-open", abs.toString()).start();
                }
            } catch (IOException e) {
                try {
                    if (Desktop.isDesktopSupported()) {
                        Desktop.getDesktop().open(abs.toFile());
                    }
                } catch (IOException ignored) {
                }
            }
        }, "LiteRec-OpenFile");
        t.setDaemon(true);
        t.start();
    }

    public static void openFolderAndSelect(Path target) {
        if (target == null) {
            return;
        }
        Thread t = new Thread(() -> {
            Path abs = target.toAbsolutePath().normalize();
            String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
            try {
                if (Files.isDirectory(abs) || !Files.exists(abs)) {
                    Path dir = Files.isDirectory(abs) ? abs : abs.getParent();
                    if (dir != null) {
                        openDirectoryOnly(dir, os);
                    }
                    return;
                }
                if (os.contains("win")) {
                    new ProcessBuilder("explorer.exe", "/select," + abs).start();
                } else if (os.contains("mac")) {
                    new ProcessBuilder("open", "-R", abs.toString()).start();
                } else {
                    Path parent = abs.getParent();
                    if (parent != null) {
                        openDirectoryOnly(parent, os);
                    }
                }
            } catch (IOException ignored) {
            }
        }, "LiteRec-OpenFolder");
        t.setDaemon(true);
        t.start();
    }

    private static void openDirectoryOnly(Path dir, String os) throws IOException {
        Files.createDirectories(dir);
        if (os.contains("win")) {
            new ProcessBuilder("explorer.exe", dir.toString()).start();
        } else if (os.contains("mac")) {
            new ProcessBuilder("open", dir.toString()).start();
        } else {
            new ProcessBuilder("xdg-open", dir.toString()).start();
        }
    }
}
