package com.baobab.server.imports;

import com.baobab.core.exception.BaobabValidationException;
import java.util.Collections;
import java.util.function.UnaryOperator;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.List;
import static org.assertj.core.api.Assertions.*;

class ImportFileReaderTest {
    private final ImportFileReader reader=new ImportFileReader();
    @Test void quotedCsvPreservesNewlinesZeroesAndEscapedQuotes() throws Exception {
        var sheet=read("code,description\r\n0012,\"first\nsecond \"\"quote\"\"\"\r\n");
        assertThat(sheet.rows().get(0).cells()).containsExactly("0012","first\nsecond \"quote\"");
        assertThat(sheet.rows().get(0).number()).isEqualTo(2);
    }
    @Test void rejectsMalformedRowsDuplicateHeadersAndUnclosedQuotes() {
        for(String text:List.of("name,name\na,b", "name\na,b", "name\n\"unfinished")) assertThatThrownBy(()->read(text)).isInstanceOf(RuntimeException.class);
    }
    @Test void rejectsOversizedColumnsAndCells() {
        assertThatThrownBy(()->read("name\n"+"a".repeat(32769))).hasMessageContaining("Cell");
        assertThatThrownBy(()->read(String.join(",",Collections.nCopies(129,"col"))+"\nrow")).hasMessageContaining("columns");
    }
    @Test void rejectsInvalidUtf8AndWorkbookRelationships() {
        assertThatThrownBy(()->reader.read(new ByteArrayInputStream(new byte[]{(byte)0xff}),"data.csv",null,",")).hasMessageContaining("UTF-8");
        assertThatThrownBy(()->reader.read(new ByteArrayInputStream(new byte[]{1,2,3}),"data.xlsx",null,",")).hasMessageContaining("Incomplete");
    }
    @Test void readsExcelTextWithoutLosingCodesAndValidatesWorksheetSelection() throws Exception {
        var bytes=ImportIntegrationTest.workbook(List.of(List.of("code"),List.of("00012")));
        assertThat(reader.read(new ByteArrayInputStream(bytes),"data.xlsx",null,",").rows().get(0).cells()).containsExactly("00012");
        assertThatThrownBy(()->reader.read(new ByteArrayInputStream(bytes),"data.xlsx","Missing",",")).hasMessageContaining("first worksheet");
    }
    @Test void downloadableCsvNeutralizesSpreadsheetFormulas() {
        assertThat(ImportController.quote("  =1+1")).isEqualTo("\"'  =1+1\"");
        assertThat(ImportController.quote("ordinary, value")).isEqualTo("\"ordinary, value\"");
    }
    @Test void rejectsFormulaCellsExternalSheetsAndXmlEntities() throws Exception {
        byte[] workbook=ImportIntegrationTest.workbook(List.of(List.of("subject"),List.of("Example")));
        byte[] formula=change(workbook,"xl/worksheets/sheet1.xml",xml->xml.replace("<is><t>Example</t></is>","<f>1+1</f><v>2</v>"));
        assertThatThrownBy(()->reader.read(new ByteArrayInputStream(formula),"data.xlsx",null,",")).hasMessageContaining("Formula");
        byte[] external=change(workbook,"xl/_rels/workbook.xml.rels",xml->xml.replace("Target=\"worksheets/sheet1.xml\"","Target=\"https://example.org/data.xml\" TargetMode=\"External\""));
        assertThatThrownBy(()->reader.read(new ByteArrayInputStream(external),"data.xlsx",null,",")).hasMessageContaining("relationship");
        byte[] entities=change(workbook,"xl/workbook.xml",xml->"<!"+"DOC"+"TYPE workbook [<!ENTITY external SYSTEM 'file:///not-readable'>]>"+xml);
        assertThatThrownBy(()->reader.read(new ByteArrayInputStream(entities),"data.xlsx",null,",")).isInstanceOf(BaobabValidationException.class);
    }
    @Test void streamsFiveThousandRowsBeforeReachingEndOfFile() throws Exception {
        StringBuilder text=new StringBuilder("subject,description\n");
        for(int i=0;i<5000;i++)text.append("Task ").append(i).append(',').append("x".repeat(512)).append('\n');
        var input=new ByteArrayInputStream(text.toString().getBytes(StandardCharsets.UTF_8));
        int[] seen={0};boolean[] unreadAtFirst={false};
        var result=reader.stream(input,"large.csv",row->{if(seen[0]++==0)unreadAtFirst[0]=input.available()>0;});
        assertThat(result.rows()).isEqualTo(5000);assertThat(seen[0]).isEqualTo(5000);assertThat(unreadAtFirst[0]).isTrue();
    }
    private static byte[] change(byte[] bytes,String path,UnaryOperator<String> transform) throws Exception {
        var output=new ByteArrayOutputStream();
        try(var input=new ZipInputStream(new ByteArrayInputStream(bytes));var zip=new ZipOutputStream(output)) {
            for(var entry=input.getNextEntry();entry!=null;entry=input.getNextEntry()) {
                byte[] data=input.readAllBytes();
                if(entry.getName().equals(path)) data=transform.apply(new String(data,StandardCharsets.UTF_8)).getBytes(StandardCharsets.UTF_8);
                zip.putNextEntry(new ZipEntry(entry.getName()));zip.write(data);zip.closeEntry();
            }
        }return output.toByteArray();
    }
    private ImportFileReader.Sheet read(String text) throws Exception {return reader.read(new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)),"rows.csv",null,",");}
}
