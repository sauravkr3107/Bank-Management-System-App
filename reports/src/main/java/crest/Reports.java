package crest;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.*;
import jakarta.validation.constraints.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.*;
import java.util.*;
import java.util.concurrent.Semaphore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.*;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

@SpringBootApplication
@RestController
public class Reports {
    public static void main(String[] args) { SpringApplication.run(Reports.class,args); }
    record Entry(@NotNull UUID id,@NotNull @Size(max=160) String party,long paise,
                 @NotNull @Size(max=256) String memo,@NotNull Instant date) {}
    record Monthly(@NotNull @Pattern(regexp="[A-F0-9]{4}") String account,@NotNull YearMonth month,
                   long opening,@NotNull @Size(max=2500) List<@Valid @NotNull Entry> entries) {
        long closing() { return opening+entries.stream().mapToLong(Entry::paise).sum(); }
    }
    private final byte[] bearer;
    private final ObjectMapper mapper;
    private final Validator validator;
    private final Semaphore slot=new Semaphore(1);
    private static final int MAX_BYTES=4*1024*1024;

    Reports(@Value("${REPORTS_KEY}") String key,ObjectMapper mapper,Validator validator) {
        if(key.length()<32) throw new IllegalArgumentException("Set a dedicated reports service key");
        bearer=("Bearer "+key).getBytes(StandardCharsets.UTF_8);
        this.mapper=mapper;
        this.validator=validator;
    }

    @PostMapping(value="/statements/{format}",consumes=MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<byte[]> render(@PathVariable String format,HttpServletRequest request,
            @RequestHeader(value="Authorization",defaultValue="") String auth) throws IOException {
        if(request.getHeader("Origin")!=null || !MessageDigest.isEqual(bearer,auth.getBytes(StandardCharsets.UTF_8)))
            return ResponseEntity.status(403).build();
        if(!Set.of("pdf","xls").contains(format)) return ResponseEntity.badRequest().build();
        if(!slot.tryAcquire()) return ResponseEntity.status(429).build();
        try {
            byte[] body=request.getInputStream().readNBytes(MAX_BYTES+1);
            if(body.length>MAX_BYTES) return ResponseEntity.status(413).build();
            Monthly statement;
            try { statement=mapper.readValue(body,Monthly.class); }
            catch(com.fasterxml.jackson.core.JsonProcessingException invalid) { return ResponseEntity.badRequest().build(); }
            if(statement==null || !validator.validate(statement).isEmpty()) return ResponseEntity.badRequest().build();
            boolean pdf=format.equals("pdf");
            return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .contentType(pdf?MediaType.APPLICATION_PDF:MediaType.parseMediaType("application/vnd.ms-excel"))
                .body(pdf?StatementFiles.pdf(statement):StatementFiles.excel(statement));
        } finally {slot.release();}
    }
}
