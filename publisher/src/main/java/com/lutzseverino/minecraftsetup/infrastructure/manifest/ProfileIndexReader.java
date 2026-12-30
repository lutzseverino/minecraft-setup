package com.lutzseverino.minecraftsetup.infrastructure.manifest;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.lutzseverino.minecraftsetup.application.ManifestSnapshotLoader;
import com.lutzseverino.minecraftsetup.application.ManifestUnavailableException;
import com.lutzseverino.minecraftsetup.domain.ManifestGeneration;
import com.lutzseverino.minecraftsetup.domain.ManifestSnapshot;
import com.lutzseverino.minecraftsetup.domain.ProfileId;
import com.networknt.schema.JsonSchema;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;

public record ProfileIndexReader(String publicUrl, List<Path> sources)
    implements ManifestSnapshotLoader {
  private static final JsonSchema SCHEMA = ProtocolManifestReader.schema("profile-index");

  public ProfileIndexReader {
    sources = List.copyOf(sources);
  }

  @Override
  public ManifestGeneration load() throws ManifestUnavailableException {
    if (sources.isEmpty() || sources.size() > 16) {
      throw new ManifestUnavailableException("profiles.sources requires 1 to 16 manifests");
    }
    String base = origin() + "/.well-known/minecraft-setup-manager/";
    var index = JsonNodeFactory.instance.objectNode().put("schemaVersion", 1);
    var entries = index.putArray("profiles");
    var ids = new HashSet<ProfileId>();
    var manifests = new ArrayList<ManifestSnapshot>();
    for (Path source : sources) {
      var manifest = new ProtocolManifestReader(source).read(true);
      if (manifest.profiles().size() != 1) {
        throw new ManifestUnavailableException(source + " must declare exactly one profile");
      }
      var id = manifest.profiles().iterator().next();
      if (!ids.add(id)) {
        throw new ManifestUnavailableException("Duplicate profile ID: " + id.value());
      }
      manifests.add(manifest);
      entries
          .addObject()
          .put("profileId", id.value())
          .put("manifestUrl", base + manifest.fingerprint().documentPath())
          .put("manifestFingerprint", manifest.fingerprint().value());
    }
    ProtocolManifestReader.validateSchema(index, SCHEMA, "Profile index");
    String bytes = index.toString();
    if (bytes.getBytes(StandardCharsets.UTF_8).length > 1024 * 1024) {
      throw new ManifestUnavailableException("Profile index exceeds 1 MiB");
    }
    return new ManifestGeneration(manifests, Optional.of(bytes));
  }

  private String origin() throws ManifestUnavailableException {
    String error = "profiles.public-url must be a public HTTPS origin";
    URI uri;
    try {
      uri = URI.create(publicUrl);
    } catch (IllegalArgumentException ex) {
      throw new ManifestUnavailableException(error, ex);
    }
    if (!"https".equals(uri.getScheme())
        || !PublicAddress.accepts(uri.getRawAuthority())
        || uri.getRawQuery() != null
        || uri.getRawFragment() != null
        || !List.of("", "/").contains(uri.getRawPath())) {
      throw new ManifestUnavailableException(error);
    }
    return "https://" + uri.getRawAuthority();
  }
}
