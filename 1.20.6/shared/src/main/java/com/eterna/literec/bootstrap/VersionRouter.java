package com.eterna.literec.bootstrap;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import net.fabricmc.loader.api.FabricLoader;

public final class VersionRouter {
    private static final Map<String, String> RELEASE_TO_EPOCH;

    private VersionRouter() {
    }

    public static String currentMcVersion() {
        try {
            return FabricLoader.getInstance()
                .getModContainer("minecraft")
                .map(c -> c.getMetadata().getVersion().getFriendlyString())
                .orElse("unknown");
        } catch (Throwable t) {
            return "unknown";
        }
    }

    public static String epochFor(String mcVersion) {
        if (mcVersion == null) {
            return null;
        }
        String v = mcVersion.trim();
        String exact = RELEASE_TO_EPOCH.get(v);
        if (exact != null) {
            return exact;
        }
        int cut = v.length();
        for (int i = 0; i < v.length(); i++) {
            char c = v.charAt(i);
            if (c == '-' || c == '+' || c == ' ') {
                cut = i;
                break;
            }
        }
        return RELEASE_TO_EPOCH.get(v.substring(0, cut));
    }

    public static String currentEpoch() {
        return epochFor(currentMcVersion());
    }

    static {
        HashMap<String, String> m = new HashMap<>();
        m.put("1.16.5", "mc1165");
        m.put("1.17", "mc1171");
        m.put("1.17.1", "mc1171");
        m.put("1.18", "mc1182");
        m.put("1.18.1", "mc1182");
        m.put("1.18.2", "mc1182");
        m.put("1.19", "mc1192");
        m.put("1.19.1", "mc1192");
        m.put("1.19.2", "mc1192");
        m.put("1.19.3", "mc1194");
        m.put("1.19.4", "mc1194");
        m.put("1.20", "mc1201");
        m.put("1.20.1", "mc1201");
        m.put("1.20.2", "mc1202");
        m.put("1.20.3", "mc1204");
        m.put("1.20.4", "mc1204");
        m.put("1.20.5", "mc1206");
        m.put("1.20.6", "mc1206");
        m.put("1.21", "mc1211");
        m.put("1.21.1", "mc1211");
        m.put("1.21.2", "mc1214");
        m.put("1.21.3", "mc1214");
        m.put("1.21.4", "mc1214");
        m.put("1.21.5", "mc1215");
        m.put("1.21.6", "mc1218");
        m.put("1.21.7", "mc1218");
        m.put("1.21.8", "mc1218");
        m.put("1.21.9", "mc12111");
        m.put("1.21.10", "mc12111");
        m.put("1.21.11", "mc12111");
        m.put("26.1", "mc2612");
        m.put("26.1.1", "mc2612");
        m.put("26.1.2", "mc2612");
        m.put("26.2", "mc262");
        m.put("26.3", "mc263");
        m.put("26.4", "mc2641");
        m.put("26.4.1", "mc2641");
        RELEASE_TO_EPOCH = Collections.unmodifiableMap(m);
    }
}
