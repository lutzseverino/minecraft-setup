package com.lutzseverino.minecraftsetup.infrastructure.logging;

import java.util.HashSet;
import java.util.Set;
import java.util.regex.Pattern;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Marker;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.config.Configuration;
import org.apache.logging.log4j.core.config.LoggerConfig;
import org.apache.logging.log4j.core.filter.AbstractFilter;
import org.apache.logging.log4j.core.impl.Log4jLogEvent;
import org.apache.logging.log4j.message.Message;
import org.apache.logging.log4j.message.ParameterizedMessage;
import org.apache.logging.log4j.message.SimpleMessage;

/** Paper includes the player-facing kick reason in the server disconnect log. */
public final class ChallengeCodeFilter extends AbstractFilter implements AutoCloseable {
  private static final String GROUP = "[0-9A-HJKMNP-TV-Z]{4}";
  private static final Pattern CODE = Pattern.compile(GROUP + "(?:-" + GROUP + "){3}");
  private final Configuration configuration;
  private final Set<LoggerConfig> loggers;

  public static ChallengeCodeFilter install() {
    return new ChallengeCodeFilter((LoggerContext) LogManager.getContext(false));
  }

  ChallengeCodeFilter(LoggerContext context) {
    configuration = context.getConfiguration();
    loggers = new HashSet<>(configuration.getLoggers().values());
    loggers.add(configuration.getRootLogger());
    start();
    configuration.addFilter(this);
    // Bridges can submit an event directly, bypassing the configuration's pre-format checks.
    loggers.forEach(logger -> logger.addFilter(this));
  }

  @Override
  public void close() {
    configuration.removeFilter(this);
    loggers.forEach(logger -> logger.removeFilter(this));
    stop();
  }

  @Override
  public Result filter(Logger logger, Level level, Marker marker, String format, Object... args) {
    if (format == null || !level.isMoreSpecificThan(logger.getLevel())) return Result.NEUTRAL;
    if (args == null || args.length == 0) return redact(logger, level, marker, format, null);
    // Leave arbitrary objects to the LogEvent pass. Formatting twice can change their value.
    for (Object arg : args) {
      if (!(arg instanceof String)) return Result.NEUTRAL;
    }
    var message = new ParameterizedMessage(format, args);
    return filter(logger, level, marker, message, message.getThrowable());
  }

  @Override
  public Result filter(Logger logger, Level level, Marker marker, Object value, Throwable thrown) {
    return value instanceof String text
        ? redact(logger, level, marker, text, thrown)
        : Result.NEUTRAL;
  }

  @Override
  public Result filter(
      Logger logger, Level level, Marker marker, Message message, Throwable thrown) {
    if (message == null || !level.isMoreSpecificThan(logger.getLevel())) return Result.NEUTRAL;
    return redact(logger, level, marker, message.getFormattedMessage(), thrown);
  }

  @Override
  public Result filter(LogEvent event) {
    String clean = redacted(event.getMessage().getFormattedMessage());
    if (clean == null) return Result.NEUTRAL;
    var replacement = new Log4jLogEvent.Builder(event).setMessage(new SimpleMessage(clean)).build();
    configuration.getLoggerConfig(event.getLoggerName()).log(replacement);
    return Result.DENY;
  }

  private static Result redact(
      Logger logger, Level level, Marker marker, String text, Throwable thrown) {
    String clean = redacted(text);
    if (clean == null) return Result.NEUTRAL;
    logger.log(level, marker, clean, thrown);
    return Result.DENY;
  }

  private static String redacted(String text) {
    if (text == null || text.length() < 19 || text.indexOf('-') < 0) return null;
    var match = CODE.matcher(text);
    // Replace every match before re-logging so the replacement passes through unchanged.
    return match.find() ? match.replaceAll("[REDACTED]") : null;
  }
}
