package local;

import java.nio.file.*;
import java.security.SecureRandom;
import java.sql.DriverManager;
import java.util.*;

/** Private PostgreSQL instance for the local desktop profile. */
public class Database {
    static final Path dir = Path.of(System.getProperty("crest.local-dir","../.local")).toAbsolutePath().normalize();
    static final String base = "jdbc:postgresql://127.0.0.1:55439/";

    static int run(String... args) throws Exception {
        return new ProcessBuilder(args).directory(dir.toFile()).inheritIO().start().waitFor();
    }

    static String secret() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }

    public static void main(String[] args) throws Exception {
        Files.createDirectories(dir);
        var admin = dir.resolve("admin");
        if (!Files.exists(admin)) Files.writeString(admin, secret());
        if (!Files.exists(dir.resolve("data/PG_VERSION")) &&
            run("initdb","-D","data","-U","postgres","-A","scram-sha-256","--pwfile=admin","-E","UTF8","--locale=C") != 0)
            throw new IllegalStateException("initdb failed");
        if (run("pg_ctl","status","-D","data") != 0 &&
            run("pg_ctl","start","-D","data","-l","postgres.log","-o","-p 55439 -h 127.0.0.1 -B 32MB -N 25","-w") != 0)
            throw new IllegalStateException("pg_ctl failed");
        for (String service:List.of("delivery","planning","reports","guide","insights","triage","receipts","quotes","calendar","support","split","netting")) {
            var file=dir.resolve(service+".properties");
            if (!Files.exists(file)) Files.writeString(file,service.toUpperCase(Locale.ROOT)+"_KEY="+secret(),StandardOpenOption.CREATE_NEW);
        }
        var config = dir.resolve("bank.properties");
        if (Files.exists(config)) return;
        String password = secret(), key = secret();
        try (var connection = DriverManager.getConnection(base+"postgres","postgres",Files.readString(admin));
             var statement = connection.createStatement()) {
            statement.execute("CREATE ROLE crest LOGIN PASSWORD '"+password+"'");
            statement.execute("CREATE DATABASE crest OWNER crest");
        }
        Files.writeString(dir.resolve("assistant.properties"),"ASSISTANT_KEY="+key);
        Files.writeString(config,"DB_URL="+base+"crest\nDB_PASSWORD="+password+"\nASSISTANT_KEY="+key);
    }
}
