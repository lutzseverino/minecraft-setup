package com.lutzseverino.minecraftadmission.platform.bukkit;

import com.lutzseverino.minecraftadmission.config.MessageCatalog;
import com.lutzseverino.minecraftadmission.domain.Code;
import com.lutzseverino.minecraftadmission.domain.Records.Person;
import java.time.*;
import java.time.format.*;
import java.util.*;
import java.util.regex.Matcher;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.TextColor;

public record Messages(MessageCatalog catalog) {
  public Component code(Locale locale, Person player, Code code, boolean console) {
    if (console)
      return render(
          "invite.code-console", null, Map.of("player", player.name(), "code", code.display()));
    return render("invite.code-issued", locale, Map.of("player", player.name()))
        .clickEvent(ClickEvent.copyToClipboard(code.display()));
  }

  public Component render(String key, Locale locale, Map<String, Object> arguments) {
    var message = catalog.messages().get(key);
    var language = catalog.locale(locale);
    var template = message.translations().get(language);
    var reader = locale != null ? locale : Locale.forLanguageTag(language.replace('_', '-'));
    var text =
        MessageCatalog.ARGUMENT
            .matcher(template)
            .replaceAll(
                match -> {
                  String name = match.group(1);
                  Object value = arguments.get(name);
                  if (value instanceof Long time) {
                    var format =
                        name.equals("since")
                            ? DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
                            : DateTimeFormatter.ofLocalizedDateTime(
                                FormatStyle.MEDIUM, FormatStyle.SHORT);
                    value =
                        format
                            .withLocale(reader)
                            .withZone(ZoneId.systemDefault())
                            .format(Instant.ofEpochMilli(time));
                  }
                  return Matcher.quoteReplacement(value.toString());
                });
    var body = Component.text(text, TextColor.color(message.color()));
    if (message.surface().equals("dialog")) return body;
    var prefix = Component.text(catalog.prefix(), TextColor.color(catalog.brand()));
    var separator =
        message.surface().equals("kick")
            ? Component.newline()
            : Component.text(" " + catalog.separator() + " ");
    return prefix.append(separator).append(body);
  }
}
