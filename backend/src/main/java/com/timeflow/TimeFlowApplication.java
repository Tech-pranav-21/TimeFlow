package com.timeflow;

import com.timeflow.config.StartupTimingTracker;
import io.github.cdimascio.dotenv.Dotenv;
import io.github.cdimascio.dotenv.DotenvEntry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

import java.lang.management.ManagementFactory;

// @EnableScheduling: TIMEFLOW-FIX-30 Stage 3 needs a periodic sweep
// (com.timeflow.demo.DemoSessionCleanupScheduler) to delete expired demo sessions' data even
// when no visitor ever makes another request after a session lapses. No new dependency - this
// is part of spring-context, already pulled in transitively by spring-boot-starter-web.
@EnableScheduling
@SpringBootApplication
public class TimeFlowApplication {

  private static final Logger log = LoggerFactory.getLogger(TimeFlowApplication.class);

  public static void main(String[] args) {
    long mainStartNanos = System.nanoTime();
    long jvmUptimeAtMainMs = ManagementFactory.getRuntimeMXBean().getUptime();
    StartupTimingTracker startupTimingTracker = new StartupTimingTracker(mainStartNanos, jvmUptimeAtMainMs);
    loadLocalDotenv();
    startupTimingTracker.markDotenvCompleted();

    SpringApplication app = new SpringApplication(TimeFlowApplication.class);
    app.addListeners(startupTimingTracker);
    app.addInitializers(context ->
        context.getBeanFactory().registerSingleton("startupTimingTracker", startupTimingTracker));
    app.run(args);
  }

  /**
   * Loads {@code backend/.env} (if present) into JVM system properties before the Spring
   * {@code Environment} is built, so {@code ${DATABASE_URL}} and the other required
   * placeholders in application.yml resolve. Local development copies {@code .env.example}
   * to {@code .env}; production sets the same names in the hosting environment. There are
   * no localhost database defaults in application.yml.
   *
   * <p>This method is local-development-only by design:
   * <ul>
   *   <li>{@code ignoreIfMissing()} means a missing .env file (the normal case in production
   *       containers and hosting platforms) is not an error - this method simply does nothing.</li>
   *   <li>A variable is only copied from .env into system properties if it is not already
   *       defined as a real OS environment variable or system property. This guarantees that
   *       environment variables supplied by the hosting platform in production always take
   *       precedence over anything left in a local .env file.</li>
   * </ul>
   */
  private static void loadLocalDotenv() {
    Dotenv dotenv = Dotenv.configure()
        .ignoreIfMissing()
        .load();

    int applied = 0;
    for (DotenvEntry entry : dotenv.entries()) {
      String key = entry.getKey();
      boolean alreadySetExternally = System.getenv(key) != null || System.getProperty(key) != null;
      if (!alreadySetExternally) {
        System.setProperty(key, entry.getValue());
        applied++;
      }
    }

    if (applied > 0) {
      log.info("Loaded {} variable(s) from local .env file (development only).", applied);
    }
  }
}
