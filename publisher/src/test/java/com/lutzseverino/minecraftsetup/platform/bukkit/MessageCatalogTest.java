package com.lutzseverino.minecraftsetup.platform.bukkit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.lutzseverino.minecraftsetup.application.LoginGateDecision;
import com.lutzseverino.minecraftsetup.config.SetupPublisherSettings.MessageSettings;
import com.lutzseverino.minecraftsetup.domain.ChallengeCode;
import com.lutzseverino.minecraftsetup.domain.GateOutcome;
import com.lutzseverino.minecraftsetup.infrastructure.messages.MessageCatalogReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Optional;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MessageCatalogTest {
  private static final String CATALOG =
      """
      {"defaultLocale":"es","locales":["es","ca","en"],
       "localeResolution":{"clientLocalePrefixes":{"es":"es","ca":"ca","val":"ca","en":"en"},"otherwise":"es"},
       "style":{"prefix":"Example","separator":"»","tones":{"brand":"#3fb8af","warning":"#f2c14e","error":"#ef6f6c"}},
       "messages":{
        "setup.required":{"tone":"warning","surface":"kick","es":"ES {url} {code}","ca":"CA {url} {code}","en":"<red>EN {url} {code}"},
        "setup.outdated":{"tone":"warning","es":"ES {code}","ca":"CA {code}","en":"EN {code}"},
        "setup.unavailable":{"tone":"error","es":"ES","ca":"CA","en":"EN"},
        "other.key":{"tone":"ignored","en":"{another}"}
       }}
      """;
  private static final String URL = "https://example.org/download?a=$1";
  private static final ChallengeCode CODE = new ChallengeCode("0123456789ABCDEF");

  @Test
  void defaultsAndExamplePutTheExpiringCodeBeforeTheNextStep() throws Exception {
    var config = new YamlConfiguration();
    config.load(Path.of("src/main/resources/config.yml").toFile());
    var defaults = (MessageSettings) BukkitSettingsReader.messages(config, Path.of("."));
    var bundled = LoginMessageRenderer.miniMessage(defaults);
    var example =
        LoginMessageRenderer.catalog(
            MessageCatalogReader.read(Path.of("integration/catalog.json"), URL));
    var required = LoginGateDecision.denied(GateOutcome.DENY_SETUP_REQUIRED, Optional.of(CODE));
    var outdated = LoginGateDecision.denied(GateOutcome.DENY_SETUP_OUTDATED, Optional.of(CODE));
    var plain = PlainTextComponentSerializer.plainText();
    String first =
        "Open Minecraft Setup Manager, choose this server, and enter code 0123-4567-89AB-CDEF.\n"
            + "The code expires soon.\n";
    String download = "Need the app? Download it from ";
    String update = "Close Minecraft and update your setup.";
    assertEquals(
        first + download + "https://github.com/lutzseverino/minecraft-setup/releases",
        plain.serialize(bundled.render(required, Locale.UK)));
    assertEquals(first + update, plain.serialize(bundled.render(outdated, Locale.UK)));
    assertEquals(
        "Example\n" + first + download + URL, plain.serialize(example.render(required, Locale.UK)));
    assertEquals(
        "Example\n" + first + update, plain.serialize(example.render(outdated, Locale.UK)));
  }

  @Test
  void rendersPlainLocalizedKicksAndChat(@TempDir Path dir) throws Exception {
    var renderer =
        LoginMessageRenderer.catalog(
            MessageCatalogReader.read(
                Files.writeString(dir.resolve("messages.json"), CATALOG), URL));
    var kick = LoginGateDecision.denied(GateOutcome.DENY_SETUP_REQUIRED, Optional.of(CODE));
    assertEquals(
        Component.text("Example", TextColor.color(0x3fb8af))
            .append(Component.newline())
            .append(
                Component.text(
                    "<red>EN " + URL + " 0123-4567-89AB-CDEF", TextColor.color(0xf2c14e))),
        renderer.render(kick, Locale.UK));
    var chat = LoginGateDecision.advisory(GateOutcome.ALLOW_ADVISORY_OUTDATED, CODE);
    for (String lang : new String[] {"es-MX", "ca-ES", "val-ES", "fr-FR"}) {
      String expected = lang.startsWith("ca") || lang.startsWith("val") ? "CA" : "ES";
      assertEquals(
          "Example » " + expected + " 0123-4567-89AB-CDEF",
          PlainTextComponentSerializer.plainText()
              .serialize(renderer.render(chat, Locale.forLanguageTag(lang))));
    }
    var failure = LoginGateDecision.denied(GateOutcome.DENY_FAILURE, Optional.empty());
    assertEquals(
        "Example\nES",
        PlainTextComponentSerializer.plainText().serialize(renderer.render(failure, Locale.JAPAN)));
  }

  @Test
  void validatesAllTranslationsAndStyleAtLoad(@TempDir Path dir) throws Exception {
    Path path = dir.resolve("catalog.json");
    for (String bad :
        new String[] {
          "setup.required",
          "setup.outdated",
          "setup.unavailable",
          "{url}",
          "{code}",
          "warning",
          "CA",
          "#ef6f6c"
        }) {
      String invalid =
          switch (bad) {
            case "warning" -> CATALOG.replace(":\"warning\"", ":\"missing\"");
            case "CA" -> CATALOG.replace("\"ca\":\"CA\",", "");
            default -> CATALOG.replace(bad, "");
          };
      Files.writeString(path, invalid);
      assertThrows(IllegalArgumentException.class, () -> MessageCatalogReader.read(path, URL), bad);
    }
    Files.writeString(path, CATALOG.replace("ES {code}", "ES {code} {other}"));
    assertThrows(IllegalArgumentException.class, () -> MessageCatalogReader.read(path, URL));
    Files.writeString(path, CATALOG);
    assertThrows(
        IllegalArgumentException.class,
        () -> MessageCatalogReader.read(path, "http://example.org"));
  }
}
