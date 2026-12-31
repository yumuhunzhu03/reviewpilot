package com.yumu.reviewpilot.config;

import java.util.regex.Pattern;

public final class SecretRedactor {
    public static final String MARKER="[REDACTED-CREDENTIAL***]";
    private static final String KEY="(?:[A-Za-z][A-Za-z0-9_-]*[_-])?(?:api[_-]?key|secret[_-]?access[_-]?key|secret[_-]?key|access[_-]?token|auth[_-]?token|password|passwd|pwd|client[_-]?secret|db[_-]?password|webhook[_-]?secret|credentials?|token|secret)";
    private static final Pattern ASSIGN=Pattern.compile("(?i)(\\b"+KEY+"\\b[\"']?\\s*[:=]\\s*|\\bENV\\s+"+KEY+"\\b\\s+)");
    private static final Pattern BLOCK_HEADER=Pattern.compile("(?i)^\\s*"+KEY+"\\s*:\\s*[|>][+-]?[1-9]?(?:\\s*#.*)?$");
    private static final Pattern TOKEN=Pattern.compile("(?i)\\b(?:gh[pousr]_[A-Za-z0-9_]{20,}|github_pat_[A-Za-z0-9_]{20,}|AKIA[0-9A-Z]{16}|ASIA[0-9A-Z]{16}|sk-[A-Za-z0-9_-]{16,})\\b");
    private static final Pattern BEARER=Pattern.compile("(?i)(\\bBearer\\s+)[A-Za-z0-9._~+/=-]{16,}");
    private static final Pattern KEY_START=Pattern.compile("-----BEGIN [A-Z0-9 ]*PRIVATE KEY-----");
    private static final Pattern KEY_END=Pattern.compile("-----END [A-Z0-9 ]*PRIVATE KEY-----");
    // Only complete, explicit environment lookups are exempt, never fallback values.
    private static final String ENV_NAME="[A-Za-z_][A-Za-z0-9_]*";
    private static final Pattern SAFE_REFERENCE=Pattern.compile(
            "(?:\\$\\{"+ENV_NAME+"\\}|\\$"+ENV_NAME+"|(?:System\\.getenv|os\\.getenv)\\([\"']"+ENV_NAME+"[\"']\\)|process\\.env\\."+ENV_NAME+"|os\\.environ\\[[\"']"+ENV_NAME+"[\"']\\]|null|None|undefined)(?=\\s*(?:[;,}]|$))");
    private static final Pattern SAFE_QUOTED_REFERENCE=Pattern.compile("\\$\\{"+ENV_NAME+"\\}");
    private SecretRedactor() {}
    public static String redact(String text) {
        if(text==null)return null;
        StringBuilder out=new StringBuilder();
        boolean pem=false; int blockIndent=-1; String[] lines=text.split("\\n",-1);
        for(int i=0;i<lines.length;i++){
            String line=lines[i];
            boolean structural=line.startsWith("diff --git ")||line.startsWith("@@ ")||line.startsWith("--- ")||line.startsWith("+++ ");
            int prefix=!line.isEmpty()&&"+- ".indexOf(line.charAt(0))>=0?1:0;
            String payload=line.substring(prefix);
            int indent=payload.length()-payload.stripLeading().length();
            if(blockIndent>=0&&!structural&&!payload.isBlank()){
                if(indent>blockIndent){
                    out.append(line,0,prefix).append(MARKER);
                    if(i<lines.length-1)out.append('\n');
                    continue;
                }
                blockIndent=-1;
            }
            if(!structural&&BLOCK_HEADER.matcher(payload).matches())blockIndent=indent;
            boolean starts=KEY_START.matcher(line).find(), ends=KEY_END.matcher(line).find();
            if(starts||pem){
                if(line.startsWith("diff --git ")||line.startsWith("@@ ")||line.startsWith("--- ")||line.startsWith("+++ ")) {out.append(redactLine(line));}
                else {
                    if(!line.isEmpty()&&"+- ".indexOf(line.charAt(0))>=0)out.append(line.charAt(0));
                    out.append(MARKER);
                }
                pem=!ends;
            } else out.append(redactLine(line));
            if(i<lines.length-1)out.append('\n');
        }
        return out.toString();
    }
    public static String cap(String text,int max){String clean=redact(text);return clean==null||clean.length()<=max?clean:clean.substring(0,max);}
    private static String redactLine(String s) {
        var m=ASSIGN.matcher(s);
        StringBuilder out=new StringBuilder();
        int cursor=0;
        while(m.find(cursor)){
            int start=m.end();
            out.append(s,cursor,start);
            if(start==s.length()){cursor=start;break;}
            // A second pass must leave already redacted values unchanged.
            if(s.startsWith(MARKER,start)){
                out.append(MARKER);cursor=start+MARKER.length();continue;
            }
            char first=s.charAt(start);
            if(first=='"'||first=='\''){
                int end=start+1;
                while(end<s.length()&&s.charAt(end)!=first){
                    if(s.charAt(end)=='\\'&&end+1<s.length())end++;
                    end++;
                }
                boolean closed=end<s.length();
                String value=s.substring(start+1,end);
                int after=closed?end+1:end;
                int next=after;
                while(next<s.length()&&Character.isWhitespace(s.charAt(next)))next++;
                boolean complete=closed&&(next==s.length()||",;})]#".indexOf(s.charAt(next))>=0||s.startsWith("//",next));
                if(complete&&(value.equals(MARKER)||value.isEmpty()||SAFE_QUOTED_REFERENCE.matcher(value).matches())){
                    out.append(s,start,after);cursor=after;continue;
                }
                // Shell/YAML concatenation or malformed quoting may contain a second
                // literal segment; mask the remainder if the quote is not a complete value.
                if(!complete)after=s.length();
                out.append(first).append(MARKER).append(first);
                cursor=after;continue;
            }
            var safe=SAFE_REFERENCE.matcher(s).region(start,s.length());
            if(safe.lookingAt()){
                out.append(s,start,safe.end());cursor=safe.end();continue;
            }
            // Unquoted values are ambiguous (shell, dotenv, YAML, command arguments).
            // Fail closed instead of assuming an identifier or expression is harmless.
            out.append(MARKER);cursor=s.length();break;
        }
        out.append(s,cursor,s.length());
        return BEARER.matcher(TOKEN.matcher(out.toString()).replaceAll(MARKER)).replaceAll("$1"+MARKER);
    }
}
