package com.lutzseverino.minecraftadmission.infrastructure;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lutzseverino.minecraftadmission.config.MessageCatalog;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

public final class MessageCatalogReader {
  private MessageCatalogReader() {}

  public static MessageCatalog read(Path path) throws IOException {
    var mapper = new ObjectMapper().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    return read(mapper.readTree(path.toFile()), bundledRoot());
  }

  public static MessageCatalog bundled() {
    var root = bundledRoot();
    return read(root, root);
  }

  private static JsonNode bundledRoot() {
    try (var input = MessageCatalogReader.class.getResourceAsStream("/messages.json")) {
      return new ObjectMapper().readTree(input);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private static MessageCatalog read(JsonNode root, JsonNode bundled) {
    // The bundled English catalog defines the required keys, surfaces and arguments.
    var required = bundled.required("messages");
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
    for (var keys = required.fieldNames(); keys.hasNext(); ) {
      String key = keys.next();
      var specification = required.get(key);
      var expected = placeholders(text(specification, "en"), key);
      var message = root.path("messages").path(key);
      if (!message.isObject()) throw invalid(key);
      int tone = color(tones, text(message, "tone"));
      var translations = new HashMap<String, String>();
      for (String locale : locales) {
        String template = message.path(locale).textValue();
        if (template == null || template.isBlank()) throw invalid(key + "." + locale);
        if (!expected.equals(placeholders(template, key)))
          throw invalid(key + "." + locale + " placeholders");
        translations.put(locale, template);
      }
      messages.put(
          key, new MessageCatalog.Message(text(specification, "surface"), tone, translations));
    }
    return new MessageCatalog(
        text(style, "prefix"),
        text(style, "separator"),
        color(tones, "brand"),
        prefixes,
        otherwise,
        messages,
        text(root, "defaultLocale"));
  }

  private static Set<String> placeholders(String text, String key) {
    var names = new HashSet<String>();
    var matcher = MessageCatalog.ARGUMENT.matcher(text);
    while (matcher.find()) names.add(matcher.group(1));
    var rest = matcher.replaceAll("");
    if (rest.contains("{") || rest.contains("}")) throw invalid(key);
    return names;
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
