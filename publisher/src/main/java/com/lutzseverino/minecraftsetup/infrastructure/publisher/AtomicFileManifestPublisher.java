package com.lutzseverino.minecraftsetup.infrastructure.publisher;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lutzseverino.minecraftsetup.application.ManifestPublisher;
import com.lutzseverino.minecraftsetup.application.PublicationException;
import com.lutzseverino.minecraftsetup.domain.ManifestGeneration;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Objects;

public final class AtomicFileManifestPublisher implements ManifestPublisher {
  private final Path output;
  private final Path index;

  public AtomicFileManifestPublisher(Path output) {
    this.output = Objects.requireNonNull(output, "output").toAbsolutePath().normalize();
    index = this.output.resolveSibling("profiles.json");
  }

  @Override
  public void publish(ManifestGeneration generation) throws PublicationException {
    try {
      Files.createDirectories(output.getParent());
      Path stage = Files.createTempDirectory(output.getParent(), ".setup-");
      Deque<Path> created = new ArrayDeque<>();
      try {
        publish(generation, stage, created);
      } catch (IOException | RuntimeException failure) {
        // Remove only links we created, then their directory if it was new.
        for (Path path : created) {
          try {
            Files.deleteIfExists(path);
          } catch (IOException cleanup) {
            failure.addSuppressed(cleanup);
          }
        }
        throw failure;
      } finally {
        // Cleanup failure after an index switch must never prevent activation.
        try (var files = Files.newDirectoryStream(stage)) {
          for (Path file : files) Files.deleteIfExists(file);
          Files.delete(stage);
        } catch (IOException ex) {
          System.getLogger(getClass().getName())
              .log(
                  System.Logger.Level.WARNING,
                  "Could not clean publication staging directory " + stage,
                  ex);
        }
      }
    } catch (IOException | UnsupportedOperationException exception) {
      throw new PublicationException(
          "Could not publish manifest to " + output + ": " + exception.getMessage(), exception);
    }
  }

  private void publish(ManifestGeneration generation, Path stage, Deque<Path> created)
      throws IOException {
    Path legacy =
        Files.write(stage.resolve("manifest.json"), generation.defaultManifest().publishedBytes());
    Path next = stage.resolve("profiles.json");
    if (generation.index().isPresent()) {
      if (output.equals(index)) throw new IOException("Reserved profiles.json output");
      Path documents = output.resolveSibling("manifests");
      if (Files.notExists(documents)) created.addFirst(Files.createDirectory(documents));
      for (var manifest : generation.manifests()) {
        Path target = output.resolveSibling(manifest.fingerprint().documentPath());
        Path document = Files.write(stage.resolve(target.getFileName()), manifest.publishedBytes());
        // A hard link exposes complete bytes and cannot replace a concurrent winner.
        try {
          created.addFirst(Files.createLink(target, document));
        } catch (FileAlreadyExistsException exists) {
          if (Files.isSymbolicLink(target) || Files.mismatch(target, document) != -1) {
            throw new IOException("Immutable manifest differs: " + target, exists);
          }
        }
      }
      Files.writeString(next, generation.index().get());
    } else if (!hasPublishedIndex()) {
      try {
        replace(legacy, output);
      } catch (AtomicMoveNotSupportedException ex) {
        Files.move(legacy, output, StandardCopyOption.REPLACE_EXISTING);
      }
      return;
    }

    // Reserve the old bytes before either rename, even if the disk fills up.
    Path backup = stage.resolve("previous");
    boolean hadOutput = Files.exists(output);
    if (hadOutput) Files.createLink(backup, output);
    replace(legacy, output);
    try {
      if (generation.index().isPresent()) replace(next, index);
      else Files.delete(index);
    } catch (IOException failure) {
      if (hadOutput) replace(backup, output);
      else Files.delete(output);
      throw failure;
    }
  }

  private boolean hasPublishedIndex() throws IOException {
    if (output.equals(index)
        || !Files.isRegularFile(index)
        || !Files.isDirectory(output.resolveSibling("manifests"))) return false;
    try {
      return new ObjectMapper()
          .readTree(index.toFile())
          .at("/profiles/0/manifestUrl")
          .asText()
          .matches(
              "https://[^/]+/[.]well-known/minecraft-setup-manager/manifests/[a-f0-9]{64}[.]json");
    } catch (JsonProcessingException unrelated) {
      return false;
    }
  }

  private static void replace(Path staged, Path target) throws IOException {
    Files.move(staged, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
  }
}
