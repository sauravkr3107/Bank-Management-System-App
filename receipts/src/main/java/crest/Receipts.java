package crest;

import java.io.*;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import org.apache.pdfbox.pdmodel.*;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

@SpringBootApplication
@RestController
public class Receipts {
    public static void main(String[] args) { SpringApplication.run(Receipts.class,args); }
    private final byte[] bearer;
    private static final DateTimeFormatter DATE=DateTimeFormatter.ofPattern("dd MMM yyyy, HH:mm:ss 'IST'",Locale.ENGLISH)
        .withZone(ZoneId.of("Asia/Kolkata"));

    Receipts(@Value("${RECEIPTS_KEY}") String key) {
        if(key.length()<32) throw new IllegalArgumentException("Set a dedicated receipts key");
        bearer=("Bearer "+key).getBytes(StandardCharsets.UTF_8);
    }
    record Receipt(String account,UUID id,String party,long paise,Instant date) {}

    @PostMapping("/receipt")
    ResponseEntity<byte[]> receipt(@RequestHeader(value="Authorization",defaultValue="") String auth,
            @RequestHeader(value="Origin",required=false) String origin,@RequestBody Receipt data) throws IOException {
        if(origin!=null || !MessageDigest.isEqual(bearer,auth.getBytes(StandardCharsets.UTF_8)))
            return ResponseEntity.status(403).build();
        if(data.account==null || !data.account.matches("[A-F0-9]{4}") || data.id==null || data.date==null ||
            data.party==null || data.party.length()>160 || data.paise==0) return ResponseEntity.badRequest().build();
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF).cacheControl(CacheControl.noStore()).body(pdf(data));
    }

    private static String amount(long paise) {
        String value=BigDecimal.valueOf(paise,2).abs().toPlainString();
        var grouped=new StringBuilder(value);
        for(int i=value.indexOf('.')-3;i>0;i-=2) grouped.insert(i,',');
        return "INR "+grouped;
    }
    private static byte[] pdf(Receipt r) throws IOException {
        try(var doc=new PDDocument();var out=new ByteArrayOutputStream()) {
            doc.setDocumentId(r.id.getMostSignificantBits());
            var page=new PDPage(new PDRectangle(460,370));
            doc.addPage(page);
            try(var s=new PDPageContentStream(doc,page)) {
                var bold=new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);
                var mono=new PDType1Font(Standard14Fonts.FontName.COURIER);
                s.setNonStrokingColor(0f,.28f,.27f);
                s.addRect(0,295,460,75);s.fill();
                s.beginText();
                s.setNonStrokingColor(1f,1f,1f);
                s.newLineAtOffset(30,326);s.setFont(bold,18);s.showText("Crest Bank   /   Transaction receipt");
                s.setNonStrokingColor(0f,.28f,.27f);
                s.newLineAtOffset(0,-75);s.setFont(bold,19);
                s.showText((r.paise>0?"Credit   ":"Debit   ")+amount(r.paise));
                s.setFont(mono,11);
                for(String field:List.of("Savings      **** "+r.account,"Posted       "+DATE.format(r.date),"Reference    "+r.id)) {
                    s.newLineAtOffset(0,-28);s.showText(field);
                }
                String party=r.party.replaceAll("[^ -~]","?");
                for(int i=0;i<party.length();i+=46) {
                    s.newLineAtOffset(0,i==0?-28:-14);
                    s.showText((i==0?"Party        ":"             ")+party.substring(i,Math.min(i+46,party.length())));
                }
                s.endText();
                s.beginText();s.setFont(bold,10);s.newLineAtOffset(30,25);
                s.showText("Local simulation only. No real money transferred.");s.endText();
            }
            doc.save(out);
            return out.toByteArray();
        }
    }
}
