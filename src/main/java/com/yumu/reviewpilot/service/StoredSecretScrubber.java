package com.yumu.reviewpilot.service;
import com.yumu.reviewpilot.config.SecretRedactor;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
@Component
public class StoredSecretScrubber implements ApplicationRunner {
    private final JdbcTemplate jdbc;
    private volatile boolean ready;
    public boolean isReady(){return ready;}
    public StoredSecretScrubber(JdbcTemplate jdbc){this.jdbc=jdbc;}
    public void run(ApplicationArguments ignored) {
        ready=false;
        scrub("review_job", "id", new String[]{"diff_text","source_ref","error_message","pull_request_title","comment_preview","writeback_error"});
        scrub("review_file","id",new String[]{"old_path","new_path"});
        scrub("finding","id",new String[]{"file_path","title","message","evidence","suggestion"});
        scrub("llm_call_log","id",new String[]{"error_message","model"});
        scrub("webhook_delivery","delivery_id",new String[]{"error_message"});
        ready=true;
    }
    private static String readClob(java.sql.Clob c) {try {return c.getSubString(1, Math.toIntExact(c.length()));}catch(java.sql.SQLException e){throw new IllegalStateException("Unable to sanitize stored review",e);}}
    private void scrub(String table,String key,String[] columns){
        // Names are compile-time constants; values remain bound.
        int pageSize=table.equals("review_job")?4:100;
        for(int offset=0;;offset+=pageSize){
            var rows=jdbc.queryForList("SELECT "+key+","+String.join(",",columns)+" FROM "+table+" ORDER BY "+key+" LIMIT "+pageSize+" OFFSET ?",offset);
            if(rows.isEmpty())break;
            for(var row:rows){
                Object id=row.get(key);
                for(String column:columns){
                    Object raw=row.get(column);
                    String value=raw instanceof java.sql.Clob clob?readClob(clob):(String)raw;
                    int max=switch(column){case "source_ref","pull_request_title"->512;case "file_path","old_path","new_path"->1024;case "title"->255;case "model"->128;case "message"->2000;case "evidence","suggestion","writeback_error"->1000;case "error_message"->table.equals("review_job")?2000:1000;default->Integer.MAX_VALUE;};
                    String clean=SecretRedactor.cap(value,max);
                    if(value!=null&&!value.equals(clean)) jdbc.update("UPDATE "+table+" SET "+column+"=? WHERE "+key+"=? AND "+column+"=?",clean,id,value);
                }
            }
        }
    }
}
