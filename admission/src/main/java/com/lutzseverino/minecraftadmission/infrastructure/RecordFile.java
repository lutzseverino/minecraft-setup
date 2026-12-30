package com.lutzseverino.minecraftadmission.infrastructure;

import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.lutzseverino.minecraftadmission.application.Admission;
import com.lutzseverino.minecraftadmission.domain.Records;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.nio.file.attribute.*;

public final class RecordFile implements Admission.Store {
  private final Path path;
  private final JsonMapper json =
      JsonMapper.builder()
          .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
          .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
          .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
          .enable(
              DeserializationFeature.FAIL_ON_TRAILING_TOKENS,
              DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES,
              DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
          .build();

  public RecordFile(Path path) {
    this.path = path;
  }

  public Records load() throws IOException {
    if (Files.notExists(path, LinkOption.NOFOLLOW_LINKS)) {
      var initial = Records.empty();
      save(initial);
      return initial;
    }
    try (var input = Files.newInputStream(path)) {
      Records records = json.readValue(input, Records.class);
      if (records == null) throw new IOException("Empty admission records");
      return records;
    }
  }

  @Override
  public void save(Records records) throws IOException {
    var data = ByteBuffer.wrap(json.writeValueAsBytes(records));
    var directory = path.getParent();
    var temp =
        Files.getFileAttributeView(directory, PosixFileAttributeView.class) != null
            ? Files.createTempFile(
                directory,
                "admission",
                ".tmp",
                PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")))
            : Files.createTempFile(directory, "admission", ".tmp");
    try {
      try (var channel = FileChannel.open(temp, StandardOpenOption.WRITE)) {
        while (data.hasRemaining()) channel.write(data);
        channel.force(true);
      }
      Files.move(temp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    } catch (IOException error) {
      Files.deleteIfExists(temp);
      throw error;
    }
  }
}
