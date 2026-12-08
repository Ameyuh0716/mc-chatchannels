package com.ameyuh.chatchannels;

import net.minecraft.client.resources.I18n;

public enum Channel {
    ALL("chatchannels.tab.all", "All"),
    PLAYER("chatchannels.tab.player", "Player"),
    SYSTEM("chatchannels.tab.system", "System");

    private final String langKey;
    private final String fallback;

    Channel(String langKey, String fallback) {
        this.langKey = langKey;
        this.fallback = fallback;
    }

    public String label() {
        String text = I18n.format(langKey);
        if (text == null || text.isEmpty() || text.equals(langKey)) {
            return fallback;
        }
        return text;
    }

    public Channel next() {
        Channel[] all = values();
        return all[(ordinal() + 1) % all.length];
    }

    public static Channel byName(String name) {
        if (name != null) {
            String key = name.trim().toUpperCase();
            for (Channel channel : values()) {
                if (channel.name().equals(key)) {
                    return channel;
                }
            }
        }
        return ALL;
    }
}
