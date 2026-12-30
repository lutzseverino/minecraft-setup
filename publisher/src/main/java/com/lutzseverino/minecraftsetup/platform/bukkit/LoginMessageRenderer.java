package com.lutzseverino.minecraftsetup.platform.bukkit;

import com.lutzseverino.minecraftsetup.application.LoginGateDecision;
import com.lutzseverino.minecraftsetup.config.MessageCatalog;
import com.lutzseverino.minecraftsetup.config.SetupPublisherSettings;
import java.util.Locale;
import java.util.Objects;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;

@FunctionalInterface
public interface LoginMessageRenderer {
  Component render(LoginGateDecision decision, Locale locale);

  static LoginMessageRenderer catalog(MessageCatalog catalog) {
    var prefix = Component.text(catalog.prefix(), TextColor.color(catalog.brand()));
    return (decision, locale) -> {
      String key =
          switch (decision.outcome()) {
            case DENY_SETUP_REQUIRED, ALLOW_ADVISORY_REQUIRED -> "setup.required";
            case DENY_SETUP_OUTDATED, ALLOW_ADVISORY_OUTDATED -> "setup.outdated";
            case DENY_FAILURE -> "setup.unavailable";
            default ->
                throw new IllegalArgumentException("Login decision has no player-facing message");
          };
      var message = catalog.messages().get(key);
      String text =
          message
              .translations()
              .get(catalog.locale(locale))
              .replace(
                  "{code}", decision.challengeCode().map(value -> value.displayValue()).orElse(""))
              .replace("{url}", catalog.url());
      var separator =
          decision.outcome().denied()
              ? Component.newline()
              : Component.text(" " + catalog.separator() + " ");
      return prefix
          .append(separator)
          .append(Component.text(text, TextColor.color(message.color())));
    };
  }

  static LoginMessageRenderer miniMessage(SetupPublisherSettings.MessageSettings messages) {
    return (decision, locale) -> {
      String template =
          switch (decision.outcome()) {
            case DENY_SETUP_REQUIRED, ALLOW_ADVISORY_REQUIRED -> messages.setupRequired();
            case DENY_SETUP_OUTDATED, ALLOW_ADVISORY_OUTDATED -> messages.setupOutdated();
            case DENY_FAILURE -> messages.serviceUnavailable();
            default ->
                throw new IllegalArgumentException("Login decision has no player-facing message");
          };
      String code = decision.challengeCode().map(value -> value.displayValue()).orElse("");
      try {
        return renderTemplate(template, code);
      } catch (RuntimeException invalid) {
        // An exception here would admit the player this message is meant to refuse.
        if (decision.outcome().denied()) return Component.text(template.replace("{code}", code));
        throw invalid;
      }
    };
  }

  static Component renderTemplate(String template, String code) {
    Objects.requireNonNull(template, "template");
    Objects.requireNonNull(code, "code");

    String parsedTemplate = template.replace("{code}", "<minecraft_setup_challenge_code>");
    return MiniMessage.miniMessage()
        .deserialize(
            parsedTemplate,
            Placeholder.component("minecraft_setup_challenge_code", Component.text(code)));
  }
}
