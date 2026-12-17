package crest;

import java.io.*;
import java.math.BigDecimal;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import org.apache.pdfbox.pdmodel.*;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.*;
import org.apache.poi.hssf.usermodel.HSSFWorkbook;
import org.apache.poi.ss.usermodel.*;
import crest.Reports.Monthly;

final class StatementFiles {
    private static final DateTimeFormatter DATE=DateTimeFormatter.ofPattern("dd MMM yyyy HH:mm",Locale.ENGLISH)
        .withZone(java.time.ZoneId.of("Asia/Kolkata"));

    private static String title(Monthly s) {
        return "Crest Bank   /   Savings **** "+s.account()+"   /   "+s.month()+"   /   INR";
    }

    static byte[] excel(Monthly s) throws IOException {
        try (var book=new HSSFWorkbook();var out=new ByteArrayOutputStream()) {
            var sheet=book.createSheet("Statement");
            int[] widths={23,32,20,20,42,48};
            for (int i=0;i<widths.length;i++) sheet.setColumnWidth(i,widths[i]*256);
            sheet.createRow(0).createCell(0).setCellValue(title(s));
            var money=book.createCellStyle();
            money.setDataFormat(book.createDataFormat().getFormat("#,##0.00;[Red]-#,##0.00"));
            var headers=sheet.createRow(1);
            for (String label:new String[]{"Date (IST)","Counterparty","Amount (INR)","Balance (INR)","Reference","Note"})
                headers.createCell(headers.getPhysicalNumberOfCells()).setCellValue(label);
            sheet.createFreezePane(0,2);
            var first=sheet.createRow(2);
            first.createCell(0).setCellValue("Opening balance");
            long balance=s.opening();
            amount(first,3,balance,money);
            int index=3;
            for (var entry:s.entries()) {
                var row=sheet.createRow(index++);
                row.createCell(0).setCellValue(DATE.format(entry.date()));
                row.createCell(1).setCellValue(entry.party());
                amount(row,2,entry.paise(),money);
                balance+=entry.paise();
                amount(row,3,balance,money);
                row.createCell(4).setCellValue(entry.id().toString());
                row.createCell(5).setCellValue(entry.memo());
            }
            var last=sheet.createRow(index);
            last.createCell(0).setCellValue("Closing balance");
            amount(last,3,balance,money);
            book.write(out);
            return out.toByteArray();
        }
    }

    private static void amount(Row row,int index,long paise,CellStyle style) {
        var cell=row.createCell(index);
        cell.setCellValue(paise/100.0);
        cell.setCellStyle(style);
    }

    private static String inr(long paise) { return BigDecimal.valueOf(paise,2).toPlainString(); }

    static byte[] pdf(Monthly s) throws IOException {
        try (var doc=new PDDocument();var out=new ByteArrayOutputStream()) {
            var font=new PDType1Font(Standard14Fonts.FontName.COURIER);
            int pages=Math.max(1,(s.entries().size()+19)/20);
            long closing=s.closing();
            long balance=s.opening();
            for (int page=0;page<pages;page++) {
                var paper=new PDPage(PDRectangle.A4);
                doc.addPage(paper);
                try (var stream=new PDPageContentStream(doc,paper)) {
                    stream.beginText();
                    stream.newLineAtOffset(30,797);
                    stream.setNonStrokingColor(0f,0.35f,0.32f);
                    stream.setFont(font,14);
                    stream.showText(title(s));
                    stream.setFont(font,10);
                    stream.newLineAtOffset(0,-26);
                    stream.showText("Opening: "+inr(s.opening())+"    Closing: "+inr(closing)+"    Page "+(page+1)+" of "+pages);
                    stream.newLineAtOffset(0,-30);
                    stream.showText(columns("Date (IST)","Counterparty","Amount","Balance"));
                    stream.setNonStrokingColor(0.1f,0.16f,0.19f);
                    for (var e:s.entries().subList(page*20,Math.min(page*20+20,s.entries().size()))) {
                        balance+=e.paise();
                        stream.newLineAtOffset(0,-22);
                        stream.setFont(font,10);
                        stream.showText(columns(DATE.format(e.date()),ascii(e.party()),inr(e.paise()),inr(balance)));
                        stream.newLineAtOffset(0,-11);
                        stream.setFont(font,8);
                        stream.showText("Ref: "+e.id()+"   "+String.format(Locale.ROOT,"%.60s",ascii(e.memo())));
                    }
                    stream.endText();
                }
            }
            doc.save(out);
            return out.toByteArray();
        }
    }

    private static String ascii(String value) { return value.replaceAll("[^ -~]","?"); }
    private static String columns(String date,String name,String amount,String balance) {
        return String.format(Locale.ROOT,"%-19s %-28.28s %16s %20s",date,name,amount,balance);
    }
}
