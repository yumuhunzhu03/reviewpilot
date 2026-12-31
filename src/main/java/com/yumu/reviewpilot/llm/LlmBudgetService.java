package com.yumu.reviewpilot.llm;
import com.yumu.reviewpilot.config.LlmBudgetProperties;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.concurrent.Semaphore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
@Service
public class LlmBudgetService {
    private final JdbcTemplate jdbc;
    private final LlmBudgetProperties limits;
    public LlmBudgetService(JdbcTemplate jdbc,LlmBudgetProperties limits) {
        this.jdbc=jdbc;this.limits=limits;
    }
    public int maxOutputTokens() {return limits.maxOutputTokens();}
    @Transactional(propagation=Propagation.REQUIRES_NEW)
    public String enter() {
        jdbc.queryForObject("SELECT id FROM llm_budget WHERE id=1 FOR UPDATE",Integer.class);
        var now=java.time.Instant.now();
        var free=jdbc.queryForList("SELECT slot_id FROM llm_slot WHERE slot_id<=? AND (owner IS NULL OR expires_at<?) ORDER BY slot_id LIMIT 1",Integer.class,limits.concurrency(),java.sql.Timestamp.from(now));
        if(free.isEmpty())return null;
        String token=java.util.UUID.randomUUID().toString();
        jdbc.update("UPDATE llm_slot SET owner=?,expires_at=? WHERE slot_id=?",token,java.sql.Timestamp.from(now.plusSeconds(1800)),free.getFirst());
        return token;
    }
    @Transactional(propagation=Propagation.REQUIRES_NEW)
    public void leave(String token){if(token!=null)jdbc.update("UPDATE llm_slot SET owner=NULL, expires_at=NULL WHERE owner=?",token);}
    // Reserve conservatively before each provider attempt, even if timing out or retrying.
    // A single locked ledger row serializes all instances using this database.
    @Transactional(propagation=Propagation.REQUIRES_NEW)
    public boolean reserve(String scope,long tokens) {
        String today=LocalDate.now(ZoneOffset.UTC).toString();
        var day=jdbc.queryForMap("SELECT budget_day, reserved_tokens, attempts FROM llm_budget WHERE id=1 FOR UPDATE");
        long used=((Number)day.get("reserved_tokens")).longValue();
        int calls=((Number)day.get("attempts")).intValue();
        if(!today.equals(day.get("budget_day"))){used=0;calls=0;}
        var tasks=jdbc.queryForList("SELECT reserved_tokens, attempts FROM llm_task_budget WHERE scope_id=?",scope);
        long taskUsed=tasks.isEmpty()?0:((Number)tasks.getFirst().get("reserved_tokens")).longValue();
        int taskCalls=tasks.isEmpty()?0:((Number)tasks.getFirst().get("attempts")).intValue();
        if(tokens<=0 || tokens>limits.dailyTokens()-used || tokens>limits.taskTokens()-taskUsed
                || calls>=limits.dailyAttempts() || taskCalls>=limits.taskAttempts()) return false;
        jdbc.update("UPDATE llm_budget SET budget_day=?,reserved_tokens=?,attempts=? WHERE id=1",today,used+tokens,calls+1);
        if(tasks.isEmpty())jdbc.update("INSERT INTO llm_task_budget(scope_id,reserved_tokens,attempts) VALUES(?,?,?)",scope,tokens,1);
        else jdbc.update("UPDATE llm_task_budget SET reserved_tokens=?,attempts=? WHERE scope_id=?",taskUsed+tokens,taskCalls+1,scope);
        return true;
    }
}
