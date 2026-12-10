package fi.alavesa.scp049.ai;

import fi.alavesa.scp049.config.Settings;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CommandParserTest {

    static Settings s;

    @BeforeAll
    static void settings() {
        s = Settings.read(YamlConfiguration.loadConfiguration(new InputStreamReader(CommandParserTest.class.getResourceAsStream("/config.yml"), StandardCharsets.UTF_8)));
    }

    @Test
    void acceptsTheWholeLanguage() {
        var r = CommandParser.parse("""
            ```
            /049 movement walk_forward 3.5
            049 movement WALK_BACKWARDS 2
            /049 movement walk_left 1
            /049 movement walk_right 1
            /049 movement rotate -45
            /049 movement jump
            /049 speed 0.5
            /049 say Ah, there you are.
            """, s);
        assertEquals(6, r.accepted().size(), "capped at ai.max-commands-per-response");
        assertEquals(new Command.Walk("walk_forward", 0, 3.5), r.accepted().get(0));
        assertEquals(new Command.Walk("walk_backwards", 180, 2), r.accepted().get(1));
        assertEquals(new Command.Walk("walk_left", -90, 1), r.accepted().get(2));
        assertEquals(new Command.Walk("walk_right", 90, 1), r.accepted().get(3));
        assertEquals(new Command.Rotate(-45), r.accepted().get(4));
        assertInstanceOf(Command.Jump.class, r.accepted().get(5));
        assertEquals(2, r.rejected().size());
        assertTrue(r.rejected().get(0).contains("over ai.max-commands-per-response"));
    }

    @Test
    void clampsNumbers() {
        assertEquals(16, ((Command.Walk) CommandParser.parseLine("/049 movement walk_forward 999", s, 0.85)).blocks());
        assertEquals(0.1, ((Command.Walk) CommandParser.parseLine("/049 movement walk_forward 0", s, 0.85)).blocks());
        assertEquals(360, ((Command.Rotate) CommandParser.parseLine("/049 movement rotate 9000", s, 0.85)).degrees());
        assertEquals(0.85, ((Command.Speed) CommandParser.parseLine("/049 speed 1.0", s, 0.85)).value());
        assertEquals(1.0, ((Command.Speed) CommandParser.parseLine("/049 speed 1.0", s, 1.0)).value());
        assertEquals(0.1, ((Command.Speed) CommandParser.parseLine("speed -3", s, 0.85)).value());
    }

    @Test
    void rejectsEverythingElse() {
        for (String bad : new String[] {
            "/op Notch", "/049 attack Notch", "/049 reload", "/049 spawn", "/049 movement fly 3", "/049 movement walk_forward abc",
            "say", "/049 sound scream", "/kill @e", "stop now", "I will walk forward", "/049 movement walk_forward 3; /op me",
            "/049 movement walk_forward 1e9", "/049 movement walk_forward NaN"}) {
            assertThrows(IllegalArgumentException.class, () -> CommandParser.parseLine(bad, s, 0.85), bad);
        }
    }

    @Test
    void sayIsCleanedAndLimited() {
        assertEquals("Hello, patient.", ((Command.Say) CommandParser.parseLine("/049 say \"Hello,   patient.\"", s, 0.85)).text());
        assertThrows(IllegalArgumentException.class, () -> CommandParser.parseLine("/049 say " + "a".repeat(s.maxSayLength + 1), s, 0.85));
        // a say line can carry anything printable, but it is only ever shown, never executed
        assertEquals("/op me", ((Command.Say) CommandParser.parseLine("/049 say /op me", s, 0.85)).text());
    }

    @Test
    void otherTextIsRejectedNotIgnoredSilently() {
        var r = CommandParser.parse("Certainly!\n/049 stop\n/049 sound lost\nHope that helps", s);
        assertEquals(2, r.accepted().size());
        assertEquals(2, r.rejected().size());
    }
}
