package com.lutzseverino.minecraftsetup.infrastructure.logging;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import com.lutzseverino.minecraftsetup.domain.ChallengeCode;
import java.util.ArrayList;
import java.util.List;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.DefaultConfiguration;
import org.apache.logging.log4j.core.config.Property;
import org.apache.logging.log4j.message.ParameterizedMessage;
import org.apache.logging.log4j.message.SimpleMessage;
import org.junit.jupiter.api.Test;

class ChallengeCodeFilterTest {
  private static final String CODE = new ChallengeCode("0123456789ABCDEF").displayValue();

  @Test
  void redactsBeforeAppendingAndRestoresNormalLoggingOnRemoval() {
    try (var context = new LoggerContext("test")) {
      var config = new DefaultConfiguration();
      var root = config.getRootLogger();
      root.getAppenders().keySet().forEach(root::removeAppender);
      root.setLevel(Level.INFO);
      List<LogEvent> events = new ArrayList<>();
      var sink =
          new AbstractAppender("capture", null, null, false, Property.EMPTY_ARRAY) {
            @Override
            public void append(LogEvent event) {
              events.add(event.toImmutable());
            }
          };
      sink.start();
      root.addAppender(sink, null, null);
      context.start(config);
      var logger = context.getLogger("server.connection");
      var failure = new IllegalStateException("test");
      org.apache.logging.log4j.message.Message unrelated =
          new SimpleMessage("No code: OOOO-IIII-LLLL-UUUU, abcd-1234-5678-90ab");
      // The first owner reads this code in the console, where admission prints it.
      var invitation = "Invitation code for Alex: 01234-56789-ABCDE-FGHJK";
      var filter = new ChallengeCodeFilter(context);
      logger.info("{} lost connection: {}", "Player", "Example\nEnter " + CODE + ".");
      logger.warn("Plain " + CODE + " and ZZZZ-ZZZZ-ZZZZ-ZZZZ");
      logger.error(new ParameterizedMessage("Message {}", CODE), failure);
      logger.info((Object) ("Object " + CODE));
      logger.logMessage("bridge", Level.INFO, null, new SimpleMessage("Direct " + CODE), null);
      logger.info(unrelated);
      logger.info(invitation);
      logger.debug("Hidden {}", CODE);
      logger.info(
          "Normal {}",
          new Object() {
            private int calls;

            @Override
            public String toString() {
              return "value-" + ++calls;
            }
          });
      filter.close();
      logger.info("After removal {}", CODE);
      assertEquals(
          List.of(
              "Player lost connection: Example\nEnter [REDACTED].",
              "Plain [REDACTED] and [REDACTED]",
              "Message [REDACTED]",
              "Object [REDACTED]",
              "Direct [REDACTED]",
              unrelated.getFormattedMessage(),
              invitation,
              "Normal value-1",
              "After removal " + CODE),
          events.stream().map(event -> event.getMessage().getFormattedMessage()).toList());
      assertEquals(
          List.of(
              Level.INFO,
              Level.WARN,
              Level.ERROR,
              Level.INFO,
              Level.INFO,
              Level.INFO,
              Level.INFO,
              Level.INFO,
              Level.INFO),
          events.stream().map(LogEvent::getLevel).toList());
      for (var event : events) assertEquals(logger.getName(), event.getLoggerName());
      assertSame(failure, events.get(2).getThrown());
      assertSame(unrelated, events.get(5).getMessage());
    }
  }
}
