package com.lutzseverino.minecraftsetup.config;

import com.lutzseverino.minecraftsetup.domain.FailurePolicy;
import com.lutzseverino.minecraftsetup.domain.GateMode;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Objects;

public record SetupPublisherSettings(
    Path manifestSource,
    List<Path> profileSources,
    String publicUrl,
    boolean publishOnStart,
    Path publicationOutput,
    HttpSettings http,
    GateSettings gate,
    Messages messages) {
  public SetupPublisherSettings {
    profileSources = List.copyOf(profileSources);
    Objects.requireNonNull(manifestSource, "manifestSource");
    Objects.requireNonNull(publicationOutput, "publicationOutput");
    Objects.requireNonNull(http, "http");
    Objects.requireNonNull(gate, "gate");
    Objects.requireNonNull(messages, "messages");
  }

  public record HttpSettings(
      boolean enabled, String bindAddress, int port, boolean trustForwardedFor) {
    public HttpSettings {
      Objects.requireNonNull(bindAddress, "bindAddress");
      if (port < 1 || port > 65535) {
        throw new IllegalArgumentException("HTTP port must be between 1 and 65535");
      }
    }
  }

  public record GateSettings(
      GateMode mode,
      boolean identityForwardingTrusted,
      boolean authMe,
      FailurePolicy failurePolicy,
      Duration challengeTtl,
      String bypassPermission) {
    public void validate(boolean onlineMode, HttpSettings http) {
      if (mode != GateMode.ENFORCE) return;
      if (!onlineMode && !authMe) {
        throw new IllegalArgumentException(
            "Offline gate.mode=enforce requires gate.authme=true and AuthMe 6");
      }
      if (!http.enabled())
        throw new IllegalArgumentException("gate.mode=enforce requires http.enabled=true");
      if (!http.trustForwardedFor())
        throw new IllegalArgumentException(
            "gate.mode=enforce requires http.trust-forwarded-for=true and a sanitizing reverse proxy");
    }

    public GateSettings {
      Objects.requireNonNull(mode, "mode");
      Objects.requireNonNull(failurePolicy, "failurePolicy");
      Objects.requireNonNull(challengeTtl, "challengeTtl");
      Objects.requireNonNull(bypassPermission, "bypassPermission");
      if (bypassPermission.isBlank()) {
        throw new IllegalArgumentException("Bypass permission cannot be blank");
      }
    }
  }

  public sealed interface Messages permits MessageSettings, CatalogSettings {}

  public record CatalogSettings(Path path, String setupManagerUrl) implements Messages {}

  public record MessageSettings(
      String setupRequired, String setupOutdated, String serviceUnavailable) implements Messages {
    public MessageSettings {
      setupRequired = requireSetupMessage(setupRequired, "setup-required");
      setupOutdated = requireSetupMessage(setupOutdated, "setup-outdated");
      serviceUnavailable = requireMessage(serviceUnavailable, "service-unavailable");
    }

    private static String requireSetupMessage(String value, String key) {
      String message = requireMessage(value, key);
      if (!message.contains("{code}")) {
        throw new IllegalArgumentException("Message must contain {code}: " + key);
      }
      return message;
    }

    private static String requireMessage(String value, String key) {
      Objects.requireNonNull(value, key);
      if (value.isBlank()) {
        throw new IllegalArgumentException("Message cannot be blank: " + key);
      }
      return value;
    }
  }
}
