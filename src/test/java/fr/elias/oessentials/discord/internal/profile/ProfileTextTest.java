package fr.elias.oessentials.discord.internal.profile;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ProfileTextTest {
    @Test void playerTextCannotFormatOrMention() {
        assertEquals("Elias", ProfileText.plain("§x§f§f§0§0§0§0&lElias"));
        assertEquals("\\@everyone \\*\\*x\\*\\* \\<\\@1\\>", ProfileText.plain("@everyone\n**x** <@1>"));
        assertEquals("", ProfileText.plain(null));
    }

    @Test void valuesReadLikeText() {
        assertEquals("Diamond Sword", ProfileText.readable("DIAMOND_SWORD"));
        assertEquals("2d 3h", ProfileText.duration(2 * 86400 + 3 * 3600 + 59));
        assertEquals("1h 5m", ProfileText.duration(3900));
        assertEquals("0s", ProfileText.duration(-4));
        assertEquals("<t:1700000000:R>", ProfileText.when(1_700_000_000_000L));
        assertEquals("", ProfileText.when(0));
        assertEquals("1,234.5", ProfileSections.number(1234.5));
    }

    @Test void longListsStayWithinDiscordsLimits() {
        var fields = ProfileText.list("Items", Collections.nCopies(500, "x".repeat(60)));
        assertEquals(4, fields.size());
        assertEquals("Items", fields.getFirst().name());
        int shown = 0;
        for (var field : fields) {
            assertTrue(field.value().length() <= 1024, "length " + field.value().length());
            shown += (int) field.value().lines().filter(line -> line.startsWith("x")).count();
        }
        assertTrue(fields.getLast().value().endsWith("… +" + (500 - shown)));
        assertEquals("—", ProfileText.list("Items", List.of()).getFirst().value());
    }

    @Test void answerIsAsciiAndComplete() {
        var section = ProfileSection.of("economy", "Économie", "💰").add("Solde", "1 €").add("empty", "").build();
        String json = ProfileJson.profile("id", "Elias", "lobby", true, List.of(section));
        assertTrue(json.chars().allMatch(c -> c < 0x7f), json);
        var root = JsonParser.parseString(json).getAsJsonObject();
        var read = root.getAsJsonArray("sections").get(0).getAsJsonObject();
        assertEquals("💰", read.get("emoji").getAsString());
        assertEquals("Économie", read.get("title").getAsString());
        assertEquals(1, read.getAsJsonArray("fields").size());
        assertEquals("1 €", read.getAsJsonArray("fields").get(0).getAsJsonObject().get("value").getAsString());
    }

    @Test
    void barStaysWithinItsTenSteps() {
        assertEquals("▱▱▱▱▱▱▱▱▱▱ 0%", ProfileText.bar(0, 10));
        assertEquals("▰▰▰▱▱▱▱▱▱▱ 39%", ProfileText.bar(39, 100));
        assertEquals("▰▰▰▰▰▰▰▰▰▰ 100%", ProfileText.bar(500, 100));
        assertEquals("", ProfileText.bar(1, 0));
    }
}
