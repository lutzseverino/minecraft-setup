package com.lutzseverino.minecraftsetup.infrastructure.messages;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lutzseverino.minecraftsetup.config.MessageCatalog;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;

public final class MessageCatalogReader {
  private MessageCatalogReader() {}

  public static MessageCatalog read(Path path, String url) throws IOException {
    validateUrl(url);
    var root =
        new ObjectMapper()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .readTree(path.toFile());
    var locales = new HashSet<String>();
    if (!root.path("locales").isArray()) throw invalid("locales");
    for (JsonNode locale : root.path("locales")) {
      if (!locale.isTextual() || locale.asText().isBlank() || !locales.add(locale.asText()))
        throw invalid("locales");
    }
    if (!locales.contains(text(root, "defaultLocale"))) throw invalid("defaultLocale");
    var resolution = root.path("localeResolution");
    String otherwise = text(resolution, "otherwise");
    if (!locales.contains(otherwise)) throw invalid("localeResolution.otherwise");
    var prefixes = new HashMap<String, String>();
    var mappings = resolution.path("clientLocalePrefixes");
    if (!mappings.isObject()) throw invalid("clientLocalePrefixes");
    mappings
        .fields()
        .forEachRemaining(
            entry -> {
              var key = entry.getKey().toLowerCase(Locale.ROOT).replace('-', '_');
              String value = entry.getValue().textValue();
              if (key.isBlank() || !locales.contains(value) || prefixes.put(key, value) != null)
                throw invalid("clientLocalePrefixes");
            });

    var style = root.path("style");
    var tones = style.path("tones");
    var messages = new HashMap<String, MessageCatalog.Message>();
    for (String key : List.of("setup.required", "setup.outdated", "setup.unavailable")) {
      var message = root.path("messages").path(key);
      if (!message.isObject()) throw invalid(key);
      int tone = color(tones, text(message, "tone"));
      var translations = new HashMap<String, String>();
      for (String locale : locales) {
        String template = message.path(locale).textValue();
        if (template == null || template.isBlank()) throw invalid(key + "." + locale);
        if (key.equals("setup.required") && !template.contains("{url}"))
          throw invalid(key + "." + locale + " requires {url}");
        if (!key.equals("setup.unavailable") && !template.contains("{code}"))
          throw invalid(key + "." + locale + " requires {code}");
        String rest = template.replace("{url}", "");
        if (!key.equals("setup.unavailable")) rest = rest.replace("{code}", "");
        if (rest.contains("{") || rest.contains("}"))
          throw invalid(key + "." + locale + " has an unknown placeholder");
        translations.put(locale, template);
      }
      messages.put(key, new MessageCatalog.Message(tone, translations));
    }
    return new MessageCatalog(
        text(style, "prefix"),
        text(style, "separator"),
        color(tones, "brand"),
        prefixes,
        otherwise,
        messages,
        url);
  }

  private static void validateUrl(String value) {
    String error = "messages.setup-manager-url must be an HTTPS URL";
    URI url;
    try {
      url = URI.create(value);
    } catch (IllegalArgumentException ex) {
      throw new IllegalArgumentException(error, ex);
    }
    if (!"https".equalsIgnoreCase(url.getScheme())
        || url.getHost() == null
        || url.getUserInfo() != null
        || url.getPort() > 65535) throw new IllegalArgumentException(error);
  }

  private static int color(JsonNode tones, String name) {
    String hex = tones.path(name).textValue();
    if (hex == null || !hex.matches("#[0-9a-fA-F]{6}")) throw invalid("style.tones." + name);
    return Integer.parseInt(hex.substring(1), 16);
  }

  private static String text(JsonNode node, String key) {
    String value = node.path(key).textValue();
    if (value == null || value.isBlank()) throw invalid(key);
    return value;
  }

  private static IllegalArgumentException invalid(String detail) {
    return new IllegalArgumentException("Invalid messages.catalog: " + detail);
  }
}
