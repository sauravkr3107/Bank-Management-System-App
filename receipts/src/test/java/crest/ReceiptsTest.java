package crest;

import java.time.Instant;
import java.util.UUID;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ReceiptsTest {
    String key="k".repeat(32);
    Receipts service=new Receipts(key);
    Receipts.Receipt data=new Receipts.Receipt("BEDD",UUID.randomUUID(),"Test",-12345678,Instant.parse("2026-12-31T20:00:00Z"));

    @Test void rendersDebitWithIndianGroupingAndIstRollover() throws Exception {
        var bytes=service.receipt("Bearer "+key,null,data).getBody();
        try(var pdf=Loader.loadPDF(bytes)) {
            var text=new PDFTextStripper().getText(pdf);
            assertTrue(text.contains("Debit") && text.contains("INR 1,23,456.78"));
            assertTrue(text.contains("01 Jan 2027, 01:30:00 IST"));
            assertTrue(text.contains(data.id().toString()));
        }
    }
    @Test void rejectsBrowserAndMissingKey() throws Exception {
        assertEquals(403,service.receipt("",null,data).getStatusCode().value());
        assertEquals(403,service.receipt("Bearer "+key,"http://localhost",data).getStatusCode().value());
    }
}
