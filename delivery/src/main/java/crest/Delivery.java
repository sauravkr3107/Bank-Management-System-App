package crest;

import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.GeneralSecurityException;
import java.util.*;
import javax.crypto.Cipher;
import javax.crypto.spec.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.core.env.Environment;
import org.springframework.http.*;
import org.springframework.mail.*;
import org.springframework.web.bind.annotation.*;

@SpringBootApplication
@RestController
public class Delivery {
    public static void main(String[] args) { SpringApplication.run(Delivery.class,args); }
    private final SecretKeySpec key;
    private final boolean local;
    private final String testRecipient;
    private final Path mailbox;
    private final MailSender sender;
    private final String from;
    private final Map<String,Long> recent=new HashMap<>();

    Delivery(@Value("${DELIVERY_KEY}") String secret,Environment env,MailSender sender,
             @Value("${SMTP_FROM:}") String from,@Value("${crest.local-dir:../.local}") String dir) {
        if(secret.length()!=64) throw new IllegalArgumentException("Use a 32-byte hexadecimal delivery key");
        key=new SecretKeySpec(HexFormat.of().parseHex(secret),"AES");
        local=env.matchesProfiles("local");
        testRecipient=local?env.getProperty("CREST_TEST_RECIPIENT"):null;
        mailbox=Path.of(dir,"mailbox.txt");
        this.sender=sender;
        this.from=from;
    }

    private synchronized boolean accept(byte[] body,long sent) {
        long now=System.currentTimeMillis();
        if(sent<now-60000 || sent>now+5000) return false;
        recent.values().removeIf(expiry->expiry<now);
        return recent.putIfAbsent(HexFormat.of().formatHex(body,0,12),sent+60000)==null;
    }

    @PostMapping(value="/codes",consumes=MediaType.APPLICATION_OCTET_STREAM_VALUE)
    ResponseEntity<Void> deliver(HttpServletRequest request) throws IOException {
        if(request.getHeader("Origin")!=null) return ResponseEntity.status(403).build();
        byte[] body=request.getInputStream().readNBytes(2049);
        if(body.length<28 || body.length>2048) return ResponseEntity.badRequest().build();
        String[] fields;
        try {
            var cipher=Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE,key,new GCMParameterSpec(128,body,0,12));
            cipher.updateAAD(new byte[]{(byte)(local?(testRecipient==null?1:2):0)});
            fields=new String(cipher.doFinal(body,12,body.length-12),StandardCharsets.UTF_8).split(" ",-1);
            if(fields.length!=4 || !accept(body,Long.parseLong(fields[0]))) return ResponseEntity.status(403).build();
        } catch(GeneralSecurityException | NumberFormatException invalid) {
            return ResponseEntity.status(403).build();
        }
        String address=fields[1],purpose=fields[2],code=fields[3];
        if(address.length()>254 || !address.matches("[^\\s@,;<>]+@[^\\s@,;<>]+\\.[^\\s@,;<>]+") ||
            !Set.of("REGISTER","PASSWORD","PIN").contains(purpose) || !code.matches("[0-9a-f]{32}"))
            return ResponseEntity.badRequest().build();
        try {
            if(testRecipient!=null && !testRecipient.equals(address)) return ResponseEntity.status(403).build();
            if(local && testRecipient==null) {
                synchronized(mailbox) {
                    Files.writeString(mailbox,address+" "+purpose+" "+code+"\n",StandardOpenOption.CREATE,StandardOpenOption.APPEND);
                }
            } else {
                var message=new SimpleMailMessage();
                message.setFrom(from);
                message.setTo(address);
                message.setSubject("Crest Bank • "+purpose);
                message.setText("Your code expires in 10 minutes: "+code+"\nNever share this code.");
                sender.send(message);
            }
            return ResponseEntity.noContent().build();
        } catch(IOException | MailException failure) {
            return ResponseEntity.status(503).build();
        }
    }
}
