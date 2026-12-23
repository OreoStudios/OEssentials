package fr.elias.oessentials.discord.internal.profile;

import java.util.ArrayList;
import java.util.List;

/**
 * One page of a player's Discord profile. OreoBot shows whatever sections it receives, so a new
 * module only needs a section here and no change in the bot.
 */
record ProfileSection(String id, String title, String emoji, List<Field> fields) {

    record Field(String name, String value, boolean inline) {}

    static Builder of(String id, String title, String emoji) {
        return new Builder(id, title, emoji);
    }

    static final class Builder {
        private final String id;
        private final String title;
        private final String emoji;
        private final List<Field> fields = new ArrayList<>();

        private Builder(String id, String title, String emoji) {
            this.id = id;
            this.title = title;
            this.emoji = emoji;
        }

        /** A short value; left out when there is none. */
        Builder add(String name, Object value) {
            String text = value == null ? "" : value.toString();
            if (!text.isBlank()) fields.add(new Field(name, text, true));
            return this;
        }

        Builder list(String name, List<String> lines) {
            fields.addAll(ProfileText.list(name, lines));
            return this;
        }

        ProfileSection build() {
            return new ProfileSection(id, title, emoji, List.copyOf(fields));
        }
    }
}
