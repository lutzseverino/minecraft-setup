package com.lutzseverino.minecraftadmission;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.lutzseverino.minecraftadmission.domain.Code;
import com.lutzseverino.minecraftadmission.domain.Records.Person;
import com.lutzseverino.minecraftadmission.infrastructure.MessageCatalogReader;
import com.lutzseverino.minecraftadmission.platform.bukkit.Messages;
import java.nio.file.*;
import java.util.*;
import net.kyori.adventure.text.*;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MessagesTest {
  Path file = Path.of("src/main/resources/messages.json");

  @Test
  void catalogValidatesEveryLocaleAndEveryPlaceholder(@TempDir Path dir) throws Exception {
    var source = Files.readString(file);
    for (var invalid :
        List.of(
            source.replace("invite.required", "missing"),
            source.replace("{player} has no invitation", "You have no invitation"),
            source.replace("{code}", ""),
            source.replace("{player}", "{other}"),
            source.replace("\"en\"\n  ]", "\"en\", \"fr\"\n  ]"))) {
      var path = Files.writeString(dir.resolve("messages.json"), invalid);
      assertThrows(IllegalArgumentException.class, () -> MessageCatalogReader.read(path));
    }
  }

  @Test
  void plainValuesAndClipboardAreSeparate() throws Exception {
    var messages = new Messages(MessageCatalogReader.read(file));
    var secret = Code.generate();
    var component = messages.code(Locale.ENGLISH, Person.offline("Alex"), secret, false);
    assertEquals(ClickEvent.copyToClipboard(secret.display()), component.clickEvent());
    assertFalse(component.clickEvent(null).toString().contains(secret.display()));
    assertNull(component.hoverEvent());
    assertTrue(
        messages
            .code(null, Person.offline("Alex"), secret, true)
            .toString()
            .contains(secret.display()));
    var chat =
        messages.render(
            "invite.issued", Locale.ENGLISH, Map.of("player", "<red>{expires}$1", "expires", 0L));
    assertTrue(chat.toString().contains("<red>{expires}$1"));
    assertFalse(
        messages
            .render("invite.code-label", Locale.ENGLISH, Map.of())
            .toString()
            .contains("Server"));
  }

  @Test
  void dialogKeepsTheBlankLineBeforeSetupManager() {
    var prompt =
        new Messages(MessageCatalogReader.bundled())
            .render("invite.code-prompt", Locale.ENGLISH, Map.of());
    assertEquals(
        """
        Enter the code you got from the person who invited you. Don't show it on stream.

        Haven't used Setup Manager yet? Start there: it asks for this same code.\
        """,
        PlainTextComponentSerializer.plainText().serialize(prompt));
  }

  @Test
  void longestPrefixFallbackAndLoginDefaultAreIndependent(@TempDir Path dir) throws Exception {
    var mapper = new ObjectMapper();
    var root = mapper.readTree(file.toFile());
    ((com.fasterxml.jackson.databind.node.ArrayNode) root.get("locales")).add("es");
    var resolution = (ObjectNode) root.get("localeResolution");
    resolution.put("otherwise", "es");
    ((ObjectNode) resolution.get("clientLocalePrefixes")).put("en-US", "es");
    var entries = (ObjectNode) root.get("messages");
    for (var entry : entries) ((ObjectNode) entry).put("es", "ES " + entry.get("en").asText());
    entries.put("other.plugin", "ignored");
    var path = dir.resolve("shared.json");
    mapper.writeValue(path.toFile(), root);
    var catalog = MessageCatalogReader.read(path);
    assertEquals("en", catalog.locale(null));
    assertEquals("es", catalog.locale(Locale.US));
    assertEquals("en", catalog.locale(Locale.UK));
    assertEquals("es", catalog.locale(Locale.JAPAN));
    ((ObjectNode) entries.get("invite.issued")).put("es", "{player}");
    mapper.writeValue(path.toFile(), root);
    assertThrows(IllegalArgumentException.class, () -> MessageCatalogReader.read(path));
  }
}
