package com.baobab.server.imports;

import com.baobab.core.exception.BaobabValidationException;
import java.util.zip.ZipException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import javax.xml.stream.*;
import java.io.*;
import java.nio.charset.*;
import java.nio.file.*;
import java.time.LocalDate;
import java.util.*;
import java.util.function.Consumer;
import java.util.zip.ZipFile;

/** Streaming CSV and XLSX readers. Worksheet rows and shared strings never accumulate on the heap. */
@Component
public class ImportFileReader {
    public static final int MAX_BYTES=5*1024*1024, MAX_ROWS=5000, MAX_COLUMNS=128, MAX_CELL=32768;
    private static final int MAX_EXPANDED=32*1024*1024;
    @Value("${baobab.imports.temp-directory:.baobab/import-temp}") private String tempDirectory=".baobab/import-temp";
    public record SourceRow(int number,List<String> cells) {}
    public record Sheet(List<String> headers,List<SourceRow> rows) {}
    public record Summary(List<String> headers,int rows) {}

    /** Small-file/test convenience. Production calls stream with a bounded database batch sink. */
    public Sheet read(InputStream input,String name,String sheet,String delimiter) throws Exception {
        if(sheet!=null && !sheet.isBlank()) throw bad("Imports use the first worksheet");
        if(delimiter!=null && !delimiter.equals(",")) throw bad("CSV must be comma-separated");
        var rows=new ArrayList<SourceRow>();var summary=stream(input,name,rows::add);
        return new Sheet(summary.headers(),rows);
    }
    public Summary stream(InputStream input,String name,Consumer<SourceRow> consumer) throws Exception {
        var sink=new Rows(consumer);
        var bounded=new Limited(input,MAX_BYTES,"File exceeds 5 MiB");
        if(name.toLowerCase(Locale.ROOT).endsWith(".csv")) csv(bounded,sink);
        else if(name.toLowerCase(Locale.ROOT).endsWith(".xlsx")) xlsx(bounded,sink);
        else throw bad("Choose a CSV or XLSX file");
        return sink.finish();
    }
    private static final class Rows {
        final Consumer<SourceRow> consumer; List<String> headers; int count;
        Rows(Consumer<SourceRow> consumer){this.consumer=consumer;}
        void accept(int number,List<String> source) {
            if(source.size()>MAX_COLUMNS) throw bad("File exceeds 128 columns");
            if(headers==null) {
                headers=source.stream().map(String::trim).toList();
                if(headers.isEmpty() || headers.stream().anyMatch(header -> header.isBlank() || header.length() > 255) || new HashSet<>(headers).size()!=headers.size()) throw bad("Column headers must be non-empty, unique and at most 255 characters");
                return;
            }
            if(source.stream().allMatch(String::isBlank)) return;
            if(++count>MAX_ROWS) throw bad("File exceeds 5000 rows");
            if(source.size()>headers.size()) throw bad("Row "+number+" has more cells than the header");
            var cells=new ArrayList<>(source);while(cells.size()<headers.size()) cells.add("");
            consumer.accept(new SourceRow(number,List.copyOf(cells)));
        }
        Summary finish(){if(headers==null || count==0)throw bad("The file needs a header and at least one data row");return new Summary(headers,count);}
    }
    private static void csv(InputStream input,Rows rows) throws IOException {
        var decoder=StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT);
        try(var reader=new PushbackReader(new BufferedReader(new InputStreamReader(input,decoder)),1)) {
            var cells=new ArrayList<String>();var cell=new StringBuilder();boolean quoted=false,closed=false,first=true;
            int line=1,start=1;
            for(int next=reader.read();next!=-1;next=reader.read()) {
                char c=(char)next;if(first){first=false;if(c=='\ufeff')continue;}
                if(quoted) {
                    if(c=='"') {int peek=reader.read();if(peek=='"')cell.append('"');else{quoted=false;closed=true;if(peek!=-1)reader.unread(peek);}}
                    else {cell.append(c);if(c=='\n')line++;}
                } else if(c=='"') {if(cell.length()!=0 || closed)throw bad("Invalid CSV quote at line "+line);quoted=true;}
                else if(c==',' || c=='\r' || c=='\n') {
                    cells.add(cell.toString());cell.setLength(0);closed=false;
                    if(cells.size()>MAX_COLUMNS)throw bad("Too many columns");
                    if(c!=',') {
                        rows.accept(start,cells);cells.clear();
                        if(c=='\r'){int peek=reader.read();if(peek!=-1 && peek!='\n')reader.unread(peek);}
                        line++;start=line;
                    }
                } else {if(closed)throw bad("Unexpected text after CSV quote at line "+line);cell.append(c);}
                if(cell.length()>MAX_CELL)throw bad("Cell exceeds 32768 characters");
            }
            if(quoted)throw bad("Unclosed CSV quote");
            if(!cells.isEmpty() || cell.length()>0 || closed){cells.add(cell.toString());rows.accept(start,cells);}
        } catch(CharacterCodingException invalid){throw bad("CSV must use UTF-8");}
    }
    private void xlsx(InputStream input,Rows sink) throws Exception {
        Path root=Path.of(tempDirectory);Files.createDirectories(root);
        Path archive=Files.createTempFile(root,"workbook-",".xlsx"),strings=Files.createTempFile(root,"strings-",".bin"),index=Files.createTempFile(root,"index-",".bin");
        try {
            Files.copy(input,archive,StandardCopyOption.REPLACE_EXISTING);
            try(var zip=new ZipFile(archive.toFile());var shared=new SharedStrings(strings,index)) {
                long expanded=0;var names=new HashSet<String>();var entries=zip.entries();
                while(entries.hasMoreElements()) {
                    var entry=entries.nextElement();
                    if(entry.getSize()<0 || entry.getSize()>MAX_EXPANDED-expanded)throw bad("Expanded workbook exceeds 32 MiB");
                    expanded+=entry.getSize();
                    if(!names.add(entry.getName()) || names.size()>512)throw bad("Duplicate or excessive workbook entries");
                    if(entry.getName().endsWith("vbaProject.bin"))throw bad("Macro workbooks are unsupported");
                }
                String[] firstSheet={null};boolean[] dates1904={false};int[] sheetCount={0};
                xml(zip,"xl/workbook.xml",r->{
                    if(start(r,"workbookPr"))dates1904[0]=Set.of("1","true").contains(attr(r,"date1904"));
                    if(start(r,"sheet")) {
                        if(++sheetCount[0]>32)throw bad("Workbook exceeds 32 sheets");
                        if(firstSheet[0]==null)for(int attribute=0;attribute<r.getAttributeCount();attribute++)
                            if(r.getAttributeLocalName(attribute).equals("id"))firstSheet[0]=r.getAttributeValue(attribute);
                    }
                });
                if(firstSheet[0]==null)throw bad("Workbook has no first worksheet");
                String[] target={null};
                xml(zip,"xl/_rels/workbook.xml.rels",r->{
                    if(start(r,"Relationship") && firstSheet[0].equals(attr(r,"Id"))) {
                        if("External".equals(attr(r,"TargetMode")))throw bad("Unsupported worksheet relationship");
                        String path=attr(r,"Target");target[0]=path.startsWith("/")?path.substring(1):"xl/"+path;
                    }
                });
                if(target[0]==null || target[0].contains("..") || !target[0].startsWith("xl/worksheets/"))throw bad("Unsupported worksheet relationship");
                Set<Integer> dateStyles=dateStyles(zip);
                if(zip.getEntry("xl/sharedStrings.xml")!=null) {
                    var text=new StringBuilder();boolean[] inText={false};
                    xml(zip,"xl/sharedStrings.xml",r->{
                        if(start(r,"si"))text.setLength(0);
                        if(start(r,"t"))inText[0]=true;
                        if(r.isCharacters() && inText[0])append(text,r.getText());
                        if(end(r,"t"))inText[0]=false;
                        if(end(r,"si"))shared.add(text.toString());
                    });
                }
                var cells=new ArrayList<String>();var used=new HashSet<Integer>();var value=new StringBuilder();
                String[] type={""},ref={""};int[] column={0},style={-1},row={0};boolean[] inValue={false};
                xml(zip,target[0],r->{
                    if(start(r,"row")){cells.clear();used.clear();row[0]=attr(r,"r").isEmpty()?row[0]+1:Integer.parseInt(attr(r,"r"));}
                    if(start(r,"c")) {
                        ref[0]=attr(r,"r");column[0]=column(ref[0]);
                        if(!used.add(column[0]))throw bad("Duplicate worksheet cell "+ref[0]);
                        type[0]=attr(r,"t");style[0]=attr(r,"s").isEmpty()?-1:Integer.parseInt(attr(r,"s"));value.setLength(0);
                    }
                    if(start(r,"f"))throw bad("Formula cell at "+ref[0]+"; paste values before importing");
                    if(start(r,"v") || start(r,"t"))inValue[0]=true;
                    if(r.isCharacters() && inValue[0])append(value,r.getText());
                    if(end(r,"v") || end(r,"t"))inValue[0]=false;
                    if(end(r,"c")) {
                        String text=value.toString();
                        if(type[0].equals("s"))text=shared.get(Integer.parseInt(text));
                        if(type[0].equals("e"))throw bad("Spreadsheet error at "+ref[0]);
                        if(dateStyles.contains(style[0]) && !text.isBlank()) {
                            double serial=Double.parseDouble(text);if(serial!=Math.floor(serial))throw bad("Use an ISO date/time text value at "+ref[0]);
                            text=(dates1904[0]?LocalDate.of(1904,1,1).plusDays((long)serial):LocalDate.of(1899,12,31).plusDays((long)serial-(serial>=60?1:0))).toString();
                        }
                        while(cells.size()<column[0])cells.add("");cells.set(column[0]-1,text);
                    }
                    if(end(r,"row"))sink.accept(row[0],cells);
                });
            }
        } catch (ZipException invalid) { throw bad("Incomplete or invalid XLSX workbook"); }
        finally {Files.deleteIfExists(archive);Files.deleteIfExists(strings);Files.deleteIfExists(index);}
    }
    private static int column(String ref) {
        int col=0;for(int i=0;i<ref.length() && Character.isLetter(ref.charAt(i));i++) {
            col=col*26+ref.charAt(i)-'A'+1;if(col>MAX_COLUMNS)throw bad("Unsupported worksheet column");
        }
        if(col<1)throw bad("Unsupported worksheet column");return col;
    }
    private static Set<Integer> dateStyles(ZipFile zip) throws Exception {
        var styles=new HashSet<Integer>();if(zip.getEntry("xl/styles.xml")==null)return styles;
        var formats=new HashMap<Integer,String>();boolean[] xfs={false};int[] style={0};
        xml(zip,"xl/styles.xml",r->{
            if(start(r,"numFmt")){if(formats.size()>=4096 || attr(r,"formatCode").length()>512)throw bad("Too many workbook formats");formats.put(Integer.parseInt(attr(r,"numFmtId")),attr(r,"formatCode"));}
            if(start(r,"cellXfs"))xfs[0]=true;
            if(end(r,"cellXfs"))xfs[0]=false;
            if(start(r,"xf") && xfs[0]) {
                if(style[0]>=4096)throw bad("Too many cell styles");int id=Integer.parseInt(attr(r,"numFmtId"));
                if((id>=14 && id<=22) || formats.getOrDefault(id,"").toLowerCase(Locale.ROOT).matches(".*[yd].*"))styles.add(style[0]);style[0]++;
            }
        });return styles;
    }
    @FunctionalInterface private interface XmlVisitor {void accept(XMLStreamReader reader) throws Exception;}
    private static void xml(ZipFile zip,String path,XmlVisitor visitor) throws Exception {
        var entry=zip.getEntry(path);if(entry==null)throw bad("Incomplete XLSX workbook");
        var factory=XMLInputFactory.newFactory();factory.setProperty(XMLInputFactory.SUPPORT_DTD,false);factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES,false);
        factory.setXMLResolver((publicId,systemId,baseUri,namespace)->{throw bad("External XML references are unsupported");});
        try(var input=new Limited(zip.getInputStream(entry),MAX_EXPANDED,"Expanded workbook exceeds 32 MiB")) {
            var reader=factory.createXMLStreamReader(input);int depth=0;
            try {while(reader.hasNext()){int event=reader.next();if(event==XMLStreamConstants.DTD)throw bad("XML declarations with entities are unsupported");if(reader.isStartElement() && ++depth>64)throw bad("Workbook XML is too deeply nested");visitor.accept(reader);if(reader.isEndElement())depth--;}}
            finally{reader.close();}
        }
    }
    private static boolean start(XMLStreamReader r,String name){return r.isStartElement() && r.getLocalName().equals(name);}
    private static boolean end(XMLStreamReader r,String name){return r.isEndElement() && r.getLocalName().equals(name);}
    private static String attr(XMLStreamReader r,String name){String value=r.getAttributeValue(null,name);return value==null?"":value;}
    private static void append(StringBuilder text,String value){if(text.length()+value.length()>MAX_CELL)throw bad("Cell exceeds 32768 characters");text.append(value);}
    private static final class SharedStrings implements AutoCloseable {
        final RandomAccessFile data,index;int count;
        SharedStrings(Path data,Path index) throws IOException{this.data=new RandomAccessFile(data.toFile(),"rw");this.index=new RandomAccessFile(index.toFile(),"rw");}
        void add(String value) throws IOException {
            if(++count>(MAX_ROWS+1)*MAX_COLUMNS)throw bad("Too many shared strings");
            byte[] bytes=value.getBytes(StandardCharsets.UTF_8);index.writeLong(data.getFilePointer());data.writeInt(bytes.length);data.write(bytes);
        }
        String get(int number) throws IOException {
            if(number<0 || number>=count)throw bad("Invalid shared string reference");index.seek((long)number*8);data.seek(index.readLong());int length=data.readInt();
            if(length<0 || length>MAX_CELL*4)throw bad("Shared string exceeds cell limit");byte[] bytes=new byte[length];data.readFully(bytes);return new String(bytes,StandardCharsets.UTF_8);
        }
        public void close() throws IOException{try{data.close();}finally{index.close();}}
    }
    private static final class Limited extends InputStream {
        final InputStream source;final long max;final String message;long count;
        Limited(InputStream source,long max,String message){this.source=source;this.max=max;this.message=message;}
        public int read() throws IOException{int value=source.read();if(value!=-1 && ++count>max)throw bad(message);return value;}
        public int read(byte[] bytes,int offset,int length)throws IOException{int size=source.read(bytes,offset,length);if(size>0 && (count+=size)>max)throw bad(message);return size;}
        public void close()throws IOException{source.close();}
    }
    private static BaobabValidationException bad(String message){return new BaobabValidationException(message);}
}
