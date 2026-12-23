package fr.elias.oessentials.discord.internal.profile;

import fr.elias.oessentials.shared.Lang;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Text helpers for what OreoBot shows in Discord: plain, escaped and within Discord's limits. */
final class ProfileText {
    /** Discord allows 1024 characters in an embed field. */
    static final int FIELD_LIMIT = 1000;
    private static final int MAX_FIELDS = 4;

    private ProfileText() {}

    /** A translated label; server owners change it in the language file under {@code discord-profile}. */
    static String label(String key, String fallback) {
        return Lang.get("discord-profile." + key, fallback);
    }

    /** Player-made text: no colours, and nothing that Discord would format. */
    static String plain(String text) {
        if (text == null) return "";
        String clean = text.replaceAll("(?i)[&§](#[0-9a-f]{6}|[0-9a-fk-orx])", "").replaceAll("\\s+", " ").trim();
        return clean.replaceAll("([\\\\*_~`|>\\[\\]<@#])", "\\\\$1");
    }

    /** DIAMOND_SWORD becomes Diamond Sword. */
    static String readable(String constant) {
        var out = new StringBuilder();
        for (String word : constant.toLowerCase(Locale.ROOT).split("[_ ]+")) {
            if (word.isEmpty()) continue;
            if (!out.isEmpty()) out.append(' ');
            out.append(Character.toUpperCase(word.charAt(0))).append(word.substring(1));
        }
        return out.toString();
    }

    /** A moment that Discord shows in the reader's own time zone; "" for none. */
    static String when(long epochMillis) {
        return epochMillis <= 0 ? "" : "<t:" + epochMillis / 1000 + ":R>";
    }

    static String duration(long seconds) {
        long days = seconds / 86400, hours = seconds % 86400 / 3600, minutes = seconds % 3600 / 60;
        if (days > 0) return days + "d " + hours + "h";
        if (hours > 0) return hours + "h " + minutes + "m";
        return minutes > 0 ? minutes + "m" : Math.max(0, seconds) + "s";
    }

    /** ▰▰▰▱▱▱▱▱▱▱ 30% */
    static String bar(long done, long needed) {
        if (needed <= 0) return "";
        long percent = Math.clamp(done * 100 / needed, 0, 100);
        int filled = (int) (percent / 10);
        return "▰".repeat(filled) + "▱".repeat(10 - filled) + " " + percent + "%";
    }

    /** One field, or several when the lines do not fit in one. Says how many lines were left out. */
    static List<ProfileSection.Field> list(String name, List<String> lines) {
        var fields = new ArrayList<ProfileSection.Field>();
        var value = new StringBuilder();
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            if (line.length() > FIELD_LIMIT / 2) line = line.substring(0, FIELD_LIMIT / 2) + "…";
            if (value.length() + line.length() + 1 > FIELD_LIMIT - 20) {
                if (fields.size() == MAX_FIELDS - 1) {
                    value.append("\n… +").append(lines.size() - i);
                    break;
                }
                fields.add(new ProfileSection.Field(fields.isEmpty() ? name : "\u200b", value.toString(), false));
                value.setLength(0);
            }
            if (!value.isEmpty()) value.append('\n');
            value.append(line);
        }
        if (value.isEmpty()) value.append('—');
        fields.add(new ProfileSection.Field(fields.isEmpty() ? name : "\u200b", value.toString(), false));
        return fields;
    }
}
