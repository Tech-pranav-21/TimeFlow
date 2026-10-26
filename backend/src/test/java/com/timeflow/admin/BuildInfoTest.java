package com.timeflow.admin;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.util.Properties;
import org.junit.jupiter.api.Test;

/**
 * TIMEFLOW-FIX-30 Stage 9: the System Health page shows the running version, which comes from Spring Boot's
 * {@code BuildProperties}. That bean exists only when the build writes {@code META-INF/build-info.properties}, which
 * pom.xml asks for with the {@code build-info} goal of spring-boot-maven-plugin. This guards that pom setting: if the
 * goal is removed or misconfigured the page would silently show "version not available".
 *
 * <p>Maven writes the file before tests run ({@code mvn test}). If you run this from an IDE that does not use
 * Maven's build, run {@code mvn generate-resources} once first.
 */
class BuildInfoTest {

    @Test
    void theBuildRecordsTheProjectVersion() throws Exception {
        try (InputStream in = getClass().getResourceAsStream("/META-INF/build-info.properties")) {
            assertNotNull(in, "META-INF/build-info.properties is missing: is the build-info goal configured in pom.xml, and did you build with Maven (mvn generate-resources)?");
            Properties build = new Properties();
            build.load(in);
            String version = build.getProperty("build.version");
            assertTrue(version != null && !version.isBlank(), "build.version is not recorded");
        }
    }
}
