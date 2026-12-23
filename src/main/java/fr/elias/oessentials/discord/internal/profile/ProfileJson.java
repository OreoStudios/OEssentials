package fr.elias.oessentials.discord.internal.profile;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.List;

/** The answers to OreoBot. */
final class ProfileJson {
    private ProfileJson() {}

    static String profile(String uuid, String name, String server, boolean online, List<ProfileSection> sections) {
        var root = new JsonObject();
        root.addProperty("uuid", uuid);
        root.addProperty("name", name);
        root.addProperty("server", server);
        root.addProperty("online", online);
        var list = new JsonArray();
        for (var section : sections) {
            var entry = new JsonObject();
            entry.addProperty("id", section.id());
            entry.addProperty("title", section.title());
            entry.addProperty("emoji", section.emoji());
            var fields = new JsonArray();
            for (var field : section.fields()) {
                var item = new JsonObject();
                item.addProperty("name", field.name());
                item.addProperty("value", field.value());
                item.addProperty("inline", field.inline());
                fields.add(item);
            }
            entry.add("fields", fields);
            list.add(entry);
        }
        root.add("sections", list);
        return ascii(root);
    }

    /** RCON cuts long answers into packets, also inside a letter; plain ASCII always survives that. */
    static String ascii(JsonElement json) {
        String text = json.toString();
        var out = new StringBuilder(text.length() + 32);
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c < 0x7f) out.append(c);
            else out.append(String.format("\\u%04x", (int) c));
        }
        return out.toString();
    }
}
