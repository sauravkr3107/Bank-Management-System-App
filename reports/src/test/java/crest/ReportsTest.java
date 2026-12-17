package crest;

import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.*;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties="REPORTS_KEY=12345678901234567890123456789012")
@AutoConfigureMockMvc
class ReportsTest {
    @Autowired MockMvc mvc;
    static final String AUTH="Bearer 12345678901234567890123456789012";
    @Test void rejectsUnauthorizedOriginAndInvalidData() throws Exception {
        var request=post("/statements/pdf").contentType("application/json").content("{}");
        mvc.perform(request).andExpect(status().isForbidden());
        mvc.perform(request.header("Authorization",AUTH)).andExpect(status().isBadRequest());
        mvc.perform(request.header("Origin","https://example.com")).andExpect(status().isForbidden());
    }
    @Test void exportsReconcileAcrossPagesAndKeepNotesAsText() throws Exception {
        var rows=new ArrayList<String>();
        String id="";
        for(int i=0;i<21;i++){
            id=UUID.randomUUID().toString();
            rows.add("""
                {"id":"%s","party":"Market","memo":"=1+2","paise":125,"date":"2026-11-30T18:30:00Z"}
                """.formatted(id));
        }
        String json="""
            {"account":"ABCD","month":"2026-12","opening":125,"entries":[%s]}
            """.formatted(String.join(",",rows));
        try(var pdf=org.apache.pdfbox.Loader.loadPDF(export("pdf",json))) {
            assertEquals(2,pdf.getNumberOfPages());
            var content=new org.apache.pdfbox.text.PDFTextStripper().getText(pdf);
            assertTrue(content.contains("Closing: 27.50"));
            assertTrue(content.contains(id));
        }
        try(var xls=new org.apache.poi.hssf.usermodel.HSSFWorkbook(new java.io.ByteArrayInputStream(export("xls",json)))) {
            var sheet=xls.getSheetAt(0);
            assertEquals(27.5,sheet.getRow(sheet.getLastRowNum()).getCell(3).getNumericCellValue());
            assertEquals("01 Dec 2026 00:00",sheet.getRow(3).getCell(0).getStringCellValue());
            assertEquals("=1+2",sheet.getRow(3).getCell(5).getStringCellValue());
        }
    }
    byte[] export(String format,String json) throws Exception {
        return mvc.perform(post("/statements/"+format).contentType("application/json").header("Authorization",AUTH).content(json))
            .andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"))
            .andReturn().getResponse().getContentAsByteArray();
    }
}
