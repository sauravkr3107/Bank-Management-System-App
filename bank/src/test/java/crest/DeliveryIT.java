package crest;

import java.nio.file.*;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.env.MockEnvironment;
import static org.junit.jupiter.api.Assertions.*;

/** Run with the desktop stopped, after packaging delivery. Uses only a temporary key and mailbox. */
class DeliveryIT {
    @Test @Timeout(90)
    void bankClientDeliversToPackagedService(@TempDir Path dir) throws Exception {
        byte[] bytes=new byte[32];
        new SecureRandom().nextBytes(bytes);
        String key=HexFormat.of().formatHex(bytes);
        Files.writeString(dir.resolve("delivery.properties"),"DELIVERY_KEY="+key);
        var env=new MockEnvironment();
        env.setActiveProfiles("local");
        var client=new DeliveryClient(key,env);
        var jar=Path.of("../delivery/target/delivery-1.0.0.jar").toAbsolutePath();
        var process=new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin","java").toString(),
            "-Xmx128m","-XX:TieredStopAtLevel=1","-Dcrest.local-dir=.","-jar",jar.toString(),
            "--spring.profiles.active=local").directory(dir.toFile()).redirectErrorStream(true).start();
        try {
            var ready=java.util.concurrent.CompletableFuture.supplyAsync(()->
                process.inputReader().lines().anyMatch(line->line.contains("Started Delivery in")));
            assertTrue(ready.get(65,TimeUnit.SECONDS),"Check port 8089");
            String code="a1".repeat(16);
            client.send("isolated@example.test",Customers.Purpose.PIN,code);
            assertEquals("isolated@example.test PIN "+code+"\n",Files.readString(dir.resolve("mailbox.txt")));
        } finally {
            process.destroyForcibly().waitFor(10,TimeUnit.SECONDS);
        }
    }
}
