package com.lutzseverino.minecraftsetup.config;

import java.util.Locale;
import java.util.Map;

public record MessageCatalog(
    String prefix,
    String separator,
    int brand,
    Map<String, String> prefixes,
    String otherwise,
    Map<String, Message> messages,
    String url) {
  public record Message(int color, Map<String, String> translations) {
    public Message {
      translations = Map.copyOf(translations);
    }
  }

  public MessageCatalog {
    prefixes = Map.copyOf(prefixes);
    messages = Map.copyOf(messages);
  }

  public String locale(Locale client) {
    String tag = client.toString().toLowerCase(Locale.ROOT);
    String match = otherwise;
    int length = 0;
    for (var entry : prefixes.entrySet()) {
      String prefix = entry.getKey();
      if (tag.startsWith(prefix) && prefix.length() > length) {
        match = entry.getValue();
        length = prefix.length();
      }
    }
    return match;
  }
}
