package com.yumu.reviewpilot.diff;

import com.yumu.reviewpilot.domain.ChangeType;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * Parser for git-style unified diffs.
 *
 * <p>The parser deliberately keeps exact old/new line numbers. Later review
 * stages use them to reject LLM findings that point at lines which do not
 * exist in the submitted change.
 */
@Component
public class DiffParser {

    private static final Pattern GIT_HEADER = Pattern.compile("^diff --git (\"(?:[^\"\\\\]|\\\\.)*\"|a/.+?) (\"(?:[^\"\\\\]|\\\\.)*\"|b/.+)$");
    private static final Pattern HUNK_HEADER = Pattern.compile(
            "^@@ -(\\d+)(?:,(\\d+))? \\+(\\d+)(?:,(\\d+))? @@(.*)$");

    public ParsedDiff parse(String diffText) {
        if (diffText == null || diffText.isBlank()) {
            throw new DiffParseException("Diff text is empty");
        }

        List<FileBuilder> files = new ArrayList<>();
        FileBuilder currentFile = null;
        HunkBuilder currentHunk = null;

        String[] lines = diffText.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1);
        if(lines.length>20_001)throw new DiffLimitException("Diff exceeds 20000 lines");
        for (int i = 0; i < lines.length; i++) {
            String rawLine = lines[i];
            if (i == lines.length - 1 && rawLine.isEmpty()) {
                continue;
            }
            Matcher gitMatcher = GIT_HEADER.matcher(rawLine);
            if (gitMatcher.matches()) {
                finishHunk(currentFile, currentHunk);
                currentHunk = null;
                currentFile = new FileBuilder();
                currentFile.oldPath = normalizePath(gitMatcher.group(1),"a/");
                currentFile.newPath = normalizePath(gitMatcher.group(2),"b/");
                files.add(currentFile);
                continue;
            }

            if (rawLine.startsWith("diff --git "))throw new DiffParseException("Unsupported git file header");
            if (rawLine.startsWith("--- ") && (currentFile == null || currentHunk == null)) {
                if (currentFile == null || !currentFile.hunks.isEmpty()) {
                    currentFile = new FileBuilder();
                    files.add(currentFile);
                }
                currentFile.oldPath = normalizePath(rawLine.substring(4).trim(), "a/");
                continue;
            }
            if (rawLine.startsWith("+++ ") && currentFile != null && currentHunk == null) {
                currentFile.newPath = normalizePath(rawLine.substring(4).trim(), "b/");
                continue;
            }

            if (currentFile == null) {
                continue;
            }

            if (rawLine.startsWith("new file mode")) {
                currentFile.oldPath = null;
                continue;
            }
            if (rawLine.startsWith("deleted file mode")) {
                currentFile.newPath = null;
                continue;
            }
            if (rawLine.startsWith("rename from ")) {
                currentFile.oldPath = normalizePath(rawLine.substring("rename from ".length()).trim(),"");
                currentFile.renamed = true;
                continue;
            }
            if (rawLine.startsWith("rename to ")) {
                currentFile.newPath = normalizePath(rawLine.substring("rename to ".length()).trim(),"");
                currentFile.renamed = true;
                continue;
            }
            if (rawLine.startsWith("Binary files ") || rawLine.equals("GIT binary patch")) {
                currentFile.binary = true;
                continue;
            }

            Matcher hunkMatcher = HUNK_HEADER.matcher(rawLine);
            if (hunkMatcher.matches()) {
                finishHunk(currentFile, currentHunk);
                currentHunk = new HunkBuilder(
                        boundedNumber(hunkMatcher.group(1)),
                        parseCount(hunkMatcher.group(2)),
                        boundedNumber(hunkMatcher.group(3)),
                        parseCount(hunkMatcher.group(4)),
                        rawLine);
                if(!currentHunk.hasRemaining()){finishHunk(currentFile,currentHunk);currentHunk=null;}
                continue;
            }

            if (currentHunk != null && currentHunk.hasRemaining()) {
                if (rawLine.startsWith("\\")) {
                    continue;
                }
                currentHunk.add(rawLine);
                if (!currentHunk.hasRemaining()) {
                    finishHunk(currentFile, currentHunk);
                    currentHunk = null;
                }
            }
        }

        finishHunk(currentFile, currentHunk);

        if (files.isEmpty()) {
            throw new DiffParseException("No file changes found in diff");
        }
        if(files.size()>1000)throw new DiffLimitException("Diff exceeds 1000 files");
        return new ParsedDiff(files.stream().map(FileBuilder::build).toList());
    }

    private static int parseCount(String value) {
        return value == null ? 1 : boundedNumber(value);
    }

    private static int boundedNumber(String value){
        try{int n=Integer.parseInt(value);if(n<0||n>100_000_000)throw new NumberFormatException();return n;}
        catch(NumberFormatException e){throw new DiffParseException("Diff line number or count out of range");}
    }
    private static String normalizePath(String path,String prefix) {
        String cleaned=path;
        if(!cleaned.startsWith("\"")){
            int tab=cleaned.indexOf('\t');
            if(tab>=0)cleaned=cleaned.substring(0,tab);
        }else{
            int end=1;
            while(end<cleaned.length()){
                if(cleaned.charAt(end)=='\\'){end+=2;continue;}
                if(cleaned.charAt(end)=='"')break;
                end++;
            }
            if(end>=cleaned.length())throw new DiffParseException("Unclosed quoted path");
            cleaned=decodeQuoted(cleaned.substring(1,end));
        }
        if(cleaned.equals("/dev/null"))return null;
        if(!prefix.isEmpty()&&cleaned.startsWith(prefix))cleaned=cleaned.substring(prefix.length());
        if(cleaned.isEmpty()||cleaned.length()>1024||cleaned.startsWith("/")||java.util.Arrays.asList(cleaned.split("/")).contains("..")||cleaned.chars().anyMatch(c->c<32||c==127))throw new DiffParseException("Invalid or unsupported file path");
        return cleaned;
    }
    private static String decodeQuoted(String encoded){
        java.io.ByteArrayOutputStream out=new java.io.ByteArrayOutputStream();
        for(int i=0;i<encoded.length();){
            if(encoded.charAt(i)!='\\'){int cp=encoded.codePointAt(i);out.writeBytes(new String(Character.toChars(cp)).getBytes(java.nio.charset.StandardCharsets.UTF_8));i+=Character.charCount(cp);continue;}
            i++;
            if(i>=encoded.length())throw new DiffParseException("Incomplete path escape");
            char c=encoded.charAt(i++);
            if(c>='0'&&c<='7'){
                int n=c-'0';int count=1;while(count<3&&i<encoded.length()&&encoded.charAt(i)>='0'&&encoded.charAt(i)<='7'){n=n*8+encoded.charAt(i++)-'0';count++;}
                if(count!=3||n>255)throw new DiffParseException("Invalid octal path escape");
                out.write(n);
            }else{
                int n=switch(c){case 'a'->7;case 'b'->8;case 't'->9;case 'n'->10;case 'v'->11;case 'f'->12;case 'r'->13;case '\\'->92;case '"'->34;default->-1;};
                if(n<0)throw new DiffParseException("Invalid quoted path escape");out.write(n);
            }
        }
        try{return java.nio.charset.StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(out.toByteArray())).toString();}
        catch(java.nio.charset.CharacterCodingException e){throw new DiffParseException("Path is not valid UTF-8");}
    }

    private static void finishHunk(FileBuilder file, HunkBuilder hunk) {
        if (file == null || hunk == null) {
            return;
        }
        hunk.validate();
        file.hunks.add(hunk.build());
    }

    private static final class FileBuilder {
        private String oldPath;
        private String newPath;
        private boolean renamed;
        private boolean binary;
        private final List<ParsedHunk> hunks = new ArrayList<>();

        private ParsedFile build() {
            if(oldPath==null&&newPath==null)throw new DiffParseException("File paths missing");
            ChangeType type;
            if (binary) {
                type = ChangeType.BINARY;
            } else if (oldPath == null) {
                type = ChangeType.ADDED;
            } else if (newPath == null) {
                type = ChangeType.DELETED;
            } else if (renamed || !oldPath.equals(newPath)) {
                type = ChangeType.RENAMED;
            } else {
                type = ChangeType.MODIFIED;
            }
            return new ParsedFile(oldPath, newPath, type, binary, hunks);
        }
    }

    private static final class HunkBuilder {
        private final int oldStart;
        private final int oldCount;
        private final int newStart;
        private final int newCount;
        private final String header;
        private final List<ParsedLine> lines = new ArrayList<>();
        private int nextOldLine;
        private int nextNewLine;
        private int consumedOld;
        private int consumedNew;

        private HunkBuilder(int oldStart, int oldCount, int newStart, int newCount, String header) {
            this.oldStart = oldStart;
            this.oldCount = oldCount;
            this.newStart = newStart;
            this.newCount = newCount;
            this.header = header;
            this.nextOldLine = oldStart;
            this.nextNewLine = newStart;
        }

        private boolean hasRemaining() {
            return consumedOld < oldCount || consumedNew < newCount;
        }

        private void add(String rawLine) {
            if (rawLine.startsWith("+")) {
                lines.add(new ParsedLine(LineType.ADDED, null, nextNewLine++, rawLine.substring(1)));
                consumedNew++;
            } else if (rawLine.startsWith("-")) {
                lines.add(new ParsedLine(LineType.DELETED, nextOldLine++, null, rawLine.substring(1)));
                consumedOld++;
            } else if (rawLine.startsWith(" ") || rawLine.isEmpty()) {
                String content = rawLine.isEmpty() ? "" : rawLine.substring(1);
                lines.add(new ParsedLine(LineType.CONTEXT, nextOldLine++, nextNewLine++, content));
                consumedOld++;
                consumedNew++;
            } else {
                throw new DiffParseException("Unexpected diff line inside hunk");
            }
            if (consumedOld > oldCount || consumedNew > newCount) {
                throw new DiffParseException("Hunk line count exceeds header: " + header);
            }
        }

        private void validate() {
            if (consumedOld != oldCount || consumedNew != newCount) {
                throw new DiffParseException("Incomplete hunk: " + header);
            }
        }

        private ParsedHunk build() {
            return new ParsedHunk(oldStart, oldCount, newStart, newCount, header, lines);
        }
    }
}
