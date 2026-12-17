package local;

import java.io.Console;
import java.util.*;

/** Interactive setup for a single desktop run. Never write provider credentials to disk. */
final class ProviderSetup {
    private ProviderSetup() {}

    static Map<String,String> prompt() {
        var console=System.console();
        if(console==null) throw new IllegalStateException("Open Start Crest Providers.cmd in a Windows console.");
        console.printf("Crest Bank local provider checks%n1 Google sign-in%n2 SMTP to one test address%n3 Both%n");
        var choice=read(console,"Choose 1, 2 or 3");
        if(!Set.of("1","2","3").contains(choice)) throw new IllegalArgumentException("Invalid choice.");
        if(!choice.equals("2")) {
            console.printf("Google Web client redirect URI: http://127.0.0.1:8097/login/oauth2/code/google%n");
            System.setProperty("GOOGLE_CLIENT_ID",read(console,"Google client ID"));
            String secret=secret(console,"Google client secret").strip();
            if(secret.isEmpty() || secret.contains("*") || secret.contains("•") || secret.endsWith(".apps.googleusercontent.com"))
                throw new IllegalArgumentException("Use the full Google Web client secret, not the masked value or client ID.");
            System.setProperty("GOOGLE_CLIENT_SECRET",secret);
            System.setProperty("spring.profiles.include","google");
        }
        if(choice.equals("1")) return Map.of();
        var host=read(console,"SMTP host (STARTTLS)");
        var port=read(console,"SMTP port (usually 587)");
        if(!port.matches("[0-9]{1,5}") || Integer.parseInt(port)<1 || Integer.parseInt(port)>65535)
            throw new IllegalArgumentException("Invalid SMTP port.");
        var username=read(console,"SMTP username");
        var from=email(console,"Verified sender email");
        var recipient=email(console,"Your test recipient email");
        var password=secret(console,"SMTP password or app password");
        System.setProperty("crest.test-recipient",recipient);
        console.printf("Only the selected address can receive codes this run. Use Open an account to request a code.%n");
        return Map.of("SMTP_HOST",host,"SMTP_PORT",port,"SMTP_USER",username,"SMTP_FROM",from,
            "SMTP_PASSWORD",password,"CREST_TEST_RECIPIENT",recipient);
    }
    private static String read(Console console,String label) {
        String value=console.readLine("%s: ",label);
        if(value==null || value.isBlank()) throw new IllegalArgumentException(label+" is required.");
        return value.strip();
    }
    private static String email(Console console,String label) {
        var value=read(console,label).toLowerCase(Locale.ROOT);
        if(value.length()>254 || !value.matches("[^\\s@,;<>]+@[^\\s@,;<>]+\\.[^\\s@,;<>]+"))
            throw new IllegalArgumentException("Invalid email address.");
        return value;
    }
    private static String secret(Console console,String label) {
        char[] value=console.readPassword("%s (hidden): ",label);
        if(value==null || value.length==0) throw new IllegalArgumentException(label+" is required.");
        try { return new String(value); }
        finally { Arrays.fill(value,'\0'); }
    }
}
