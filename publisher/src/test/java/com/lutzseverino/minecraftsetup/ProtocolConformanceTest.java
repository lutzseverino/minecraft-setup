package com.lutzseverino.minecraftsetup;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.DynamicTest.dynamicTest;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lutzseverino.minecraftsetup.application.ManifestUnavailableException;
import com.lutzseverino.minecraftsetup.infrastructure.manifest.ProtocolManifestReader;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;

class ProtocolConformanceTest {
  private static final Path ROOT = Path.of("../protocol/fixtures/v1");

  private record Catalog(List<Valid> valid, List<Invalid> invalid) {}

  private record Valid(String path, String fingerprint) {}

  private record Invalid(String path, String error) {}

  @TestFactory
  List<DynamicTest> conformsToSharedProtocolFixtures() throws IOException {
    Catalog catalog =
        new ObjectMapper().readValue(ROOT.resolve("catalog.json").toFile(), Catalog.class);
    List<DynamicTest> tests = new ArrayList<>();
    tests.add(coverage("valid", catalog.valid().stream().map(Valid::path)));
    tests.add(coverage("invalid", catalog.invalid().stream().map(Invalid::path)));
    for (Valid fixture : catalog.valid()) {
      tests.add(dynamicTest(fixture.path(), () -> checkValid(fixture)));
    }
    for (Invalid fixture : catalog.invalid()) {
      tests.add(dynamicTest(fixture.path(), () -> checkInvalid(fixture)));
    }
    return tests;
  }

  private static DynamicTest coverage(String directory, Stream<String> paths) {
    Set<Path> listed = paths.map(ROOT::resolve).collect(Collectors.toSet());
    return dynamicTest(
        "catalog.json covers " + directory,
        () -> {
          assertFalse(
              listed.isEmpty(), "catalog.json expected " + directory + " entries, found none");
          try (var files = Files.walk(ROOT.resolve(directory))) {
            var missing =
                files
                    .filter(Files::isRegularFile)
                    .filter(path -> path.toString().endsWith(".json"))
                    .filter(path -> !listed.contains(path))
                    .map(ROOT::relativize)
                    .toList();
            assertTrue(missing.isEmpty(), "Expected entries in catalog.json, missing " + missing);
          }
        });
  }

  private static void checkValid(Valid fixture) {
    var reader = new ProtocolManifestReader(ROOT.resolve(fixture.path()));
    var manifest =
        assertDoesNotThrow(
            reader::read,
            fixture.path() + " expected acceptance with " + fixture.fingerprint() + ", rejected");
    assertEquals(fixture.fingerprint(), manifest.fingerprint().value(), fixture.path());
  }

  private static void checkInvalid(Invalid fixture) {
    Path file = ROOT.resolve(fixture.path());
    String expected = fixture.path() + " expected rejection (" + fixture.error() + ")";
    assertTrue(
        Files.isRegularFile(file) && Files.isReadable(file),
        expected + ", file missing or unreadable");
    var reader = new ProtocolManifestReader(file);
    assertThrows(ManifestUnavailableException.class, reader::read, expected + ", accepted");
  }
}
