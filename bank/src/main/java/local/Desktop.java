package local;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.file.*;
import java.util.concurrent.TimeUnit;

/** Starts only the local dependencies; Maven is not needed while the app runs. */
public final class Desktop {
    private Desktop() {}

    public static void ready() {
        String url="http://127.0.0.1:8097";
        System.out.println("Open Crest Bank: "+url);
        if (Boolean.getBoolean("crest.open-browser")) {
            try {
                new ProcessBuilder("explorer.exe",url).start();
            } catch (IOException unavailable) {
                System.out.println("Open the address above in your browser.");
            }
        }
    }

    public static void start() throws Exception {
        requireFreePort(8097);
        requireFreePort(8086);
        requireFreePort(8087);
        requireFreePort(8088);
        requireFreePort(8089);
        requireFreePort(8090);
        requireFreePort(8091);
        requireFreePort(8092);
        requireFreePort(8093);
        requireFreePort(8094);
        requireFreePort(8095);
        requireFreePort(8096);
        requireFreePort(8098);
        requireFreePort(8099);
        String[] services={"guide","assistant","reports","planning","delivery","insights","triage","receipts","quotes","calendar","support","split","netting"};
        for(String service:services)
            if (!Files.isRegularFile(jar(service)))
                throw new IOException("Build all services first: .\\mvnw.cmd package");
        Database.main(new String[0]);
        var mail=Boolean.getBoolean("crest.providers")?ProviderSetup.prompt():java.util.Map.<String,String>of();
        for(String service:services) startService(service,mail);
    }

    private static Path jar(String service) {
        return Path.of(service,"target",service+"-1.0.0.jar").toAbsolutePath();
    }

    private static void startService(String service,java.util.Map<String,String> mail) throws IOException {
        Path executable = Path.of(System.getProperty("java.home"),"bin","java.exe");
        var builder = new ProcessBuilder(executable.toString(),"-Xms24m","-Xmx128m",
            "-XX:+UseSerialGC","-XX:TieredStopAtLevel=1","-XX:ActiveProcessorCount=2",
            "-Dcrest.local-dir="+Database.dir,"-jar",jar(service).toString(),"--spring.profiles.active=local")
            .directory(Path.of(service).toFile()).inheritIO();
        var environment=builder.environment();
        environment.keySet().removeIf(k->k.equalsIgnoreCase("GOOGLE_CLIENT_SECRET") || k.equalsIgnoreCase("GOOGLE_CLIENT_ID")
            || !service.equals("delivery") && k.toUpperCase(java.util.Locale.ROOT).startsWith("SMTP_"));
        if(service.equals("delivery")) environment.putAll(mail);
        Process child=builder.start();
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            child.destroy();
            try {
                if (!child.waitFor(5, TimeUnit.SECONDS)) child.destroyForcibly();
            } catch (InterruptedException interrupted) {
                child.destroyForcibly();
                Thread.currentThread().interrupt();
            }
        }));
        child.onExit().thenRun(() -> System.out.println("Crest "+service+" stopped."));
    }

    private static void requireFreePort(int port) throws IOException {
        try (var socket = new ServerSocket()) {
            socket.bind(new InetSocketAddress("127.0.0.1",port));
        } catch (IOException ex) {
            throw new IOException("Port "+port+" is busy. Check if Crest is already running.",ex);
        }
    }
}
