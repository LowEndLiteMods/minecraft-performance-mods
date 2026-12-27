package com.eterna.literec.bootstrap;

import com.eterna.literec.bootstrap.VersionRouter;
import net.fabricmc.api.ClientModInitializer;

public final class LiteRecBootstrap implements ClientModInitializer {
    private static final Object[] LOG_TARGET = resolveLogTarget();

    @Override
    public void onInitializeClient() {
        String mc = VersionRouter.currentMcVersion();
        String epoch = VersionRouter.epochFor(mc);
        if (epoch == null) {
            logError("[LiteRec] Unsupported Minecraft version: " + mc, null);
            return;
        }
        try {
            Class<?> entry = Class.forName("com.eterna.literec." + epoch + ".LiteRecEntrypoint");
            entry.getMethod("init").invoke(null);
            logInfo("[LiteRec] Booted variant " + epoch + " for Minecraft " + mc);
        } catch (Throwable t) {
            logError("[LiteRec] Failed to boot variant " + epoch + " for Minecraft " + mc, t);
        }
    }

    private static Object[] resolveLogTarget() {
        String[] apiNames = {"org.slf4j.Logger", "org.apache.logging.log4j.Logger"};
        String[] factoryNames = {"org.slf4j.LoggerFactory", "org.apache.logging.log4j.LogManager"};
        for (int i = 0; i < apiNames.length; i++) {
            try {
                Class<?> api = Class.forName(apiNames[i]);
                Class<?> factory = Class.forName(factoryNames[i]);
                Object logger = factory.getMethod("getLogger", String.class).invoke(null, "LiteRec");
                return new Object[]{logger, api};
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    private static void logInfo(String message) {
        Object[] target = LOG_TARGET;
        if (target != null) {
            try {
                Class<?> api = (Class<?>) target[1];
                api.getMethod("info", String.class).invoke(target[0], message);
                return;
            } catch (Throwable ignored) {
            }
        }
        System.out.println(message);
    }

    private static void logError(String message, Throwable error) {
        Object[] target = LOG_TARGET;
        if (target != null) {
            try {
                Class<?> api = (Class<?>) target[1];
                if (error != null) {
                    api.getMethod("error", String.class, Throwable.class).invoke(target[0], message, error);
                } else {
                    api.getMethod("error", String.class).invoke(target[0], message);
                }
                return;
            } catch (Throwable ignored) {
            }
        }
        System.err.println(message);
        if (error != null) {
            error.printStackTrace();
        }
    }
}
